# Sistemas Distribuídos — Trabalhos Finais (UFCI 2026)

Este repositório reúne os dois trabalhos finais da disciplina:

| Pasta | Trabalho | Resumo |
|---|---|---|
| [`bate-papo/`](bate-papo/) | **Trabalho 1** — plataforma de bate-papo | 3 tipos de cliente (Java desktop, web, Python), 2 middlewares redundantes, 2 bancos MySQL, JSON cifrado com AES-256-GCM, publicidade por multicast e failover automático |
| [`jogo-memoria/`](jogo-memoria/) | **Trabalho 2** — jogo da memória online | Java RMI com callbacks, servidor que sorteia a matriz de pares e controla turnos, interface web 3D via gateway |

Cada pasta tem o seu próprio README com os detalhes de implementação. Este documento explica os
**conceitos** usados, mostra os **fluxos** de cada sistema e resume **como compilar e executar** no
Linux e no Windows, sempre sem IDE.

---

## 1. Conceitos utilizados

### Comuns aos dois trabalhos

| Conceito | O que é | Onde aparece |
|---|---|---|
| **Cliente–servidor / middleware** | Uma camada intermediária concentra as regras e o estado oficial; os clientes só pedem operações e exibem o resultado. | Middleware do chat (`Central`), servidor RMI do jogo (`MemoryGameServer`) |
| **Execução distribuída** | Processos em hosts diferentes, ligados pela rede (LAN, hotspot ou VPN), cada um com seu IP. | Middlewares, bancos, GlassFish e clientes em máquinas distintas; jogadores em hosts distintos |
| **Gateway** | Ponte entre um protocolo que o navegador não fala (TCP cifrado, RMI, multicast) e um que ele fala (WebSocket, HTTP/SSE). | `GatewayChat`/`GatewayPublicidade` (chat), `WebGateway` (jogo) |
| **Concorrência com virtual threads (Java 21)** | Threads leves para conexões que passam a maior parte do tempo bloqueadas em I/O. | Sessões do middleware, replicação, callbacks e HTTP do jogo |
| **Execução sem IDE** | Tudo é compilado em JAR/WAR e iniciado por script ou atalho. | `gerar_jars.ps1` (Windows) e scripts `.sh` / atalhos `.desktop` (Linux) |

### Trabalho 1 — bate-papo

| Conceito | Explicação curta | Implementação |
|---|---|---|
| **Persistência remota (SGBD)** | As conversas ficam num MySQL acessado pela rede (JDBC), não em arquivo-texto nem só no cliente. | `sql/schema.sql`, `BancoDados.java` (tabelas `usuarios`, `mensagens`, `replicacao_pendente`, `recibos`) |
| **Protocolo JSON** | Toda mensagem é um objeto JSON com o campo `op` (tipo da operação) e os metadados: `id` (UUID), `de`, `para`, `texto`, `criadoEm`… | `Protocolo.java`, `MensagemChat.java`; reimplementado em `protocolo.py` |
| **Criptografia autenticada AES-256-GCM** | Cifra e autentica cada quadro: quem não tem a chave não lê nem altera o tráfego (a tag GCM detecta adulteração). O AAD amarra o canal, o sentido e um contador (anti-replay). | `Cripto.java`, `CanalSeguro.java`, `protocolo.py`; navegador ↔ GlassFish usa **WSS/TLS** |
| **Senhas com PBKDF2** | O banco guarda só um hash lento com sal, nunca a senha. | `Senhas.java` |
| **Interoperabilidade** | Java desktop, web e Python usam o mesmo middleware, o mesmo JSON e a mesma cifra. | `Chat_Comum` (Java) e `chat_python` (Python, byte a byte compatível) |
| **Multicast UDP** | Um único datagrama enviado ao grupo `239.255.10.10:6670` chega a todos os hosts inscritos. | `Publicidade.java` (emissor), `ReceptorPublicidade.java`, `publicidade.py`; para o navegador, o gateway repassa por WebSocket |
| **Replicação contínua** | Cada mensagem gravada no middleware A é enviada na hora ao B, que grava no banco B. Uma tabela "outbox" garante o reenvio se o par estiver fora. | `Replicacao.java`, tabela `replicacao_pendente` |
| **Idempotência** | O `id` da mensagem é UUID gerado pelo cliente e chave primária: reenvios e réplicas repetidas não duplicam registros. | `BancoDados.inserirMensagem` |
| **Failover automático** | O cliente conhece A e B; se A cai (na conexão ou durante o uso), reconecta sozinho no B e reenvia o que não foi confirmado. | `ConexaoChat.java`, `conexao.py` |
| **Recibos de entrega/leitura** | ✓ gravada no servidor, ✓✓ cinza entregue ao destinatário, ✓✓ azul lida (na sala geral, por todos). | operação `receipt`, tabela `recibos` |

### Trabalho 2 — jogo da memória

| Conceito | Explicação curta | Implementação |
|---|---|---|
| **Java RMI** | Chamada de método remoto: o cliente obtém um *stub* e chama métodos como se o objeto fosse local; o RMI serializa argumentos e resultados pela rede. | `MemoryGameService extends Remote` |
| **RMI Registry** | Serviço de nomes: o servidor publica o objeto (`rebind`) e os clientes o encontram (`lookup`). | `MemoryGameServer.start`, `WebGateway.service()` |
| **Objetos remotos x por valor** | Objetos `Remote` ficam no servidor (só o stub viaja); objetos `Serializable` são copiados. | Remotos: `MemoryGameService`, `GameListener`. Por valor: `GameState`, `RoomInfo` |
| **Callbacks RMI** | O cliente também exporta um objeto remoto; o servidor o chama para avisar mudanças em tempo real (sem polling). | `GameListener.onState/onLobby/onNotice` |
| **Estado centralizado** | Só o servidor conhece a matriz e decide turnos, acertos, erros e o vencedor; cartas ocultas chegam ao cliente como `-1`. | `Room.java` |
| **Matriz de pares aleatória** | Números em pares embaralhados com Fisher–Yates + `SecureRandom`. | `Room` |
| **Server-Sent Events (SSE)** | Canal HTTP aberto pelo qual o gateway empurra cada novo estado ao navegador. | `WebGateway` + `web/js/app.js` |
| **Tolerância a quedas** | Heartbeat (`ping`) a cada 5 s remove jogadores caídos; fila de callbacks por jogador evita que um cliente lento trave os outros. | `MemoryGameServer.heartbeat` |

---

## 2. Fluxogramas — Trabalho 1 (bate-papo)

### 2.1 Arquitetura (implementação)

```mermaid
flowchart LR
    subgraph Clientes
        D["Desktop Java/Swing<br/>(client-desktop.jar)"]
        P["Python/PySide6<br/>(chat_python)"]
        N["Navegador<br/>(chat.jsp + chat.js)"]
    end
    subgraph GF["GlassFish 8"]
        GW["GatewayChat<br/>WebSocket /ws"]
        GP["GatewayPublicidade<br/>multicast → WebSocket"]
        IMG["Pastas figurinhas e publicidade<br/>(HTTP)"]
    end
    subgraph A["Host A"]
        MA["Middleware A<br/>(principal)"]
        BA[("MySQL A")]
    end
    subgraph B["Host B"]
        MB["Middleware B<br/>(reserva)"]
        BB[("MySQL B")]
    end
    D -- "TCP · JSON · AES-GCM" --> MA
    P -- "TCP · JSON · AES-GCM" --> MA
    N -- "WSS" --> GW
    GW -- "TCP · JSON · AES-GCM" --> MA
    D -. "failover" .-> MB
    P -. "failover" .-> MB
    GW -. "failover" .-> MB
    MA -- "JDBC" --> BA
    MB -- "JDBC" --> BB
    MA <-->|"replicação contínua<br/>repl-msg / repl-ack"| MB
    MA -- "UDP multicast<br/>239.255.10.10:6670" --> D & P & GP
    GP --> N
    D & P & N -- "HTTP (imagens)" --> IMG
```

### 2.2 Envio de uma mensagem (funcionamento)

```mermaid
sequenceDiagram
    autonumber
    participant C as Cliente remetente
    participant A as Middleware A
    participant DA as MySQL A
    participant B as Middleware B
    participant DB as MySQL B
    participant R as Cliente destinatário
    C->>C: monta JSON {op:"send", msg:{id: UUID, de, para, texto}} e cifra (AES-GCM)
    C->>A: send (fica pendente com 🕓)
    A->>A: decifra, valida, carimba remetente e horário
    A->>DA: INSERT mensagem + pendência de replicação (mesma transação)
    A->>R: message (cifrado)
    R-->>A: receipt "entregue"
    A->>B: repl-msg
    B->>DB: INSERT (idempotente pelo UUID)
    B-->>A: repl-ack
    A->>DA: apaga a pendência
    A-->>C: ack ok → ✓
    A-->>C: receipt entregue → ✓✓ cinza
    R-->>A: receipt "lida" (conversa aberta e janela em foco)
    A-->>C: receipt lida → ✓✓ azul
```

### 2.3 Failover automático (funcionamento)

```mermaid
flowchart TD
    S([Cliente inicia]) --> T1{"Conecta ao<br/>Middleware A?"}
    T1 -- sim --> OK["Envia hello + senha<br/>recebe welcome + histórico"]
    T1 -- "não (timeout 2,5 s)" --> T2{"Conecta ao<br/>Middleware B?"}
    T2 -- sim --> OK
    T2 -- não --> ESPERA["Espera 1,5 s"] --> T1
    OK --> USO["Conversa normalmente<br/>ping a cada 5 s"]
    USO --> QUEDA{"Conexão caiu ou<br/>15 s sem resposta?"}
    QUEDA -- não --> USO
    QUEDA -- sim --> T1
    OK --> REENVIO["Reenvia mensagens sem ack<br/>e as não replicadas (mesmo UUID)"]
```

### 2.4 Publicidade sincronizada (funcionamento)

```mermaid
flowchart LR
    T["Timer do middleware<br/>(intervalo configurável)"] --> Q{"Sou o principal<br/>ou o par caiu?"}
    Q -- não --> X["Não anuncia"]
    Q -- sim --> M["Envia aviso cifrado por<br/>UDP multicast: {seq, arquivo}"]
    M --> CD["Desktop e Python<br/>recebem o datagrama"]
    M --> GPU["GatewayPublicidade<br/>recebe e repassa por WebSocket"]
    GPU --> NV["Navegadores"]
    CD --> H["Buscam o GIF por HTTP<br/>em /publicidade"]
    NV --> H
    H --> E["Todos exibem a mesma propaganda"]
```

---

## 3. Fluxogramas — Trabalho 2 (jogo da memória)

### 3.1 Arquitetura (implementação)

```mermaid
flowchart LR
    subgraph HS["Host servidor"]
        REG["RMI Registry :1099"]
        SRV["MemoryGameServer :1100<br/>salas · matriz de pares<br/>turnos · placar"]
    end
    subgraph HJ1["Host jogador 1"]
        G1["WebGateway<br/>cliente RMI + HTTP :8080<br/>callbacks :1101"]
        B1["Navegador<br/>(three.js)"]
    end
    subgraph HJ2["Host jogador 2"]
        G2["WebGateway"]
        B2["Navegador"]
    end
    SRV -- "rebind" --> REG
    G1 -- "lookup" --> REG
    G2 -- "lookup" --> REG
    G1 -- "flipCard(), joinRoom()… (RMI)" --> SRV
    G2 -- "flipCard(), joinRoom()… (RMI)" --> SRV
    SRV -- "onState() (callback RMI)" --> G1
    SRV -- "onState() (callback RMI)" --> G2
    B1 -- "POST /api/action" --> G1
    G1 -- "SSE (estado)" --> B1
    B2 -- "POST /api/action" --> G2
    G2 -- "SSE (estado)" --> B2
```

### 3.2 Uma jogada (funcionamento)

```mermaid
flowchart TD
    C["Jogador clica numa carta"] --> P["Navegador: POST /api/action"]
    P --> R["Gateway: chamada RMI flipCard(linha, coluna)"]
    R --> V{"É a vez<br/>deste jogador?"}
    V -- não --> E["GameException → aviso na tela"]
    V -- sim --> F["Servidor revela a carta"]
    F --> Q{"É a 2ª carta<br/>da jogada?"}
    Q -- não --> BC["Callback onState() a todos"]
    Q -- sim --> PAR{"Os números<br/>formam par?"}
    PAR -- sim --> AC["Marca acerto · ponto para o jogador<br/>ele CONTINUA com a vez"]
    PAR -- não --> ER["Mostra as duas cartas por 1,4 s<br/>depois desvira e PASSA a vez"]
    AC --> FIM{"Todos os pares<br/>encontrados?"}
    ER --> BC
    FIM -- não --> BC
    FIM -- sim --> RES["Servidor apura o resultado<br/>(vitória ou empate)"] --> BC
    BC --> SSE["Gateways repassam por SSE<br/>todos os tabuleiros se atualizam"]
```

### 3.3 Ciclo de vida da partida

```mermaid
stateDiagram-v2
    [*] --> Lobby: register()
    Lobby --> Sala: createRoom() / joinRoom()
    Sala --> Partida: startGame() (sorteia matriz e quem começa)
    Partida --> Partida: flipCard() (acerto mantém a vez / erro passa)
    Partida --> Resultado: último par encontrado
    Resultado --> Partida: restart()
    Sala --> Lobby: leaveRoom()
    Partida --> Partida: jogador caiu (heartbeat) → vez passa adiante
```

---

## 4. Como executar

Requisitos comuns: **JDK 21**. O bate-papo também precisa de **MySQL 8** (ou podman/docker),
**GlassFish 8** (cliente web) e **Python 3.10+** (cliente Python).

### 4.1 Linux

**Bate-papo** (detalhes em [`bate-papo/README.md`](bate-papo/README.md) e [`bate-papo/docs/EXECUTAR_SEM_IDE.md`](bate-papo/docs/EXECUTAR_SEM_IDE.md)):

```bash
cd bate-papo
python3 -m venv .venv && .venv/bin/pip install -r Chat_Cliente_Python/requirements.txt
bash scripts/banco.sh up                         # MySQL A (3306) e B (3307) em contêineres
bash scripts/build_and_package.sh --nova-chave   # 1º host; nos demais copie config/chave.aes e rode sem a opção
bash scripts/run_standalone.sh web               # GlassFish: /chat, /figurinhas, /publicidade
bash scripts/run_standalone.sh middleware-gui a  # middleware A (painel); "middleware a" = console
bash scripts/run_standalone.sh middleware-gui b  # middleware B
bash scripts/run_standalone.sh desktop           # cliente Java (repita para mais instâncias)
bash scripts/run_standalone.sh python            # cliente Python (repita para mais instâncias)
# navegador: https://localhost:8181/chat/
bash scripts/instalar_atalhos.sh                 # opcional: atalhos no menu de aplicativos
```

**Jogo da memória** (detalhes em [`jogo-memoria/README.md`](jogo-memoria/README.md)):

```bash
cd jogo-memoria
bash gerar_jars.sh                               # gera jars/memoria-rmi.jar
bash jars/iniciar-servidor.sh                    # host servidor: painel Swing do middleware RMI
bash jars/iniciar-jogador.sh IP_SERVIDOR MEU_IP  # cada jogador: gateway + navegador em http://localhost:8080
bash jars/iniciar-tudo.sh [MEU_IP]               # atalho: servidor + gateway no mesmo host
bash instalar_atalhos.sh                         # opcional: atalhos no menu de aplicativos
```

### 4.2 Windows (PowerShell)

**Bate-papo:**

```powershell
cd bate-papo
py -m venv .venv; .venv\Scripts\pip install -r Chat_Cliente_Python\requirements.txt
powershell -ExecutionPolicy Bypass -File .\gerar_jars.ps1 -NovaChave   # 1º host; nos demais copie config\chave.aes e omita -NovaChave
```

O script gera em `dist\` os JARs/WARs e os atalhos: `Iniciar Bancos (Docker).bat`,
`Publicar Web (GlassFish).bat`, `Iniciar Middleware A.bat`, `Iniciar Middleware B.bat`,
`Iniciar Cliente Desktop.bat` e `Iniciar Cliente Python.bat`. Use o JDK em
`C:\Program Files\Java\jdk-21` (ou `JAVA_HOME`) e defina `GLASSFISH_HOME` para gerar o `chat.war`.

**Jogo da memória:**

```powershell
cd jogo-memoria
powershell -ExecutionPolicy Bypass -File .\gerar_jars.ps1
```

Gera `jars\memoria-rmi.jar`; use `Iniciar Servidor.bat`, `"Iniciar Jogador.bat" IP_SERVIDOR MEU_IP`
ou `Iniciar Tudo.bat`.

### 4.3 Em rede (vários hosts)

* **Bate-papo:** em `bate-papo/config/chat.properties` troque `127.0.0.1` pelos IPs dos middlewares A e B
  e do GlassFish; em `middleware-a/b.properties` ajuste o banco (`db.url`) e o par (`par.endereco`).
  Copie a mesma `config/chave.aes` para todos os hosts. Portas: A 6661/6663/6664/6667/6668, B 7661/7663/7664/7667/7668,
  MySQL 3306/3307, GlassFish 8080/8181 e UDP 6670 (multicast).
* **Jogo:** sempre informe o IP de cada máquina (`--ip`), principalmente com Wi-Fi + VPN. Libere TCP
  1099, 1100, 1101 e 8080.
* Se os dois projetos rodarem no **mesmo host**, o gateway do jogo e o GlassFish disputam a porta 8080:
  suba o jogo com `java -jar memoria-rmi.jar all --http 8090` (ou `gateway … --http 8090`).

---

## 5. Estrutura do repositório

```
README.md                  este documento
bate-papo/                 Trabalho 1
  Chat_Comum/              protocolo JSON, AES-GCM, failover (compartilhado pelos componentes Java)
  Chat_Middleware_Service/ middleware A/B: sessões, banco, replicação, publicidade
  Chat_Cliente_Desktop/    cliente Java/Swing
  Chat_Cliente_Web/        gateway WebSocket + JSP/JS (GlassFish)
  Chat_Cliente_Python/     cliente Python/PySide6
  config/ sql/ lib/        configurações, schema MySQL e bibliotecas
  scripts/ atalhos/        build, execução, bancos e atalhos Linux
  gerar_jars.ps1           build no Windows (+ atalhos .bat em dist\)
  docs/ testes/            arquitetura, implantação, validação e teste de integração
jogo-memoria/              Trabalho 2
  src/main/java/…          servidor RMI, gateway web, interfaces remotas
  web/                     interface (HTML/CSS/JS, three.js, cartas)
  jars/                    JAR pronto + iniciadores .bat (Windows) e .sh (Linux)
  gerar_jars.ps1 / .sh     build no Windows / Linux
  atalhos/                 atalhos .desktop (Linux)
  tools/cards3d/           modelagem e renderização das cartas no Blender
```
