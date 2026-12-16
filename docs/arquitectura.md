# Arquitectura - Tello Mission Control Hub

## Diagrama de components

```mermaid
flowchart LR
    subgraph Clients["Clients (consola)"]
        C1[ClientApp + BrokerConnection]
        C2[ClientApp + BrokerConnection]
    end

    subgraph Server["Servidor (procés JVM) - ServerApp"]
        SA["ServerApp<br/>punt d'entrada"]
        DD["DronDetector<br/>UDP probe 2s"]
        TP["TelloSimulatorProcess<br/>ProcessBuilder"]
        B["Broker<br/>orquestrador"]
        CS["ClientSession<br/>1 per client"]
        TM["TurnManager<br/>cua FIFO + token"]
        DC["DroneClient<br/>UDP ordres + Mutex"]
        TR["TelemetryReceiver<br/>UDP telemetria"]
        API["ApiServer<br/>HTTP read-only"]
        US["UserStore<br/>users.json"]
        TLS["TlsConfig<br/>keystore/server.cer"]
        CH[CommandHistory]
    end

    subgraph DroneSide["Dron (real o simulat)"]
        REAL["Tello real<br/>192.168.10.1"]
        SIM["TelloSimulator<br/>(procés separat JVM)<br/>FakeTelloMain"]
    end

    C1 <-->|"TCP + TLS :9999<br/>REGISTER/LOGIN/REQUEST/COMMAND"| CS
    C2 <-->|"TCP + TLS :9999"| CS

    SA --> DD
    SA -->|"si no hi ha dron"| TP
    TP -->|"llança java -cp ... FakeTelloMainKt"| SIM
    SA -->|"configura host"| B

    B --> CS
    B --> TM
    B --> DC
    B --> TR
    B --> API
    B --> US
    B --> TLS
    B --> CH

    DC <-->|"UDP :8889 ordres/respostes"| REAL
    REAL -->|"UDP :8890 telemetria"| TR
    DC <-->|"UDP :8889 ordres/respostes"| SIM
    SIM -->|"UDP :8890 telemetria"| TR

    Browser["Consultes HTTP"] -.->|"HTTP :8080<br/>/api/v1/queue /history /telemetry"| API
```

## Flux d'arrencada i detecció (RA1)

```mermaid
sequenceDiagram
    participant SA as ServerApp
    participant DD as DronDetector
    participant DR as Tello real (192.168.10.1:8889)
    participant SP as TelloSimulatorProcess
    participant SIM as FakeTelloMain (procés separat)
    participant B as Broker

    SA->>DD: isDronAvailable(192.168.10.1, 8889, 2000ms)
    DD->>DR: UDP "command"
    alt respon "ok" en < 2s
        DR-->>DD: "ok"
        DD-->>SA: true (mode real)
        SA->>B: BrokerConfig(droneHost=192.168.10.1)
    else no respon / timeout / error
        DD-->>SA: false
        SA->>SP: start(8889, 8890)
        SP->>SIM: ProcessBuilder(java -cp ... server.FakeTelloMainKt 8889 8890)
        SP->>SP: fil daemon llegeix stdout -> log [SIM]
        SA->>B: BrokerConfig(droneHost=127.0.0.1)
    end
    SA->>B: start() (entra en mode SDK, obre TLS/HTTP/telemetria)
```

## Flux de tancament (ordre important)

```mermaid
sequenceDiagram
    participant OS as Ctrl+C / SIGTERM
    participant SH as ShutdownHook
    participant B as Broker
    participant D as Dron
    participant SIM as TelloSimulatorProcess

    OS->>SH: senyal d'aturada
    SH->>B: broker.stop() (primer)
    B->>D: land (si vola) + tanca sockets/sessions
    B-->>SH: aturat
    SH->>SIM: simulator.close() (després)
    SIM->>SIM: destroy()/destroyForcibly() + wait
    SIM-->>SH: procés simulador acabat
```

> L'ordre és obligatori: **primer `broker.stop()` i després tancar el simulador**, al mateix
> *shutdown hook*. Si es fes al revés, el simulador es tancaria abans que el broker pogués
> enviar `land` i el dron no podria aterrar.

## Components (resum)

| Component | Responsabilitat |
|---|---|
| `ServerApp` | Entry point. Decideix IP (real/simulador) i registra el shutdown hook. |
| `DronDetector` | Prova UDP `command` a `192.168.10.1:8889` amb timeout 2 s; `ok` => dron real. |
| `TelloSimulator` | Simulador UDP: respon ordres (8889) i envia telemetria (8890). |
| `FakeTelloMain` | `main` per executar el simulador com a procés separat. |
| `TelloSimulatorProcess` | Llança el simulador amb `ProcessBuilder`, llegeix la seva sortida en un fil daemon i la mostra al log; el tanca amb `destroy/forcibly`. |
| `Broker` | Orquestra: connecta dron, accepta clients TLS, cua, watchdog, keep-alive, API. |
| `ClientSession` | Gestió d'un client TCP/TLS (auth, ordres, torn). |
| `DroneClient` | Envia ordres UDP al dron (una alhora, `Mutex`), controla vol/keep-alive/aterratge. |
| `TelemetryReceiver` | Rep paquets d'estat UDP 8890 i exposa l'última telemetria. |
| `TurnManager` | Cua FIFO de pilots i token de torn amb caducitat. |
| `UserStore` / `PasswordHasher` | Registre/autenticació; contrasenyes amb sal + SHA-256 a `users.json`. |
| `TlsConfig` | Crea `SSLServerSocket` i genera `keystore.p12`/`server.cer` (keytool). |
| `ApiServer` | API REST només lectura: `/api/v1/queue`, `/api/v1/history`, `/api/v1/telemetry`. |
| `CommandHistory` | Historial d'ordres executades. |
| `shared.Protocol` / `shared.Telemetry` | Format de missatges TCP i parseig de telemetria Tello. |
| `client.ClientApp` / `BrokerConnection` | Client de consola i connexió TLS cap al broker. |

## Ports

| Port | Protocol | Ús |
|---:|---|---|
| 8889 | UDP | Ordres cap al dron / simulador |
| 8890 | UDP | Telemetria del dron / simulador |
| 9999 | TCP+TLS | Canal de clients (broker) |
| 8080 | HTTP | API REST de consulta (només lectura) |
