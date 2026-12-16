# Arquitectura - Tello Mission Control Hub

## Diagrama de components

```mermaid
flowchart LR
    subgraph Clients["Clients (consola)"]
        C1[ClientApp + BrokerConnection]
        C2[ClientApp + BrokerConnection]
    end

    subgraph Server["Servidor (procés JVM) - ServerApp"]
        SA[ServerApp\npunt d'entrada]
        DD[DronDetector\nUDP probe 2s]
        TP[TelloSimulatorProcess\nProcessBuilder]
        B[Broker\norquestrador]
        CS[ClientSession\n1 per client]
        TM[TurnManager\ncua FIFO + token]
        DC[DroneClient\nUDP ordres + Mutex]
        TR[TelemetryReceiver\nUDP telemetria]
        API[ApiServer\nHTTP read-only]
        US[UserStore\nusers.json]
        TLS[TlsConfig\nkeystore/server.cer]
        CH[CommandHistory]
    end

    subgraph DroneSide["Dron (real o simulat)"]
        REAL[Tello real\n192.168.10.1]
        SIM[TelloSimulator\n(procés separat JVM)\nFakeTelloMain]
    end

    C1 <-->|TCP + TLS :9999\nREGISTER/LOGIN/REQUEST/COMMAND| CS
    C2 <-->|TCP + TLS :9999| CS

    SA --> DD
    SA -->|si no hi ha dron| TP
    TP -->|llança java -cp ... FakeTelloMainKt| SIM
    SA -->|configura host| B

    B --> CS
    B --> TM
    B --> DC
    B --> TR
    B --> API
    B --> US
    B --> TLS
    B --> CH

    DC <-->|UDP :8889 ordres/respostes| REAL
    TR <-->|UDP :8890 telemetria| REAL
    DC <-->|UDP :8889 ordres/respostes| SIM
    TR <-->|UDP :8890 telemetria| SIM

    API -.->|HTTP :8080\n/api/v1/queue /history /telemetry| Browser[Consultes HTTP]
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
