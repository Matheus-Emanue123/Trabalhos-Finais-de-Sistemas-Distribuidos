# Jogo da Memória online com Java RMI

Trabalho 2 de Sistemas Distribuídos (UFCI 2026). É um jogo da memória competitivo para **2 ou 3 jogadores** em **hosts distintos** da mesma rede local ou VPN (Radmin, ZeroTier, Tailscale, Hamachi...). A comunicação distribuída usa **Java RMI**, com callbacks para as atualizações em tempo real.

Há dois temas, cada um com deck e cenário próprios:

| Tema | Deck | Cenário |
|---|---|---|
| **Zodíaco** | 12 signos: glifo + o "ser" de cada signo, sobre o céu do elemento | Observatório celeste: estrelas cintilando, constelações, estrelas cadentes, lua e uma roda zodiacal girando sob o tabuleiro |
| **Pokémon** | sempre os 20 Pokémon (20 pares, 40 cartas) | Arena na floresta: céu com nuvens, sol, colinas, árvores, folhas e vaga-lumes, tabuleiro em forma de campo |

As cartas foram **modeladas e renderizadas no Blender** (Cycles): no Zodíaco, cada ser do signo é uma escultura em ouro sobre esmalte com nebulosa; no Pokémon, a moldura foi modelada no Blender e a arte é a imagem de cada Pokémon. O tabuleiro é 3D (three.js, incluso em `web/vendor`): as cartas viram com animação, sobem e brilham na cor de quem achou o par. Para rodar, basta o JDK 21 e um navegador.

---

## Arquitetura

```
 Host A (servidor)                         Host B / Host C (jogadores)
┌──────────────────────────┐              ┌──────────────────────────────┐
│ RMI Registry :1099       │   lookup     │  WebGateway (cliente RMI)    │
│ MemoryGameServer :1100   │◄─────────────┤  HTTP :8080  callbacks :1101 │
│  • salas                 │  flipCard()  │        ▲            │        │
│  • MATRIZ DE PARES       │─────────────►│  SSE   │     POST   │        │
│  • turnos/placar/fim     │  onState()   │        │  /api/...  ▼        │
└──────────────────────────┘  (callback)  │      Navegador (HTML/CSS/JS) │
                                          └──────────────────────────────┘
```

* **Servidor (middleware)**, `br.ufci.memoria.server`. Objeto remoto `MemoryGameServer` registrado no RMI Registry como `MemoryGameService`. Ele sorteia a **matriz de pares de números aleatórios** (`SecureRandom` + Fisher-Yates) e é a única fonte do estado oficial: cartas viradas, acertos, erros, ordem das jogadas, turno e resultado.
* **Gateway web**, `br.ufci.memoria.gateway`. É um **cliente Java RMI** e também um servidor HTTP (JDK `HttpServer`). O navegador não fala RMI, então o gateway faz a ponte:
  * navegador → `POST /api/action` → gateway → **chamada RMI** (`flipCard`, `joinRoom`...)
  * servidor → **callback RMI** `onState(...)` → gateway → **Server-Sent Events** → navegador
* **Navegador**, `web/`. Só desenha o estado recebido. As cartas ocultas chegam como `-1`, então o cliente não tem como "espiar" a matriz.

### Interfaces remotas (pacote `common`)

| Interface | Quem implementa | Métodos |
|---|---|---|
| `MemoryGameService extends Remote` | servidor | `register`, `unregister`, `listRooms`, `createRoom`, `joinRoom`, `leaveRoom`, `startGame`, `flipCard(row, col)`, `restart`, `getState` |
| `GameListener extends Remote` (callback) | gateway (`Session`) | `onLobby`, `onState`, `onNotice`, `ping` |

Objetos enviados **por valor** (serializados): `GameState`, `RoomInfo`, `GameException`.

### Regras implementadas no servidor

* Quem começa é sorteado. Só quem tem a vez pode virar cartas; os outros recebem `GameException`.
* Acertou o par: as cartas ficam reveladas com a cor do jogador e **ele continua com a vez**.
* Errou: as duas cartas ficam visíveis para todos por 1,4 s, depois **desviram e a vez passa**.
* Quando todos os pares são encontrados, o servidor apura o resultado (com empate) e notifica todos.
* Tolerância: cada jogador tem sua própria fila de callbacks (um cliente lento não trava os outros). Um heartbeat (`ping`) a cada 5 s remove quem caiu. Se o jogador da vez sai, a vez passa adiante.

---

## Como compilar

Projeto **Maven, Java 21**, no mesmo formato dos projetos da disciplina: abra a pasta no IntelliJ (ele lê o `pom.xml`). Sem IDE:

```powershell
powershell -ExecutionPolicy Bypass -File .\gerar_jars.ps1
```
Gera `jars\memoria-rmi.jar` junto com `Iniciar Servidor.bat`, `Iniciar Jogador.bat` e `Iniciar Tudo.bat`. Procura o JDK 21 em `C:\Program Files\Java\jdk-21`, no `JAVA_HOME` (a pasta do JDK, sem o `\bin`; com o `\bin` também funciona), nas pastas dos distribuidores (Adoptium, Microsoft, Zulu, Corretto) e no PATH. Os `.bat` procuram o Java na mesma ordem.

### Linux

```bash
bash gerar_jars.sh                               # gera jars/memoria-rmi.jar (JDK 21 no PATH ou JAVA_HOME)
bash jars/iniciar-servidor.sh                    # painel do servidor (equivale a "Iniciar Servidor.bat")
bash jars/iniciar-jogador.sh IP_SERVIDOR MEU_IP  # gateway + navegador (equivale a "Iniciar Jogador.bat")
bash jars/iniciar-tudo.sh [MEU_IP]               # servidor + gateway neste host (equivale a "Iniciar Tudo.bat")
bash instalar_atalhos.sh                         # instala os atalhos de atalhos/*.desktop no menu de aplicativos
```

## Painel do servidor (Swing)

Dar dois cliques no JAR ou rodar `Iniciar Servidor.bat` abre o **painel de controle do middleware**. Nele você:
* escolhe o IP anunciado (rede local ou VPN) e as portas;
* liga e desliga o serviço RMI (e, se quiser, o gateway web no mesmo host);
* vê as salas abertas, a **matriz oficial sorteada** de cada sala (pares encontrados aparecem com `*`) e o log em tempo real.

## Threads, concorrência e logs

| Onde | Escolha | Por quê |
|---|---|---|
| Callbacks do servidor para cada jogador | 1 **virtual thread** por jogador (fila própria) | os eventos chegam em ordem e um cliente lento ou caído não trava os outros |
| HTTP do gateway (inclui o canal SSE aberto) | **virtual thread** por requisição | cada aba deixa uma conexão parada esperando; com virtual threads isso custa poucos KB |
| Estado oficial do jogo | **`ReentrantLock`** (não `synchronized`) | `synchronized` com I/O prende a virtual thread à thread do sistema (pinning) |
| Desvirar par errado e heartbeat | pool agendado pequeno (platform threads) | tarefas curtas e periódicas |
| Escrita no stream SSE | `ReentrantLock` por stream | o callback e o keep-alive escrevem no mesmo canal |

Os logs ficam em `logs/` ao lado do JAR: `servidor.log` (salas, matriz sorteada, jogadas, quedas), `gateway.log` e `erros.log`.

## Como executar em rede (hosts distintos)

1. **Descubra o IP de cada máquina** na rede ou VPN (`ipconfig` no Windows). Na VPN, use o IP da VPN (ex.: `26.x.x.x` no Radmin).
2. **No host servidor:**
   ```bat
   java -jar memoria-rmi.jar server --ip 192.168.1.2
   ```
3. **Em cada host de jogador:**
   ```bat
   "Iniciar Jogador.bat" 192.168.1.2 192.168.1.5
   ```
   O 1º argumento é o IP do servidor; o 2º é o IP **desta** máquina, que o servidor usa para chamar os callbacks. Depois, abra **http://localhost:8080**.
4. Um jogador cria a sala, escolhe tema, pares e 2 ou 3 jogadores. Os outros clicam em **Entrar**, e o anfitrião clica em **Iniciar partida**.

Atalho para o host da partida: `Iniciar Tudo.bat` sobe servidor e gateway juntos (ou marque "Gateway web neste host" no painel). Outros jogadores também podem abrir direto `http://192.168.1.2:8080`, sem rodar nada localmente.

> **Sempre passe o IP explicitamente** quando a máquina tiver mais de uma rede (Wi-Fi + VPN). O programa lista as interfaces encontradas ao iniciar. O IP informado vira `java.rmi.server.hostname`, que é o endereço gravado nos stubs RMI.

### Firewall

Libere as portas TCP **1099** (registry), **1100** (objeto do servidor), **1101** (callbacks do gateway) e **8080** (HTTP). Todas podem ser trocadas: `--port`, `--obj-port`, `--cb-port`, `--http`.

## Roteiro sugerido para a videoaula

1. Mostrar `MemoryGameService` e `GameListener` (interfaces remotas), `MemoryGameServer.start` (export + `rebind` no registry) e `WebGateway.service()` (lookup).
2. Subir o servidor no host A e os gateways nos hosts B e C, com IPs e terminais à vista.
3. Criar a sala, entrar com os outros jogadores e iniciar. O terminal do servidor imprime a **matriz sorteada**.
4. Mostrar um acerto (o jogador continua), um erro (a vez troca) e a tentativa fora da vez (rejeitada pelo servidor).
5. Ir até o fim: resultado apurado pelo servidor e exibido em todas as máquinas.
6. Opcional: fechar um gateway no meio da partida. O heartbeat remove o jogador e a vez passa.

## Cartas 3D (Blender)

As imagens das cartas ficam em `web/img/cards/<deck>/NN.webp` e `back.webp`. Para remodelar ou ajustar alguma (requer Blender 4.2+ e Node):

```bat
node tools\cards3d\prep.js
"C:\Program Files\Blender Foundation\Blender 5.3\blender.exe" --background --python tools\cards3d\build_cards.py -- all
python tools\cards3d\export_web.py
python tools\cards3d\compose_pokemon.py <pasta com as imagens dos Pokémon>
```

* `build_cards.py`: cena, câmera, luzes, materiais, moldura, textos e renderização. Para renderizar só algumas: `-- zodiac 0 5 back`.
* `beings.py`: as 12 esculturas do zodíaco (metaballs + tubos).
* `compose_pokemon.py`: junta a moldura renderizada (`out/frames/pokemon/`) com a imagem de cada Pokémon e a pokébola do verso.
* `export_web.py`: converte os PNGs do zodíaco para WebP e guarda os originais em `tools/cards3d/out/renders/`.

Se faltar alguma imagem, o jogo usa um desenho SVG simples como reserva.

## Estrutura

```
pom.xml                     projeto Maven (Java 21)
gerar_jars.ps1              Windows: gera jars/memoria-rmi.jar (os .bat ficam em jars/)
gerar_jars.sh               Linux: gera jars/memoria-rmi.jar (os .sh ficam em jars/)
instalar_atalhos.sh         Linux: instala os atalhos de atalhos/*.desktop no menu
atalhos/                    modelos de atalho .desktop (Linux)
src/main/java/br/ufci/memoria/
  Main.java                 ponto de entrada (painel | server | gateway | all)
  Logs.java                 logs em arquivo (ReentrantLock por arquivo)
  common/                   interfaces remotas e objetos serializáveis
  server/                   MemoryGameServer (objeto remoto), Room (regras + matriz), ServerPlayer, FrmPainelServidor (Swing)
  gateway/                  WebGateway (cliente RMI + HTTP/SSE), Session (callback), Json
web/
  index.html                login, lobby, tabuleiro, resultado
  decks.html                galeria dos dois decks
  css/cards.css             cartas 3D
  css/style.css             interface e cenários
  js/deck-zodiac.js         deck Zodíaco (SVG)
  js/deck-pokemon.js        deck Pokémon (20 cartas)
  js/scenes.js              cenários animados (canvas)
  js/app.js                 cliente: SSE, ações, lobby, placar
  js/board3d.js             tabuleiro 3D (three.js)
  img/cards/                cartas renderizadas no Blender
  vendor/                   three.js
tools/cards3d/              pipeline de modelagem e renderização das cartas
```
