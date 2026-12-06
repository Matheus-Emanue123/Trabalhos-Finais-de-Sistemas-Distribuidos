import chat.comum.CanalSeguro;
import chat.comum.Cripto;
import chat.comum.MensagemChat;
import chat.comum.Protocolo;
import chat.comum.Usuario;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Replicação contínua entre os middlewares A e B (simétrica).
 *
 * <p>Cada middleware mantém:
 * <ul>
 *     <li>um <b>link de saída</b> até a porta de replicação do par, por onde envia as
 *     mensagens que ELE recebeu dos clientes ("repl-msg") e recebe "repl-ack";</li>
 *     <li>um <b>serviço de entrada</b> que grava no SEU banco as mensagens do par
 *     (INSERT IGNORE pelo UUID: sem duplicação) e responde "repl-ack".</li>
 * </ul>
 * Toda mensagem nova é replicada no mesmo instante (espera até 1,5 s pelo ack). Se o
 * par estiver fora, ela fica em replicacao_pendente e o "drenador" reenvia quando o
 * link voltar. Assim A e B convergem mesmo se clientes usarem os dois ao mesmo tempo.</p>
 *
 * <p>Recibos de entrega/leitura ("repl-receipt") seguem o mesmo esquema: a linha em
 * {@code recibos} fica com replicar=1 até o par responder "repl-receipt-ack"; o drenador
 * reenvia o que sobrar. A mesclagem é idempotente (a data mais antiga vence).</p>
 *
 * <p>O link também carrega presença ("peer-presence"), digitação e batimentos; o
 * último contato define {@link #parVivo()}, usado para decidir quem anuncia publicidade.</p>
 */
public final class Replicacao {
    private static final long TIMEOUT_SINCRONO_MS = 1500;
    private static final long REENVIO_MS = 5000;

    private static final Map<String, CompletableFuture<Boolean>> AGUARDANDO = new ConcurrentHashMap<>();
    private static final Map<String, Long> ENVIADAS_EM = new ConcurrentHashMap<>();
    /** "id|nick" → último envio do recibo ao par (evita reenviar a cada ciclo do drenador). */
    private static final Map<String, Long> RECIBOS_ENVIADOS_EM = new ConcurrentHashMap<>();
    private static final java.lang.reflect.Type LISTA_RECIBOS = new TypeToken<List<BancoDados.Recibo>>() { }.getType();
    private static volatile CanalSeguro saida;
    private static volatile ServerSocket servidorEntrada;
    private static volatile long ultimoContatoPar;
    private static volatile boolean encerrado;
    private static volatile String nomePar = "?";
    private static volatile int entradasAtivas;

    private Replicacao() {
    }

    static void iniciar() throws IOException {
        encerrado = false;
        int porta = Util.config().inteiro("porta.replicacao", 6668);
        ServerSocket servidor = new ServerSocket();
        servidor.setReuseAddress(true);
        servidor.bind(new InetSocketAddress(Util.enderecoBind(), porta));
        servidorEntrada = servidor;
        Thread.ofVirtual().name("replicacao-entrada").start(() -> aceitar(servidor));
        String par = Util.config().texto("par.endereco", null);
        if (par == null) {
            Eventos.registrar("Replicação: nenhum par configurado (par.endereco); operando sozinho");
            return;
        }
        Thread.ofVirtual().name("replicacao-saida").start(() -> manterLink(par));
        Thread.ofVirtual().name("replicacao-drenador").start(Replicacao::drenar);
        Thread.ofVirtual().name("replicacao-ping").start(Replicacao::pingar);
        Eventos.registrar("Replicação: ouvindo na porta " + porta + "; par em " + par);
    }

    static void parar() {
        encerrado = true;
        CanalSeguro canal = saida;
        if (canal != null) {
            canal.close();
        }
        try {
            if (servidorEntrada != null) {
                servidorEntrada.close();
            }
        } catch (IOException ignorado) {
            // Encerrando.
        }
    }

    public static boolean parVivo() {
        return System.currentTimeMillis() - ultimoContatoPar < 8000;
    }

    public static boolean linkSaidaAtivo() {
        return saida != null;
    }

    public static String nomePar() {
        return nomePar;
    }

    // ------------------------------------------------------------------ saída

    private static void manterLink(String par) {
        boolean avisouQueda = false;
        while (!encerrado) {
            int separador = par.lastIndexOf(':');
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(par.substring(0, separador), Integer.parseInt(par.substring(separador + 1))), 2000);
                socket.setSoTimeout(10000);
                CanalSeguro canal = new CanalSeguro(socket, Cripto.global(), Cripto.CANAL_REPLICACAO, false);
                JsonObject hello = Protocolo.pacote("peer-hello");
                hello.addProperty("servidor", Util.nome());
                hello.addProperty("papel", Util.papel());
                canal.enviar(hello);
                saida = canal;
                ultimoContatoPar = System.currentTimeMillis();
                avisouQueda = false;
                Eventos.registrar("Link de replicação ATIVO com o par " + par);
                enviarUsuariosConhecidos(canal);
                enviarPresenca(Central.onlineLocal());
                ENVIADAS_EM.clear();
                RECIBOS_ENVIADOS_EM.clear();
                while (!encerrado) {
                    JsonObject pacote = canal.receber();
                    ultimoContatoPar = System.currentTimeMillis();
                    switch (Protocolo.op(pacote)) {
                        case "repl-ack" -> confirmar(pacote);
                        case "repl-receipt-ack" -> recibosConfirmados(pacote);
                        case "peer-hello-ack" -> nomePar = Protocolo.texto(pacote, "servidor", "?");
                        default -> {
                            // peer-pong e outros apenas atualizam o último contato.
                        }
                    }
                }
            } catch (IOException | RuntimeException e) {
                if (saida != null || !avisouQueda) {
                    Eventos.registrar("Link de replicação com o par indisponível: " + e.getMessage()
                            + " (mensagens novas ficam pendentes no banco " + Util.nome() + ")");
                    avisouQueda = true;
                }
            } finally {
                saida = null;
                AGUARDANDO.values().forEach(f -> f.complete(false));
                AGUARDANDO.clear();
            }
            dormir(2000);
        }
    }

    private static void confirmar(JsonObject pacote) {
        String id = Protocolo.texto(pacote, "id", "");
        boolean ok = Protocolo.logico(pacote, "ok", false);
        ENVIADAS_EM.remove(id);
        if (!ok) {
            Eventos.registrar("Par não conseguiu gravar " + id.substring(0, Math.min(8, id.length()))
                    + ": " + Protocolo.texto(pacote, "erro", "?") + " (permanece pendente)");
            CompletableFuture<Boolean> futuro = AGUARDANDO.remove(id);
            if (futuro != null) {
                futuro.complete(false);
            }
            return;
        }
        MensagemChat m = new MensagemChat();
        m.id = id;
        m.de = Protocolo.texto(pacote, "de", "");
        CompletableFuture<Boolean> futuro = AGUARDANDO.remove(id);
        Central.confirmadaPeloPar(m);
        if (futuro != null) {
            futuro.complete(true);
        } else {
            Eventos.registrar("Pendência " + id.substring(0, 8) + " replicada no banco do par");
        }
    }

    // ------------------------------------------------------------------ recibos

    /** Envia ao par sem esperar; o que não for confirmado o drenador reenvia. */
    static void replicarRecibos(List<BancoDados.Recibo> recibos) {
        CanalSeguro canal = saida;
        if (canal == null || recibos.isEmpty()) {
            return;
        }
        long agora = System.currentTimeMillis();
        for (BancoDados.Recibo r : recibos) {
            RECIBOS_ENVIADOS_EM.put(r.id() + "|" + r.nick(), agora);
        }
        enviarSemEsperar(canal, pacoteRecibos("repl-receipt", recibos));
    }

    private static JsonObject pacoteRecibos(String op, List<BancoDados.Recibo> recibos) {
        JsonObject pacote = Protocolo.pacote(op);
        pacote.add("recibos", Protocolo.GSON.toJsonTree(recibos, LISTA_RECIBOS));
        return pacote;
    }

    private static List<BancoDados.Recibo> lerRecibos(JsonObject pacote) {
        List<BancoDados.Recibo> lista = pacote.has("recibos") ? Protocolo.GSON.fromJson(pacote.get("recibos"), LISTA_RECIBOS) : null;
        if (lista == null) {
            return List.of();
        }
        return lista.stream().filter(r -> r != null && r.id() != null && r.id().matches("[0-9a-fA-F-]{36}")
                && Protocolo.validarNick(r.nick()) != null && r.entregueEm() > 0).toList();
    }

    private static void recibosConfirmados(JsonObject pacote) {
        List<BancoDados.Recibo> recibos = lerRecibos(pacote);
        for (BancoDados.Recibo r : recibos) {
            RECIBOS_ENVIADOS_EM.remove(r.id() + "|" + r.nick());
        }
        try {
            Util.banco().recibosReplicados(recibos);
        } catch (SQLException e) {
            // Continuam marcados: serão reenviados e a mesclagem no par é idempotente.
        }
    }

    /** Envia ao par e espera o ack por até 1,5 s. false = ficou pendente (será reenviada). */
    static boolean replicarSincrono(MensagemChat m, Usuario remetente) {
        CanalSeguro canal = saida;
        if (canal == null) {
            return false;
        }
        CompletableFuture<Boolean> futuro = new CompletableFuture<>();
        AGUARDANDO.put(m.id, futuro);
        ENVIADAS_EM.put(m.id, System.currentTimeMillis());
        try {
            canal.enviar(pacoteMensagem(m, remetente));
            boolean ok = futuro.get(TIMEOUT_SINCRONO_MS, TimeUnit.MILLISECONDS);
            if (ok) {
                Eventos.registrar("Replicada no par (id " + m.id.substring(0, 8) + ")");
            }
            return ok;
        } catch (Exception e) {
            AGUARDANDO.remove(m.id);
            return false;
        }
    }

    private static JsonObject pacoteMensagem(MensagemChat m, Usuario remetente) {
        JsonObject pacote = Protocolo.pacote("repl-msg");
        pacote.add("msg", Protocolo.json(m));
        if (remetente != null) {
            pacote.add("usuario", Protocolo.json(remetente));
        }
        return pacote;
    }

    /** Reenvia periodicamente o que está em replicacao_pendente (par voltou, ack perdido...). */
    private static void drenar() {
        while (!encerrado) {
            dormir(2000);
            CanalSeguro canal = saida;
            if (canal == null || !Util.banco().disponivel()) {
                continue;
            }
            try {
                List<MensagemChat> pendentes = Util.banco().pendentesReplicacao(200);
                long agora = System.currentTimeMillis();
                for (MensagemChat m : pendentes) {
                    Long enviada = ENVIADAS_EM.get(m.id);
                    if (AGUARDANDO.containsKey(m.id) || (enviada != null && agora - enviada < REENVIO_MS)) {
                        continue;
                    }
                    ENVIADAS_EM.put(m.id, agora);
                    Util.banco().contarTentativa(m.id);
                    canal.enviar(pacoteMensagem(m, Util.banco().usuario(m.de)));
                }
                List<BancoDados.Recibo> recibos = new java.util.ArrayList<>();
                for (BancoDados.Recibo r : Util.banco().recibosPendentes(500)) {
                    Long enviado = RECIBOS_ENVIADOS_EM.get(r.id() + "|" + r.nick());
                    if (enviado == null || agora - enviado >= REENVIO_MS) {
                        RECIBOS_ENVIADOS_EM.put(r.id() + "|" + r.nick(), agora);
                        recibos.add(r);
                    }
                }
                if (!recibos.isEmpty()) {
                    canal.enviar(pacoteRecibos("repl-receipt", recibos));
                }
            } catch (SQLException | IOException e) {
                // Banco ou link caiu durante a drenagem: nova tentativa no próximo ciclo.
            }
        }
    }

    private static void pingar() {
        while (!encerrado) {
            dormir(3000);
            CanalSeguro canal = saida;
            if (canal != null) {
                try {
                    canal.enviar(Protocolo.pacote("peer-ping"));
                } catch (IOException e) {
                    canal.close();
                }
            }
        }
    }

    private static void enviarUsuariosConhecidos(CanalSeguro canal) {
        try {
            Map<String, String> senhas = Util.banco().senhas();
            for (Usuario u : Util.banco().usuarios()) {
                JsonObject pacote = Protocolo.pacote("repl-user");
                pacote.add("usuario", Protocolo.json(u));
                pacote.addProperty("senhaHash", senhas.get(u.nick)); // nunca a senha: só o hash PBKDF2
                canal.enviar(pacote);
            }
        } catch (SQLException | IOException e) {
            // Usuários também chegam junto de cada mensagem replicada.
        }
    }

    static void replicarUsuario(Usuario u, String cliente) {
        CanalSeguro canal = saida;
        if (canal != null) {
            JsonObject pacote = Protocolo.pacote("repl-user");
            Usuario copia = u.normalizado();
            copia.cliente = cliente;
            copia.vistoEm = System.currentTimeMillis();
            copia.criadoEm = 0; // veio do hello do cliente: não é confiável; o par usa o próprio cadastro
            pacote.add("usuario", Protocolo.json(copia));
            pacote.addProperty("senhaHash", Central.hashSenha(u.nick));
            enviarSemEsperar(canal, pacote);
        }
    }

    static void enviarPresenca(List<Usuario> online) {
        CanalSeguro canal = saida;
        if (canal != null) {
            JsonObject pacote = Protocolo.pacote("peer-presence");
            pacote.add("usuarios", Protocolo.json(online));
            enviarSemEsperar(canal, pacote);
        }
    }

    static void encaminharDigitando(JsonObject digitando) {
        CanalSeguro canal = saida;
        if (canal != null) {
            JsonObject pacote = Protocolo.pacote("peer-typing");
            pacote.add("pacote", digitando);
            enviarSemEsperar(canal, pacote);
        }
    }

    private static void enviarSemEsperar(CanalSeguro canal, JsonObject pacote) {
        try {
            canal.enviar(pacote);
        } catch (IOException e) {
            canal.close();
        }
    }

    // ------------------------------------------------------------------ entrada

    private static void aceitar(ServerSocket servidor) {
        while (!servidor.isClosed()) {
            try {
                Socket socket = servidor.accept();
                Thread.ofVirtual().name("replicacao-par").start(() -> atenderPar(socket));
            } catch (IOException e) {
                if (!servidor.isClosed()) {
                    RegistroErros.servidor("replicacao", null, null, "Replicacao:aceitar", e);
                }
            }
        }
    }

    private static void atenderPar(Socket socket) {
        String ip = socket.getInetAddress().getHostAddress();
        try (socket) {
            socket.setSoTimeout(12000);
            CanalSeguro canal = new CanalSeguro(socket, Cripto.global(), Cripto.CANAL_REPLICACAO, true);
            JsonObject hello = canal.receber();
            if (!"peer-hello".equals(Protocolo.op(hello))) {
                return;
            }
            nomePar = Protocolo.texto(hello, "servidor", "?");
            synchronized (Replicacao.class) {
                entradasAtivas++;
            }
            ultimoContatoPar = System.currentTimeMillis();
            JsonObject resposta = Protocolo.pacote("peer-hello-ack");
            resposta.addProperty("servidor", Util.nome());
            canal.enviar(resposta);
            Eventos.registrar("Middleware " + nomePar + " (" + ip + ") conectou para replicar no banco " + Util.nome());
            while (!encerrado) {
                JsonObject pacote = canal.receber();
                ultimoContatoPar = System.currentTimeMillis();
                switch (Protocolo.op(pacote)) {
                    case "repl-msg" -> canal.enviar(gravarReplica(pacote));
                    case "repl-user" -> {
                        Usuario u = Protocolo.objeto(pacote.get("usuario"), Usuario.class);
                        if (u != null && Protocolo.validarNick(u.nick) != null) {
                            try {
                                long visto = Math.max(u.vistoEm, 1);
                                Util.banco().salvarUsuario(u.normalizado(), u.cliente, visto, u.criadoEm > 0 ? u.criadoEm : visto);
                                String hash = Protocolo.texto(pacote, "senhaHash", null);
                                if (hash != null) {
                                    Util.banco().definirSenha(u.nick, hash, true);
                                    Central.senhaDoPar(u.nick, hash);
                                }
                            } catch (SQLException e) {
                                RegistroErros.servidor("replicacao", nomePar, ip, "Replicacao:repl-user", e);
                            }
                        }
                    }
                    case "repl-receipt" -> {
                        List<BancoDados.Recibo> recibos = lerRecibos(pacote);
                        try {
                            Central.recibosDoPar(recibos);
                            canal.enviar(pacoteRecibos("repl-receipt-ack", recibos));
                        } catch (SQLException e) {
                            RegistroErros.servidor("replicacao", nomePar, ip, "Replicacao:repl-receipt", e);
                        }
                    }
                    case "peer-presence" -> Central.presencaDoPar(Protocolo.GSON.fromJson(pacote.get("usuarios"),
                            new TypeToken<List<Usuario>>() { }.getType()));
                    case "peer-typing" -> Central.entregarDigitando(pacote.getAsJsonObject("pacote"));
                    case "peer-ping" -> canal.enviar(Protocolo.pacote("peer-pong"));
                    default -> {
                        // Operação desconhecida: ignorada para manter compatibilidade.
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            if (!encerrado) {
                Eventos.registrar("Replicação de entrada do par encerrada: " + e.getMessage());
            }
        } finally {
            synchronized (Replicacao.class) {
                entradasAtivas = Math.max(0, entradasAtivas - 1);
                if (entradasAtivas == 0) {
                    Central.presencaDoPar(List.of());
                }
            }
        }
    }

    private static JsonObject gravarReplica(JsonObject pacote) {
        MensagemChat m = Protocolo.objeto(pacote.get("msg"), MensagemChat.class);
        Usuario u = pacote.has("usuario") ? Protocolo.objeto(pacote.get("usuario"), Usuario.class) : null;
        JsonObject ack = Protocolo.pacote("repl-ack");
        ack.addProperty("id", m.id);
        ack.addProperty("de", m.de);
        try {
            Central.receberDoPar(m, u == null ? null : u.normalizado());
            ack.addProperty("ok", true);
        } catch (SQLException e) {
            RegistroErros.servidor("replicacao", nomePar, null, "Replicacao:gravarReplica", e);
            ack.addProperty("ok", false);
            ack.addProperty("erro", e.getMessage());
        }
        return ack;
    }

    private static void dormir(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
