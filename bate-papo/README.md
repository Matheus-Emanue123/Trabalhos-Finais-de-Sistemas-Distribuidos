# Bate-papo SD — Trabalho 1 (Sistemas Distribuídos · UFCI 2026)

Plataforma de bate-papo distribuída com **três tipos de cliente** (Java desktop, web/JSP e Python),
**dois middlewares redundantes** (A principal, B reserva), **dois bancos MySQL**, protocolo **JSON**
cifrado com **AES-256-GCM**, **publicidade sincronizada por multicast** e **failover automático**.
As telas dos três clientes foram refeitas no estilo dos mensageiros populares (lista de conversas,
balões, confirmações de entrega, "digitando…", conversas privadas, figurinhas).

```
 Desktop (Java/Swing) ─┐                         ┌──────────── replicação contínua (TCP+AES-GCM) ───────────┐
 Python (PySide6) ─────┼── TCP + JSON + AES-GCM ─┤ MIDDLEWARE A (principal) ── MySQL A                       │
 Navegador ─WebSocket─ GlassFish (gateway) ──────┘          │                    MIDDLEWARE B (reserva) ── MySQL B
                                                            │      (clientes migram sozinhos para B se A cair)
                       multicast UDP 239.255.10.10:6670 ◄───┘ avisos de publicidade (cifrados)
                       GlassFish :8080 /figurinhas /publicidade  (imagens buscadas por HTTP)
```

| Requisito do enunciado | Onde está |
|---|---|
| 1. Banco remoto (MySQL) no lugar do TXT | `sql/schema.sql`, `Chat_Middleware_Service/.../BancoDados.java`, `scripts/banco.sh` |
| 2. Protocolo JSON | `Chat_Comum/src/chat/comum/Protocolo.java`, `MensagemChat.java`; Python: `chat_python/protocolo.py` |
| 3. Criptografia (AES-256-GCM, anti-replay; WSS no navegador) | `Chat_Comum/src/chat/comum/Cripto.java`, `CanalSeguro.java`; Python: `protocolo.py`; `web.xml` (TLS obrigatório) |
| 4. Novo cliente gráfico em outra linguagem | `Chat_Cliente_Python/` (Python 3 + PySide6/Qt) |
| 5. Publicidade por multicast | `Publicidade.java` (emissor), `ReceptorPublicidade.java`, `GatewayPublicidade.java` (multicast → WebSocket), `chat_python/publicidade.py` |
| 6. Múltiplas instâncias | cada janela/aba é uma sessão independente (perfil por aba no web) |
| 7. Reserva, replicação e reconexão automática | `Replicacao.java`, tabela `replicacao_pendente`, `ConexaoChat.java` / `conexao.py` |
| Além do enunciado | login com senha (PBKDF2), ✓/✓✓/✓✓ azul (enviada/entregue/lida, como no WhatsApp), conversas privadas, "digitando…", figurinhas, teste automatizado de 30 verificações |

Documentação: [arquitetura e decisões](docs/ARQUITETURA.md) ·
[implantação sem IDE em vários hosts](docs/EXECUTAR_SEM_IDE.md) ·
[roteiro da videoaula](docs/ROTEIRO_VIDEOAULA.md) · [validação executada](docs/VALIDACAO.md).
Os documentos da atividade anterior (TXT em RAM, logs) estão em `docs/anterior/`.

## Início rápido (um único host)

Requisitos: JDK 21+, GlassFish 8 (`GLASSFISH_HOME`), podman ou docker, Python 3.10+ e a fonte
de emojis coloridos (Fedora: `google-noto-color-emoji-fonts`; Debian/Ubuntu: `fonts-noto-color-emoji`).

```bash
python3 -m venv .venv && . .venv/bin/activate        # evita o erro "externally-managed-environment" (PEP 668)
pip install -r Chat_Cliente_Python/requirements.txt
bash scripts/banco.sh up                      # MySQL A (3306) e B (3307) em contêineres
bash scripts/build_and_package.sh --nova-chave   # 1º host: gera config/chave.aes e os artefatos em dist/
bash scripts/run_standalone.sh web            # GlassFish: /chat (HTTPS obrigatório), /figurinhas, /publicidade
bash scripts/run_standalone.sh middleware a   # terminal 1 — principal
bash scripts/run_standalone.sh middleware b   # terminal 2 — reserva
bash scripts/run_standalone.sh desktop        # cliente Java (repita para mais instâncias)
bash scripts/run_standalone.sh python         # cliente Python (repita para mais instâncias)
# navegador: https://localhost:8181/chat/  (http://…:8080/chat/ redireciona; aceite o certificado de teste)
```

No primeiro acesso de um nickname, a senha digitada fica cadastrada (hash PBKDF2 no banco, replicado ao
par); nos acessos seguintes, de qualquer cliente, ela é exigida. Cada aba do navegador é um usuário
independente. `bash scripts/banco.sh limpar` zera os bancos antes de gravar a demonstração.
`bash scripts/instalar_atalhos.sh` cria atalhos no menu (desktop, Python, web, middlewares A e B).

### Windows (sem IDE)

Requisitos: JDK 21 (`C:\Program Files\Java\jdk-21` ou `JAVA_HOME`), GlassFish 8 (`GLASSFISH_HOME`, só para o
`chat.war`), Docker Desktop ou MySQL 8 instalado e Python 3.10+.

```powershell
py -m venv .venv; .venv\Scripts\pip install -r Chat_Cliente_Python\requirements.txt
powershell -ExecutionPolicy Bypass -File .\gerar_jars.ps1 -NovaChave   # 1º host; nos demais copie config\chave.aes e omita -NovaChave
```

O `gerar_jars.ps1` faz o mesmo que `scripts/build_and_package.sh` e ainda cria em `dist\` os atalhos
`Iniciar Bancos (Docker).bat`, `Publicar Web (GlassFish).bat`, `Iniciar Middleware A.bat`,
`Iniciar Middleware B.bat`, `Iniciar Cliente Desktop.bat` e `Iniciar Cliente Python.bat`
(todos executam a partir da pasta `bate-papo`, onde ficam `config\` e `dados\`).
Com MySQL instalado em vez do Docker, execute `sql\schema.sql` nele.

Teste automatizado ponta a ponta (sobe A e B, conversa entre tipos de cliente, verifica segurança,
autenticação, derruba A, verifica failover, replicação e convergência dos bancos):
`python3 testes/teste_integracao.py` — 30 verificações.

Figuras de avatares/figurinhas: Noto Color Emoji (Google, SIL OFL 1.1), geradas por `scripts/gerar_figurinhas.py`.

## Limites conhecidos (documentados de propósito)

- **Chave simétrica compartilhada**: todos os hosts confiáveis têm a mesma chave AES (exigência do enunciado:
  "criptografia comum a todos os clientes"). Ela protege contra quem está na rede sem a chave; quem tem uma
  instalação do cliente consegue decifrar o tráfego. A autenticação por senha impede, ainda assim, que um usuário
  entre como outro. Para um sistema real: TLS mútuo ou troca de chaves por sessão (ECDHE).
- **Ordem entre middlewares** usa o relógio de cada um (`criado_em`): sincronize os hosts com NTP
  (`timedatectl set-ntp true`). A tolerância do anti-replay da publicidade (±120 s) também depende disso.
- **GlassFish é ponto único** para os clientes web, imagens e o gateway de publicidade (o enunciado exige
  redundância só nos middlewares); desktop e Python continuam conversando sem ele, só sem imagens novas.
- Ticks como no WhatsApp: ✓ gravada no servidor, ✓✓ cinza entregue, ✓✓ azul lida (na sala geral, por todos os membros). A replicação A↔B não aparece nos ticks.
