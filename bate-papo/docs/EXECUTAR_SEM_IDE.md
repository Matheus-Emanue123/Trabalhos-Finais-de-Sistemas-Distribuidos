# Implantação sem IDE (um ou vários hosts)

Requisitos: JDK 21+, GlassFish 8 (`GLASSFISH_HOME`, só no host web), podman ou docker (ou MySQL 8 instalado),
Python 3.10+ num venv (`python3 -m venv .venv && . .venv/bin/activate && pip install -r Chat_Cliente_Python/requirements.txt`)
e a fonte de emojis coloridos (`google-noto-color-emoji-fonts` / `fonts-noto-color-emoji`).
Build: `bash scripts/build_and_package.sh` (sem GlassFish o WAR do chat é pulado; sem `config/chave.aes` o build
para e pede a chave — use `--nova-chave` apenas no primeiro host). Alternativa: compile em um host e copie
`dist/`, `config/`, `lib/` (e `Chat_Cliente_Python/` para os hosts Python).

## Portas

| | Middleware A | Middleware B |
|---|---|---|
| Clientes desktop | 6661 | 7661 |
| Gateway web (GlassFish) | 6663 | 7663 |
| Coletor de logs | 6664 | 7664 |
| Clientes Python | 6667 | 7667 |
| Replicação (entre middlewares) | 6668 | 7668 |
| MySQL | 3306 (host do banco A) | 3307 (host do banco B) |

Multicast UDP `239.255.10.10:6670` · GlassFish 8080 (HTTP) / 8181 (HTTPS).

## Exemplo com 4 máquinas na mesma rede

| Host | IP | Executa |
|---|---|---|
| H1 | 192.168.0.10 | MySQL A + Middleware A |
| H2 | 192.168.0.11 | MySQL B + Middleware B |
| H3 | 192.168.0.12 | GlassFish (/chat, /figurinhas, /publicidade) + 2 clientes desktop |
| H4 | 192.168.0.13 | 2 clientes Python + 2 abas do navegador |

0. **Relógios**: `timedatectl set-ntp true` em todos os hosts (ordem das mensagens entre A e B e anti-replay da publicidade).
1. **Chave**: gere uma vez (`scripts/gerar_chave.sh`) e copie `config/chave.aes` para todos os hosts (pendrive/scp). Nunca versione.
2. **`config/chat.properties`** (igual em todos): troque `127.0.0.1` pelos IPs — `middleware.desktop=192.168.0.10:6661,192.168.0.11:7661`, idem `middleware.web`, `middleware.terceiros`, `logs.enderecos`; `web.base=http://192.168.0.12:8080`. Em máquinas com várias interfaces defina `multicast.interface=<nome>` (ex.: `wlp2s0`).
3. **Middlewares**: em `middleware-a.properties` ajuste `db.url` (host do MySQL A; a conexão JDBC exige TLS com `sslMode=REQUIRED` — use `VERIFY_CA` + truststore para validar o certificado), `par.endereco=192.168.0.11:7668` e `publicidade.base=http://192.168.0.12:8080/publicidade/`; em B, o simétrico (`par.endereco=192.168.0.10:6668`).
4. **Bancos**: `bash scripts/banco.sh up a` no H1 e `up b` no H2 (ou rode `sql/schema.sql` em um MySQL existente com `bind-address=0.0.0.0`).
5. **GlassFish** (H3): rode `bash scripts/build_and_package.sh` depois de editar `config/` (o WAR embute config e chave) e `bash scripts/run_standalone.sh web`. Alternativa sem rebuild: `asadmin create-jvm-options "-Dchat.config=/caminho/chat.properties"` e reinicie o domínio.
6. **Firewall**: libere as portas TCP da tabela e UDP 6670; o multicast exige que os hosts estejam no mesmo segmento (ou roteadores com IGMP/TTL ≥ saltos).
7. **Clientes**: `bash scripts/run_standalone.sh desktop` / `python` (aceitam `CHAT_CONFIG=/caminho/chat.properties`);
   navegador em `https://192.168.0.12:8181/chat/` (o HTTP redireciona; aceite o certificado autoassinado do GlassFish).
   Cada aba é um usuário: duas abas = duas instâncias web. Senha: cadastrada no 1º acesso de cada nick.
8. **Publicidade**: `publicidade.pasta` só funciona se o middleware enxerga a pasta do GlassFish; em hosts
   separados use a lista `publicidade.arquivos` (e copie os GIFs para `build/publicidade` no host web).

Sobrescritas pontuais sem editar arquivos: Java `-Dchat.<chave>=valor` (via `JAVA_TOOL_OPTIONS`), Python `CHAT_<CHAVE>` (pontos viram `_`, ex.: `CHAT_WEB_BASE`).

## Console do middleware

`status` · `start|stop desktop|web|terceiros` · `publicidade on|off` · `anuncio` (anuncia agora) ·
`banco off|on` (simula falha de gravação) · `sessoes` · `erro <tipo>` · `sair`.
Modo gráfico: `run_standalone.sh middleware-gui a` (painel + bandeja).

## Utilidades

`scripts/banco.sh status | sql a "SELECT …" | limpar [a|b]` (esvazia as tabelas antes da gravação da demo).
`scripts/instalar_atalhos.sh` instala atalhos de menu para esta cópia do repositório.
`scripts/gerar_figurinhas.py` regenera avatares/figurinhas em 256 px (Chrome headless + Noto Color Emoji).
