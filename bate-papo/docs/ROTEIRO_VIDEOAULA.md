# Roteiro da videoaula (≈ 18 min, em vários computadores)

Distribuição sugerida (ver `EXECUTAR_SEM_IDE.md`):

| Host | IP (exemplo) | Executa |
|---|---|---|
| H1 | 192.168.0.10 | MySQL A + Middleware A (principal) |
| H2 | 192.168.0.11 | MySQL B + Middleware B (reserva) |
| H3 | 192.168.0.12 | GlassFish (/chat, /figurinhas, /publicidade) + 2 clientes desktop |
| H4 | 192.168.0.13 | 2 clientes Python + 2 abas do navegador (`https://192.168.0.12:8181/chat/`) |

Preparação: NTP ligado, mesma `config/chave.aes` em todos, `config/chat.properties` com os IPs,
`banco.sh up a` (H1) / `up b` (H2), `banco.sh limpar`, build, `run_standalone.sh web` (H3).
Deixe abertos: consoles dos middlewares, `banco.sh sql a` (H1) e `sql b` (H2).

Tempos sugeridos: arquitetura 2 min · tour pelo código 4 min · demonstração 10 min · fechamento 2 min.

0. **Tour pelo código (4 min — o enunciado pede mostrar serialização, cripto e processamento no código)**

   | Req. | Arquivo → método | O que mostrar |
   |---|---|---|
   | 1 | `sql/schema.sql`; `BancoDados.inserirMensagem` | tabelas, mensagem + outbox na mesma transação |
   | 2 | `Protocolo.java` (javadoc das ops), `MensagemChat.java`; Python `Mensagem.para_json/de_json` | serialização/desserialização igual em Java e Python |
   | 3 | `Cripto.cifrar/decifrar`; `CanalSeguro` (construtor = handshake de nonces; `enviar/receber` = contador no AAD); `protocolo.py` | AES-256-GCM, IV aleatório, tag, anti-replay |
   | 4 | `chat_python/interface.py` (`Ponte`: rede → sinais Qt) | terceiro cliente em outra linguagem |
   | 5 | `Publicidade.anunciar`; `ReceptorPublicidade`; `GatewayPublicidade` | aviso multicast cifrado → HTTP; gateway → WebSocket |
   | 6 | `SessaoCliente.atender`; `GatewayChat.login` | cada janela/aba é uma sessão |
   | 7 | `Central.receberDoCliente`; `Replicacao.replicarSincrono/drenar`; `ConexaoChat.executar/registrarConfirmacao` | replicação por mensagem, outbox, failover e reenvio idempotente |

1. **Arquitetura (2 min)** — diagrama do README; mostrar a tabela de hosts, `config/chat.properties` (lista A→B
   com os IPs reais) e `middleware-a/b.properties`. Mostrar `ip -4 addr` em cada host.
2. **Subida** — `middleware a` no H1, `middleware b` no H2; os consoles registram o enlace de replicação. `status` em ambos.
3. **Seis clientes (req. 6)** — 2× desktop (H3), 2× Python (H4), 2 abas no navegador (H4), cada um com nick,
   senha, avatar e cor próprios. Mostrar a lista online com o tipo de cliente de cada um.
4. **Senha** — fechar um cliente e tentar entrar com o mesmo nick e senha errada: volta ao login com
   "Senha incorreta" (sem histórico privado). Entrar com "ana" minúsculo e a senha certa: entra como "Ana".
5. **Conversa** — sala geral entre todos; privada desktop→Python (a terceira pessoa não recebe); figurinha; emoji;
   estilos Grita/Xinga; "digitando…"; contadores de não lidas.
6. **Banco + JSON (req. 1 e 2)** — `SELECT servidor_origem, remetente, destinatario, texto FROM mensagens ORDER BY criado_em DESC LIMIT 5;`
   em **A e B** (mesmas linhas); `SELECT nickname, LEFT(senha_hash, 20) FROM usuarios;` (só hash). Abrir
   `sql/schema.sql` e o exemplo JSON do `ARQUITETURA.md`.
7. **Criptografia (req. 3)** — no H3: `sudo tcpdump -A -i <iface> host 192.168.0.10 and port 6661` mostra só
   `{"v":1,"kid":"k1","iv":…,"ct":…}`. Explicar GCM, AAD com canal/nonces/sentido/contador (anti-replay) e o
   cadeado HTTPS/WSS no navegador.
8. **Publicidade (req. 5)** — banners trocando a cada 10 s nos três tipos de cliente com o mesmo `#seq`;
   `sudo tcpdump -i <iface> udp port 6670` em H4 (datagramas cifrados, não a imagem); copiar um GIF novo para a pasta pública.
9. **Ticks** — ✓ gravada no servidor, ✓✓ cinza entregue ao destinatário, ✓✓ azul quando ele abre a conversa. No console de A: `banco off` → nova mensagem fica ⚠; `banco on` → clicar em reenviar.
10. **Failover (req. 7)** — Ctrl+C no middleware A (ou desligar a rede do H1) durante a conversa: banners
    "conectado ao reserva B" em todos os clientes; a conversa segue; anúncios continuam (agora emitidos por B).
    `SELECT COUNT(*) FROM replicacao_pendente;` em B > 0.
11. **Retorno de A** — subir A: o drainer de B replica as pendências; contagens iguais em A e B; abrir um
    cliente novo (vai para A) e conversar com quem ficou em B.
12. **Inicialização com A fora** — parar A e abrir um cliente: conecta direto em B.
13. **Logs** — botão ⚠ em cada cliente → `dados/logs-a/client_*_errors.log` no H1.
14. **Fechamento** — `python3 testes/teste_integracao.py` (30 verificações automáticas) e limites conhecidos do README.
