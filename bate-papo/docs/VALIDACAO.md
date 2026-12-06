# Validação executada (05/12/2026)

## Teste automatizado ponta a ponta

`python3 testes/teste_integracao.py` (requer os bancos A/B e `dist/middleware.jar`). Sobe os dois middlewares,
usa clientes headless que falam o protocolo real (TCP + handshake de nonces + AES-GCM) e **derruba A no meio**.
Resultado: **30/30** (executado duas vezes seguidas, ambas 30/30). Verificações:

- clientes conectam no principal A  (Ana493ec->A, Bia493ec->A, Caio493ec->A)
- ack após gravar no banco  ({'op': 'ack', 'v': 1, 'id': '857d0ba6-2709-4443-915a-47eb1faa0949', 'ok': True, 'criadoEm': 1796498709575, 'servidor': 'A', 'replicado': True})
- ack indica replicação síncrona no banco B
- desktop recebe mensagem do Python
- web recebe mensagem do Python
- mensagem gravada no banco A
- mensagem replicada no banco B
- destinatário recebe a privada
- terceiro NÃO recebe a privada
- campo 'de' vem da sessão autenticada
- sem duplicata no banco A
- sem duplicata no banco B
- pacote adulterado é rejeitado (conexão encerrada)
- cliente com chave errada não é atendido
- quadro repetido (replay) encerra a conexão
- handshake reaproveitado de outra conexão é recusado
- senha errada é recusada (sem histórico privado)  (error)
- nick com outra grafia entra como o cadastrado (canônico)  (Ana493ec)
- destinatário inexistente: erro definitivo (não reenvia)  ({'op': 'ack', 'v': 1, 'id': '339d163e-ba1f-49de-bf3b-ca0308ccb196', 'ok': False, 'erro': 'Destinatário desconhecido', 'definitivo': True})
- aviso multicast cifrado recebido  (#1 anuncio1.gif emitido por A)
- principal A é quem anuncia
- erro de cliente gravado pelo coletor  (/home/alvarengazv/Documents/sistemas-distribuidos/chat-distributed-systems/dados/logs-a/client_python_errors.log)
- clientes migram automaticamente para B  (Ana493ec->B, Bia493ec->B, Caio493ec->B)
- B confirma mensagem após failover
- cliente Python recebe via B
- mensagem gravada no banco B
- fica pendente de replicação enquanto A está fora
- pendência de B replicada para o banco A
- outbox de B esvaziada
- histórico de A tem as mensagens anteriores ao failover

## Validação visual

Renderizações fora da tela (Swing offscreen, `QT_QPA_PLATFORM=offscreen`, QtWebEngine) com A e B rodando e
conversa simulada entre os três tipos de cliente: login, lista de conversas com presença e não lidas,
balões com autor/tipo de cliente/ticks, figurinhas, avisos de conexão, banner de publicidade animado e
"digitando…" conferidos no desktop, na web (GlassFish 8, via HTTPS/WSS) e no Python (PySide6), todos
com login por senha e figurinhas em 256 px.

## Ambiente

Fedora 45, OpenJDK 25 (`--release 21`), GlassFish 8.0.5, MySQL 8.4 em podman, Python 3.15 + PySide6 6.12.
