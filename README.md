# Tello Mission Control Hub

Servidor *broker* en Kotlin per coordinar l'accés concurrente d'usuaris a un dron DJI Tello
(real o simulat per UDP). Projecte del mòdul **0490 - Programació de serveis i processos** (DAM2).

> La meva part en aquesta entrega: detecció del dron / simulador (RA1) + aquest document
> (diagrama d'arquitectura, manual d'instal·lació i proves, i llista de dependències).
> Protocol, concurrència i seguretat: vegeu la documentació i els PRs de l'equip.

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

- **JDK 17+** (provat amb JDK 21). Cal que `java` i `keytool` estiguin al PATH (o `JAVA_HOME` definit).
- **Maven 3.8+**.
- No cal dron físic: si no es detecta a `192.168.10.1:8889`, s'arrenca el simulador automàticament.

## Instal·lació i execució

### 1. Compilar

```bash
mvn clean package -DskipTests
```

(Amb proves: `mvn clean test`.)

### 2. Arrencar el servidor

```bash
mvn -q -DskipTests exec:java -Dexec.mainClass=server.ServerAppKt
```

O, després de compilar:

```bash
java -cp target/classes;target/dependency/* server.ServerAppKt
```

Comportament:
- Si **es detecta el dron real** a `192.168.10.1:8889` → mode **DRON REAL**.
- Si **no respon** en 2 s → arrenca el **simulador** local (procés separat) i connecta a `127.0.0.1` (mode **SIMULADOR**).
- Es pot forçar la IP passant-la com a argument: `... server.ServerAppKt 127.0.0.1`

En arrencar, el servidor genera (si no existeixen) `keystore.p12` i `server.cer` al directori de treball.
El client necessita `server.cer` per validar el TLS.

### 3. Arrencar el client (una altra terminal)

```bash
mvn -q -DskipTests exec:java -Dexec.mainClass=client.ClientAppKt
```

Arguments opcionals: `host port certificat` (per defecte `localhost 9999 server.cer`).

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

Què cobreixen els tests (`src/test/kotlin/`):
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
2. Tanca l'app oficial del Tello i qualsevol programa que usi els ports UDP 8889/8890.
3. Arrenca el servidor: ha de mostrar `Mode: DRON REAL (192.168.10.1)`.
4. (Important) Tanca el servidor amb `Ctrl+C`: el *shutdown hook* fa `broker.stop()` (aterra) abans de tancar recursos.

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
