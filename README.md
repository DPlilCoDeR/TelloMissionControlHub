# Tello Mission Control Hub

Servidor *broker* en Kotlin per coordinar l'accés concurrent d'usuaris a un dron DJI Tello
(real o simulat per UDP). Projecte del mòdul **0490 - Programació de serveis i processos** (DAM2).

El [document tècnic](docs/document-tecnic.md) explica els protocols, la concurrència i la seguretat.

## Arquitectura

El diagrama detallat és a [`docs/arquitectura.md`](docs/arquitectura.md). Resum de components:

- **Client (`client/`)**: consola interactiva. Es connecta per **TCP + TLS** al broker, fa
  `REGISTER/LOGIN`, demana torn (`REQUEST`) i envia ordres amb el token de sessió.
- **Servidor (`server/`)**:
  - `ServerApp`: punt d'entrada. Detecta si hi ha un Tello real; si no, arrenca el simulador.
  - `DronDetector`: envia `command` per UDP a `192.168.10.1:8889` i espera `ok` (2 s).
  - `TelloSimulator` / `FakeTelloMain`: simulador UDP (ordres 8889, telemetria 8890), procés separat.
  - `TelloSimulatorProcess`: llança el simulador amb `ProcessBuilder` i mostra la seva sortida al log.
  - `Broker`: orquestrador central (TLS TCP, cua de torns, clients, dron, watchdog, keep-alive).
  - `DroneClient`: canal UDP d'ordres cap al dron/simulador (una ordre alhora, Mutex).
  - `TelemetryReceiver`: rep telemetria UDP 8890.
  - `TurnManager`: cua FIFO i torn amb token.
  - `UserStore` + `PasswordHasher`: usuaris persistits a `users.json` (hash amb sal SHA-256).
  - `TlsConfig`: certificat/keystore per al canal TLS.
  - `ApiServer`: API REST de **només lectura** (`/api/v1/queue`, `/history`, `/telemetry`).
- **Compartit (`shared/`)**: `Protocol` (missatges) i `Telemetry` (parseig de l'estat del Tello).
- **Contracte API**: [`docs/openapi.yaml`](docs/openapi.yaml).

## Requisits

- **JDK 17+** (provat amb JDK 25).
- **Maven 3.8+**.
- No cal dron físic: si no es detecta a `192.168.10.1:8889`, s'arrenca el simulador automàticament.

## Instal·lació i execució

### 0. Instal·lar Java i Maven

| Sistema | Instal·lació |
|---|---|
| Linux (Debian/Ubuntu) | `sudo apt install openjdk-21-jdk maven` |
| macOS | `brew install openjdk maven` (amb [Homebrew](https://brew.sh)) |
| Windows | Instal·lar un JDK i descomprimir Maven des de [maven.apache.org](https://maven.apache.org/download.cgi) |

Comprova-ho amb `java -version` i `mvn -version`.

Les ordres d'aquest document són **les mateixes a Linux, macOS i Windows**. S'executen des de l'arrel del projecte, a la terminal (bash o zsh) o a PowerShell.

> **Les cometes dels paràmetres `-D...` són necessàries a PowerShell**: sense, talla el
> paràmetre pels punts i Maven no troba la classe. A bash i zsh no molesten.
>
> **Si `mvn` no és al PATH** (habitual a Windows si només s'ha descomprimit), escriu la ruta
> completa en lloc de `mvn`, per exemple `C:\eines\apache-maven-3.9.16\bin\mvn.cmd`.

### 1. Compilar i passar les proves

```bash
mvn clean test
```

### 2. Arrencar el servidor

```bash
mvn -q compile exec:java "-Dexec.mainClass=server.ServerAppKt"
```

`exec:java` no compila per si sol: per això l'ordre inclou `compile`.

Comportament:
- Si **es detecta el dron real** a `192.168.10.1:8889` → mode **DRON REAL**.
- Si **no respon** després de 3 intents de 2 s → arrenca el **simulador** local (procés separat) i connecta a `127.0.0.1` (mode **SIMULADOR**).
- Es pot forçar la IP del dron passant-la com a argument, per exemple `"-Dexec.args=192.168.10.1"`. Amb una IP forçada no es fa la detecció ni s'arrenca el simulador.
- Totes les ordres al dron surten del port local UDP **9000**, perquè el Tello només respon al primer port que li parla.

En arrencar, el servidor genera (si no existeixen) `keystore.p12` i `server.cer` al directori de treball.
El client necessita `server.cer` per validar el TLS.

### 3. Arrencar el client (una altra terminal)

```bash
mvn -q exec:java "-Dexec.mainClass=client.ClientAppKt"
```

Arguments opcionals: `host port certificat` (per defecte `localhost 9999 server.cer`).
Per exemple, des d'un altre ordinador, després de copiar-hi el `server.cer` del servidor:
`"-Dexec.args=192.168.1.20 9999 server.cer"`.

Exemple de sessió:

```text
Vols (e)ntrar o (r)egistrar-te? r
Usuari: alice
Contrasenya: ******
Hola, alice!
torn                  (demana el control)
takeoff
up 50
land
deixar
sortir
```

Ordres: `torn`, `deixar`, `takeoff`, `land`, `up/down/left/right/forward/back <20-500>`,
`cw/ccw <1-360>`, `flip l|r|f|b`, `speed <10-100>`, `stop`, `emergency`, `tele`, `ajuda`, `sortir`.

### 4. API REST (només lectura)

Amb el servidor en marxa (port 8080 per defecte):

```bash
curl http://localhost:8080/api/v1/queue
curl http://localhost:8080/api/v1/history
curl http://localhost:8080/api/v1/telemetry
```

Contracte complet: [`docs/openapi.yaml`](docs/openapi.yaml).

## Proves

Executar tots els tests:

```bash
mvn clean test
```

Són 28 proves. Què cobreixen els tests (`src/test/kotlin/`):
- `server/BrokerTest`: integració del sistema sencer (clients TLS, cua, dron fals UDP, API HTTP, telemetria, keep-alive/watchdog).
- `server/CommandValidatorTest`: validació d'ordres.
- `server/UserStoreTest` / `server/PasswordHasherTest`: registre/autenticació i hash de contrasenyes.
- `shared/SharedTest`: protocol i parseig de telemetria.

### Prova manual recomanada (RA1 - simulador/detecció)

1. Amb el PC **sense** estar connectat al Wi-Fi del Tello, arrenca el servidor.
2. Comprova al log: `No s'ha detectat cap dron real. Arrencant simulador local...` i després
   `Mode: SIMULADOR (127.0.0.1)`.
3. Connecta un client, registra't, demana `torn`, fes `takeoff` / `up 50` / `land`.
4. Atura el servidor amb `Ctrl+C`.
5. Verifica al log l'ordre d'aturada: primer s'atura el broker (aterra/atura) i després `Simulador aturat`.
6. Confirma que **no queda cap procés del simulador** (p. ex. `jps -l` o el Administrador de tasques no mostra el `java` del `FakeTelloMain`).

### Prova amb dron real

1. Connecta el PC a la Wi-Fi del Tello.
2. Tanca l'app oficial del Tello i qualsevol programa que usi els ports UDP 8889, 8890 o 9000.
3. Si el tallafoc ho pregunta (Windows o macOS), permet que Java rebi connexions. Si no, la telemetria UDP no arriba. A Linux, si hi ha `ufw` actiu: `sudo ufw allow 8890/udp`.
4. Si el dron ja havia rebut ordres d'un altre programa, reinicia'l: només respon al primer port que li parla.
5. Arrenca el servidor: ha de mostrar `Mode: DRON REAL (192.168.10.1)`.
6. (Important) Tanca el servidor amb `Ctrl+C`: el *shutdown hook* fa `broker.stop()` (aterra) abans de tancar recursos.

## Llista de dependències

Definides a [`pom.xml`](pom.xml) (Maven):

| Dependència | Versió | Ús |
|---|---:|---|
| `org.jetbrains.kotlin:kotlin-stdlib` | 2.4.21 | Llibreria estàndard de Kotlin |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core` | 1.11.0 | Corrutines (concurrència, `runBlocking`, `Mutex`, `Dispatchers`) |
| `org.jetbrains.kotlinx:kotlinx-serialization-json` | 1.11.0 | Serialització JSON (API, usuaris, telemetria) |
| `org.jetbrains.kotlin:kotlin-maven-serialization` (plugin) | 2.4.21 | Compilador de serialització |
| `org.jetbrains.kotlin:kotlin-maven-plugin` | 2.4.21 | Compilació Kotlin (JVM target 1.8) |
| `org.junit.jupiter:junit-jupiter` | 5.10.0 | Tests (JUnit 5) |
| `org.jetbrains.kotlin:kotlin-test-junit5` | 2.4.21 | Assertions de Kotlin per a JUnit 5 |
| `maven-surefire-plugin` | 2.22.2 | Execució de tests |
| `exec-maven-plugin` | 1.6.0 | Execució de `main` amb Maven |

Notes:
- La comunicació UDP/TCP/TLS usa la llibreria estàndard de Java (`java.net`, `javax.net.ssl`).
- L'API HTTP usa el `com.sun.net.httpserver.HttpServer` inclòs al JDK (sense framework extern).
- `keytool` (del JDK) s'usa per generar el certificat TLS.
