# Arquitetura e decisões — Trabalho 1 (bate-papo)

## Componentes

| Processo | Linguagem | Papel |
|---|---|---|
| Middleware A (`dist/middleware.jar`, `config/middleware-a.properties`) | Java 21 | **Principal**: atende os clientes, grava no MySQL A, replica para B, anuncia publicidade |
| Middleware B (`config/middleware-b.properties`) | Java 21 | **Reserva**: idêntico; recebe a replicação de A e assume clientes e publicidade quando A cai |
| MySQL A / MySQL B | SQL | Um banco por middleware (`sql/schema.sql`), acesso remoto pelo usuário `chat@'%'` |
| Cliente desktop (`dist/client-desktop.jar`) | Java/Swing | Interface estilo mensageiro (lista de conversas, balões, ✓/✓✓) |
| Cliente web (`dist/chat.war` no GlassFish) | Java EE + JS | Gateway WebSocket (`/chat/ws`) que abre **uma conexão TCP por aba** com o middleware |
| Cliente Python (`Chat_Cliente_Python`) | Python/PySide6 | Terceiro tipo de cliente; reimplementa protocolo e cripto sem código Java |
| GlassFish `/figurinhas`, `/publicidade` | — | Servidor web central de imagens (avatares, figurinhas, GIFs de anúncios) |

Código compartilhado Java: `Chat_Comum/src/chat/comum` (compilado dentro de cada artefato).

## 1. Banco de dados remoto (substitui o TXT)

Tabelas (`sql/schema.sql`; o middleware também as cria com `CREATE TABLE IF NOT EXISTS`):

- `usuarios(nickname PK, avatar, cor, ultimo_cliente, criado_em, visto_em, senha_hash)` — perfil, "visto por último" e hash PBKDF2 da senha.
- `mensagens(id CHAR(36) PK, seq, remetente FK, destinatario NULL=sala geral, tipo, estilo, texto, figurinha, cliente, servidor_origem, enviado_em, criado_em, gravado_em)`.
- `replicacao_pendente(mensagem_id PK FK, criado_em, tentativas)` — *outbox* da replicação.

`BancoDados.inserirMensagem` grava a mensagem **e** a pendência na mesma transação
(INSERT tratando apenas o erro 1062 de chave duplicada ⇒ idempotente sem esconder outros erros). O cliente só recebe `ack ok` depois do `COMMIT`.
Histórico enviado no `welcome`: últimas mensagens visíveis para aquele nickname (sala geral + privadas dele),
ordenadas por (`criado_em`, `id`) — ordem determinística igual nos dois bancos.
Conexão via JDBC (MySQL Connector/J) com URL/credenciais configuráveis — o banco pode estar em outro host.
Falha de banco é simulável (`banco off` no console) para mostrar o ✗/reenviar nos clientes.

## 2. Protocolo JSON

Todo pacote é um objeto JSON com `op`. Mensagem de chat (`MensagemChat`):

```json
{"op":"send","msg":{"id":"6f1c…uuid","de":"Ana","para":"*","tipo":"texto","texto":"Oi!",
  "estilo":"fala","figurinha":null,"cliente":"desktop","enviadoEm":1764950000000}}
```

| op (cliente → middleware) | op (middleware → cliente) |
|---|---|
| `hello{cliente, senha, usuario{nick,avatar,cor}}` | `welcome{servidor, papel, voce, historico[], usuarios[], publicidade}` |
| `send{msg}` | `ack{id, ok, criadoEm, servidor, replicado, erro?, definitivo?}` |
| `typing{para, ativo}` | `message{msg}` · `replicated{id}` · `typing{de, para, ativo}` |
| `ping` / `bye` | `presence{usuarios[]}` · `pong` · `error{codigo, texto}` (`senha-incorreta`, `senha-curta`, `nick-invalido`…) |

Entre middlewares (canal `replicacao`): `peer-hello`, `repl-msg{msg, usuario}`, `repl-ack{id}`,
`repl-user{usuario, senhaHash}`, `peer-presence`, `peer-typing`, `peer-ping`.
Ids são UUIDs gerados no cliente: servem de chave primária, de deduplicação no failover (reenvio de pendentes)
e na replicação. O campo `de` é sempre sobrescrito pelo middleware com o nick da sessão (anti-falsificação).

## 3. Criptografia — AES-256-GCM

- Chave simétrica de 256 bits (`scripts/gerar_chave.sh` → `config/chave.aes`, base64), distribuída aos hosts fora da rede.
- Cada quadro TCP = 4 bytes de tamanho + envelope JSON `{"v":1,"kid":"k1","iv":<12 bytes b64>,"ct":<cifra+tag b64>}`.
- IV aleatório por mensagem; tag de 128 bits garante **integridade e autenticidade** (pacote alterado ⇒ `SecurityException`, conexão encerrada).
- AAD `chat-sd|v1|<canal>|<kid>` amarra o envelope ao canal (`chat`, `replicacao`, `publicidade`, `logs`): um anúncio não pode ser reinjetado como mensagem.
- **Anti-replay/reflexão nas conexões TCP** (`CanalSeguro`, Java e Python): ao abrir, servidor e cliente trocam
  nonces aleatórios de 128 bits; cada quadro seguinte é autenticado com
  `canal|nonceServidor.nonceCliente|sentido|contador`. Quadro de outra conexão, refletido (sentido trocado),
  repetido, descartado ou fora de ordem ⇒ tag inválida ⇒ conexão encerrada (coberto pelo teste automatizado).
- **Anti-replay na publicidade**: avisos com `emitidoEm` fora de ±120 s ou já vistos (`emissor|seq|arquivo|emitidoEm`) são descartados — incluir o instante evita congelar o rodízio se um middleware reiniciar e recomeçar o `seq`.
- A mesma cripto existe em Java (`javax.crypto`) e Python (`cryptography`), testada cruzadamente.
- Browser ↔ GlassFish: **WSS/TLS obrigatório** (`transport-guarantee CONFIDENTIAL` no `web.xml`: `http://…:8080/chat`
  redireciona para `https://…:8181/chat`); GlassFish ↔ middleware: AES-GCM como os demais clientes.

### Autenticação e identidade

- O `hello` leva a senha (só dentro do canal cifrado). No 1º acesso de um nickname ela é cadastrada como
  PBKDF2-HMAC-SHA256 (60 000 iterações, sal aleatório) em `usuarios.senha_hash`; depois é conferida em tempo
  constante. Sem a senha ninguém entra como outro usuário nem lê suas privadas. Com o banco fora e sem o hash
  em cache, o login é recusado (`banco-indisponivel`, não fatal: o cliente tenta o outro middleware) — nunca
  cadastrado às cegas. 5 senhas erradas para o mesmo nick a partir do mesmo IP em 60 s bloqueiam novas tentativas. O hash (nunca a senha) é
  replicado ao par (`repl-user`), então o login vale em A e em B.
- O MySQL compara nicks sem diferenciar maiúsculas/acentos (`utf8mb4_unicode_ci`). Para o Java não divergir,
  o middleware converte o nick do login e o destinatário de privadas para a **grafia canônica cadastrada**
  ("ana" → "Ana") e devolve-a em `welcome.voce`; os clientes passam a usá-la.
- Nicks não podem conter `* < > & " ' \` `` ` ``: nada vindo da rede vira HTML/rich text (Swing usa
  `html.disable`, Qt usa `PlainText`, o web usa `textContent`).

## 4. Terceiro cliente: Python + PySide6

`Chat_Cliente_Python/chat_python`: `protocolo.py` (cripto/quadros), `conexao.py` (failover), `publicidade.py`
(multicast), `telemetria.py` (coletor de erros), `interface.py` (Qt). Threads de rede emitem sinais Qt; a UI
só é tocada na thread principal.

## 5. Publicidade por multicast

- Imagens/GIFs na pasta pública `/publicidade` do GlassFish (geradas por `scripts/GerarPublicidade.java`; novos arquivos podem ser copiados para `build/publicidade`).
- `Publicidade.java`: a cada `publicidade.intervalo` s envia ao grupo `239.255.10.10:6670` (TTL 4) um aviso **cifrado** `{seq, arquivo, url, emissor}` — **não** a imagem.
- Clientes desktop/Python entram no grupo (`ReceptorPublicidade`), descartam `seq` repetidos e baixam a imagem por HTTP.
- Web: `GatewayPublicidade` (`@WebListener`) escuta o multicast no GlassFish e repassa via WebSocket a todas as abas.
- Só o **principal** anuncia. O reserva escuta o grupo para acompanhar o `seq` e passa a anunciar quando o par está fora (sem anúncios duplicados); o principal também escuta e, ao voltar, continua a sequência que o reserva emitiu.
- Rodízio: se `publicidade.pasta` aponta para a pasta pública (mesmo host do GlassFish ou pasta compartilhada), os arquivos são lidos a cada ciclo — copiar um GIF novo basta; senão vale a lista `publicidade.arquivos`.

## 6. Múltiplas instâncias

Cada janela desktop, janela Python ou **aba** do navegador é uma sessão TCP própria no middleware
(`SessaoCliente`), com presença, digitação, histórico e conversas privadas independentes. No web, o perfil
fica no `sessionStorage` da aba e segue no 1º quadro do WebSocket (`op: login`), então duas abas do mesmo
navegador são dois usuários diferentes (a sessão HTTP, compartilhada entre abas, não guarda o perfil).

Corrida no login: a sessão entra na lista de difusão **antes** de o histórico ser lido; o que chega nesse
intervalo fica num buffer e é enviado logo após o `welcome` (o cliente descarta ids repetidos). Assim
nenhuma mensagem cai entre o histórico e o fluxo ao vivo — importante quando todos reconectam no failover.

## 7. Middleware reserva, replicação e reconexão

- **Replicação contínua por mensagem**: após gravar, A envia `repl-msg` para B pelo enlace TCP cifrado; B grava (idempotente), responde `repl-ack`, A apaga a pendência e avisa o remetente (`ack.replicado` ou `replicated`; usado pelo cliente para o reenvio no failover, não pelos ticks). A espera (até 1,5 s) roda numa virtual thread separada: não atrasa pings nem outras mensagens da sessão.
- **Nada confirmado se perde no failover**: se o `ack` chegou com `replicado=false` (o par não confirmou a tempo), o cliente mantém a mensagem na fila `naoReplicadas` até receber `replicated`. Se A cair antes de drenar a pendência, o cliente reenvia essas mensagens (mesmo UUID) a B ao reconectar — B as grava e elas continuam disponíveis no banco reserva. Erros definitivos (validação, destinatário inexistente, id reaproveitado) vêm com `definitivo=true` e não são repetidos.
- Replicação **simétrica**: B, quando recebe mensagens durante a queda de A, as mantém em `replicacao_pendente`; um *drainer* (a cada 2 s, contando `tentativas`) as reenvia quando A volta ⇒ bancos convergem.
- **Sem duplicatas**: id da mensagem como PK + inserção idempotente em ambos os lados; clientes deduplicam por id.
- **Failover no cliente** (`ConexaoChat` Java e `conexao.py`): lista ordenada `A,B`; tenta A primeiro, timeout de conexão 2,5 s, leitura 15 s com ping a cada 5 s. Caindo, percorre a lista de novo a partir de A; mensagens sem `ack` são reenviadas (mesmo id) no novo servidor. Banner "conectado ao reserva" na UI.
- Quando A volta, os clientes **não** são derrubados de B (evita interrupção); novas conexões vão para A, e as duas instâncias continuam trocando mensagens entre si (o enlace repassa mensagens, presença e digitação do par).

## Ticks de entrega (regra do WhatsApp)

🕓 pendente (sem `ack`) · ✓ enviada (gravada no servidor) · ✓✓ cinza entregue (chegou ao cliente do destinatário) · ✓✓ azul lida (o destinatário abriu a conversa com a janela em foco) · ⚠ falhou (clique reenvia, mesmo id).

- O cliente do destinatário manda `receipt {ids, estado:"entregue"|"lida"}` ao receber uma mensagem (ao vivo ou no histórico do `welcome`) e ao abrir/focar a conversa. Sem conexão, o recibo fica na fila de `ConexaoChat`/`conexao.py` e sai após o próximo `welcome`.
- O middleware só aceita recibos de mensagens visíveis ao usuário e que não são dele, grava em `recibos` (PK mensagem+nick; a data mais antiga vence, "lida" nunca volta) e envia `receipt {id, estado}` às sessões do remetente.
- **Sala geral**: ✓✓ cinza só quando **todos** os membros (usuários cadastrados até o envio, exceto o remetente) receberam; ✓✓ azul só quando todos leram. Membro offline mantém a mensagem em ✓.
- Os recibos são replicados ao par (`repl-receipt` / `repl-receipt-ack`, coluna `replicar` como outbox, reenviada pelo drenador), então o remetente vê os ✓✓ mesmo conectado ao outro middleware ou após o failover; no `welcome`, as mensagens do próprio usuário trazem `estado`.
- Os estados nunca regridem no cliente (o recibo pode chegar antes do `ack`).

## Logs de erro (herdado da atividade anterior)

Coletor cifrado (`ColetorLogs`, `/errors`, porta 6664/7664) grava `client_<tipo>_errors.log`; o middleware grava
`server_middleware_<tipo>_errors.log` em `logs.diretorio`. Os três clientes têm botão ⚠ "Demonstrar erro".
