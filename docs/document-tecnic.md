# Tello Mission Control Hub: document tècnic

Mòdul 0490 · Programació de serveis i processos. Complementen aquest document: l'especificació [`openapi.yaml`](openapi.yaml), els diagrames d'arrencada i tancament d'[`arquitectura.md`](arquitectura.md) i el pas a pas del [`README`](../README.md).

## 1. Arquitectura

El Tello només accepta ordres d'un emissor pel port UDP 8889. El **servidor broker** reparteix el control entre molts **clients de consola** per torns. El dron pot ser el real o un **simulador** que el servidor llança en un procés fill.

```mermaid
flowchart LR
    C["Clients<br/>(1 JVM per usuari)"]
    subgraph S["Servidor broker (JVM)"]
        CS[ClientSession x N]
        TM[TurnManager]
        DC[DroneClient]
        TR[TelemetryReceiver]
        API[ApiServer]
    end
    SIM["Simulador<br/>(procés fill)"]
    REAL[Tello real<br/>192.168.10.1]
    WEB[Navegador / curl]

    C <-->|"TCP + TLS :9999"| CS
    CS --> TM
    CS --> DC
    DC -->|"UDP :8889 des del port 9000"| REAL
    DC -->|"UDP :8889"| SIM
    REAL -->|"UDP :8890 telemetria"| TR
    SIM -->|"UDP :8890"| TR
    TR -->|SharedFlow| CS
    WEB -->|"HTTP :8080"| API
```

### 1.1 Corrutines

Totes pengen d'un `CoroutineScope` amb `SupervisorJob`: si falla la sessió d'un client, la resta continua. En aturar el servidor es cancel·la el scope sencer.

```mermaid
flowchart TB
    SC["Scope del Broker (SupervisorJob)"]
    SC --> TR["telemetry.run()"]
    SC --> TM["turns.run()"]
    SC --> WD["watchdog()"]
    SC --> KA["keepAlive()"]
    SC --> AC["acceptClients()"]
    AC --> S1["ClientSession.run()<br/>1 per client"]
    S1 --> W["writeMessages()"]
    S1 --> T["sendTelemetry()"]
    S1 --> X["execute()<br/>1 per ordre"]
    TR -- emit --> SF(["SharedFlow"])
    SF -- collect --> T
    T --> CH(["Channel de sortida"])
    TM -- "inici i final de torn" --> CH
    CH --> W
    X -- Mutex --> UDP(["Socket UDP :9000"])
    TM -- "landIfFlying()" --> UDP
    KA -- "battery?" --> UDP
    WD -- "endCurrentTurn()" --> TM
```

Les corrutines no comparteixen dades sense protecció: es comuniquen per un `SharedFlow`, un `Channel` o un `Mutex`.

### 1.2 Processos (RA1)

1. `DronDetector` envia `command` a `192.168.10.1:8889`, amb 3 intents de 2 s. Si respon `ok`, el servidor funciona en **mode real**.
2. Si no, `TelloSimulatorProcess` llança el simulador amb `ProcessBuilder`. Un fil llegeix la seva sortida, perquè el buffer ple no bloquegi el procés fill, i l'escriu al log amb el prefix `[SIM]`.
3. Un **shutdown hook** crida primer `broker.stop()`, que fa aterrar el dron. Després tanca el simulador amb `destroy()` i, si no acaba en 2 s, amb `destroyForcibly()`. Si fos al revés, el `land` no tindria resposta.

## 2. Protocols

### 2.1 TCP entre client i servidor

Una línia UTF-8 per missatge, `TIPUS:valor;NOM:valor2`. Només se separa pel primer `;`, així la contrasenya pot contenir qualsevol caràcter.

| Del client | Del servidor |
|---|---|
| `REGISTER:usuari;PASSWORD:...` | `AUTHENTICATED:usuari` |
| `LOGIN:usuari;PASSWORD:...` | `QUEUE:n`: posició a la cua |
| `REQUEST`: demanar torn | `TOKEN:uuid;SECONDS:60`: comença el torn |
| `COMMAND:up 50;TOKEN:uuid` | `RESULT:ordre;RESPONSE:ok` |
| `RELEASE;TOKEN:uuid` | `REVOKED:motiu`: s'acaba el torn |
| `QUIT` | `TELEMETRY:{json}` i `ERROR:text` |

```mermaid
stateDiagram-v2
    [*] --> Connectat: TCP + TLS
    Connectat --> Observador: AUTHENTICATED
    Connectat --> [*]: 5 intents o 60 s
    Observador --> EnCua: REQUEST
    EnCua --> Pilot: TOKEN (60 s)
    Pilot --> Observador: REVOKED
    Pilot --> [*]: desconnexió (el dron aterra)
    EnCua --> [*]: desconnexió
    Observador --> [*]: QUIT
```

Observadors i clients a la cua reben la telemetria, però només el pilot pot enviar ordres.

### 2.2 UDP amb el dron (Tello SDK 2.0)

- **Ordres (8889):** text pla. La primera és `command`. Respostes: `ok`, `error` o un valor (`battery?`).
- **Telemetria (8890):** `pitch:0;...;h:50;bat:87;...`. Es descarten els paquets incomplets i els que no vénen de la IP del dron.
- **Un sol port local fix (9000):** a les proves amb el dron real, el Tello només responia al primer port que li havia parlat.
- **Temps d'espera:** 5 s per a consultes i 20 s per a moviments. Si no hi ha resposta, el resultat és `timeout`.
- **Respostes tardanes:** abans de cada ordre es buida el socket, perquè no es confonguin amb la nova.

### 2.3 API REST

El contracte es va escriure abans del servidor, i la primera Pull Request del projecte n'és la prova. És a [`openapi.yaml`](openapi.yaml) (OpenAPI 3.0.3) i l'implementa `com.sun.net.httpserver.HttpServer` sobre HTTP pla.

| Ruta (`GET`) | Esquema de resposta |
|---|---|
| `/api/v1/queue` | `QueueStatus`: `pilot` (`username`, `secondsRemaining`, o `null`) i `waiting` (`position`, `username`) |
| `/api/v1/history` | Llista d'`HistoryEntry`: `id`, `timestamp`, `username`, `command`, `result` |
| `/api/v1/telemetry` | `Telemetry`: `timestamp`, `battery`, `height`, `temperature` (`low`, `high`), `speed` (`x`, `y`, `z`). Retorna 503 si encara no n'hi ha |

Un altre mètode retorna 405 i una altra ruta, 404, amb el format `{"error":"..."}`.

## 3. Concurrència

| Decisió | Per què |
|---|---|
| `Mutex` a la cua de torns | El `Mutex` de corrutines suspèn qui espera, en lloc de bloquejar-ne el fil com `synchronized` |
| `withTimeoutOrNull(60 s) { ended.await() }` | El torn acaba quan s'esgota el temps o quan es completa el `CompletableDeferred` (alliberament, desconnexió o watchdog) |
| `Channel` `CONFLATED` | Desperta el bucle de torns quan arriba algú a la cua buida |
| `Mutex` a `DroneClient` | El dron atén una ordre alhora. Idea presa de l'exemple del professor (`osorcom/DronUDP`) |
| El token es valida **dins** del `Mutex` | Si no, una ordre que espera el Mutex s'enviaria encara que el torn hagués caducat |
| `emergency` i `stop` no esperen | Si hi ha una ordre en curs, s'envien igualment pel mateix socket |
| `SharedFlow(replay = 1, DROP_OLDEST)` | Un client lent perd telemetria antiga, però no frena ningú més |
| Un `Channel` de sortida per client | El gestor de torns no escriu mai al socket; un client que no llegeix no bloqueja la resta |
| `CoroutineStart.UNDISPATCHED` | Les ordres comencen en l'ordre d'arribada i la sessió pot rebre un `emergency` mentre el dron es mou |
| `limitedParallelism(100)` i màxim 50 clients | Massa clients no poden deixar sense fils la resta del servidor |
| `NonCancellable` en desconnectar | El client surt de la cua encara que el servidor s'estigui aturant |
| El dron aterra entre torns | Cap pilot rep el dron a l'aire sense esperar-ho |

**Watchdog i keep-alive.** El dron aterra si el pilot es desconnecta, si passen 60 s o si la telemetria falla més de 5 s mentre vola. Si el pilot no envia res en 10 s, el servidor pregunta la bateria, perquè el Tello aterra sol després de 15 s sense ordres. Si el servidor cau de cop, el Tello aterra sol per aquest mateix motiu. No s'enlaira amb menys del 15 % de bateria.

## 4. Seguretat

- **Contrasenyes:** `SHA-256(sal + contrasenya)` amb 16 bytes de sal de `SecureRandom` per usuari, i comparació amb `MessageDigest.isEqual`. Dues contrasenyes iguals donen resums diferents.
- **Canal xifrat:** `SSLServerSocket`/`SSLSocket`, només amb TLS 1.3 i 1.2. El certificat el crea `keytool` amb `ProcessBuilder` el primer cop, i la contrasenya del magatzem va en una variable d'entorn, perquè no surti a la llista de processos. El client **només confia en `server.cer`**.
- **Token:** `UUID.randomUUID()`, nou a cada torn. Només és vàlid des de la connexió que el va rebre i fins que caduca. Si no, l'ordre es rebutja abans d'arribar al dron.
- **Ordres permeses:** `CommandValidator` només accepta ordres de vol i consultes, dins dels rangs del SDK. `wifi` es rebutja.
- **Autenticació:** 5 intents i 60 s per connexió. L'error no diu si ha fallat el nom o la contrasenya.
- **API i repositori:** l'API no mostra mai el token. `users.json` i `keystore.p12` són al `.gitignore`.
- **Limitacions:** SHA-256 és ràpid de calcular; en producció faríem servir bcrypt o Argon2. El certificat és autosignat. El límit d'intents és per connexió. L'UDP del Tello no està xifrat.

## 5. Instal·lació

Requisits: JDK 17+ (provat amb JDK 25) i Maven 3.8+. Les ordres són les mateixes a Linux, macOS i Windows:

```bash
mvn -q compile exec:java "-Dexec.mainClass=server.ServerAppKt"
mvn -q exec:java "-Dexec.mainClass=client.ClientAppKt"
```

Les cometes són necessàries a PowerShell. Com instal·lar Java i Maven a cada sistema, el tallafoc i la connexió des d'un altre ordinador són al [`README`](../README.md).

## 6. Proves

`mvn test` executa 28 proves. Les de sistema arrenquen el servidor, clients TLS reals i un dron fals per UDP.

| Fitxer | Què comprova |
|---|---|
| `BrokerTest` (13) | Ordre FIFO, token fals o d'una altra connexió, temps esgotat, desconnexió, pèrdua de telemetria, `emergency` durant un moviment, keep-alive, bateria baixa, contracte de l'API, rebuig sense TLS, aterratge en aturar |
| `UserStoreTest` (7) i `PasswordHasherTest` (3) | Credencials, sals, persistència, que la contrasenya no surti al fitxer, 20 registres simultanis |
| `CommandValidatorTest` (2) i `SharedTest` (3) | Rangs d'ordres, telemetria i protocol |

**Proves manuals**

| Prova | Resultat esperat |
|---|---|
| Arrencar el servidor sense el dron | `Mode: SIMULADOR (127.0.0.1)` i línies `[SIM]` al log |
| Dos clients: el primer pilota i el segon demana torn | El segon veu `QUEUE:1`. Als 60 s el dron aterra i el torn passa al segon. `/api/v1/queue` ho mostra en cada moment |
| Amb el PC a la Wi-Fi del Tello | `Mode: DRON REAL (192.168.10.1)`. `takeoff`, un moviment i `land` funcionen |
| Ctrl+C amb el dron volant | El dron aterra, surt `Simulador aturat` i no queda cap procés `java` del simulador |

## 7. Dependències

| Dependència | Versió | Ús |
|---|---:|---|
| `kotlin-stdlib` | 2.4.21 | Kotlin |
| `kotlinx-coroutines-core` | 1.11.0 | Corrutines, `Mutex`, `Channel`, `SharedFlow` |
| `kotlinx-serialization-json` i el seu connector | 1.11.0 / 2.4.21 | JSON de l'API i de `users.json` |
| `kotlin-test-junit5` i `junit-jupiter` | 2.4.21 / 5.10.0 | Proves |

Sockets, TLS, `HttpServer`, `ProcessBuilder` i `keytool` són de la plataforma Java.
