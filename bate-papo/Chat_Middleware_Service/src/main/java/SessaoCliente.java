import chat.comum.CanalSeguro;
import chat.comum.MensagemChat;
import chat.comum.Protocolo;
import chat.comum.Usuario;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.Set;

/**
 * Uma conexão de cliente. Fluxo: hello → welcome → laço de pacotes (send/typing/ping).
 * A sessão sempre usa o nickname do hello como remetente: um cliente não consegue
 * enviar mensagens em nome de outro alterando o campo "de".
 */
public final class SessaoCliente {
    private static final Set<String> CLIENTES = Set.of("desktop", "web", "python");

    private final String servico;
    private final CanalSeguro canal;
    private volatile Usuario usuario;
    private volatile String cliente;

    SessaoCliente(String servico, CanalSeguro canal) {
        this.servico = servico;
        this.canal = canal;
    }

    public Usuario usuario() {
        return usuario;
    }

    public String nick() {
        Usuario u = usuario;
        return u == null ? null : u.nick;
    }

    public String cliente() {
        return cliente;
    }

    public String servico() {
        return servico;
    }

    public String ip() {
        return canal.socket().getInetAddress().getHostAddress();
    }

    void atender() throws IOException {
        // O cliente envia ping a cada 5 s; 20 s sem nada indica conexão morta.
        canal.socket().setSoTimeout(20000);
        try {
            JsonObject hello = canal.receber();
            if (!"hello".equals(Protocolo.op(hello)) || !hello.has("usuario")) {
                erro("hello-esperado", "O primeiro pacote deve ser hello");
                return;
            }
            Usuario recebido = Protocolo.objeto(hello.get("usuario"), Usuario.class);
            String nick = recebido == null ? null : Protocolo.validarNick(recebido.nick);
            if (nick == null) {
                erro("nick-invalido", "Nickname inválido (1 a 24 caracteres, sem * < > & aspas)");
                return;
            }
            recebido.nick = nick;
            String tipo = Protocolo.texto(hello, "cliente", servico);
            cliente = CLIENTES.contains(tipo) ? tipo : servico;

            // Autenticação: o nick é a identidade; a senha (PBKDF2 no banco) impede que
            // outra pessoa entre com o mesmo nick e leia as conversas privadas dele.
            String alvo = ip() + "|" + nick.toLowerCase(java.util.Locale.ROOT); // por IP+nick: o gateway web concentra vários usuários num IP
            if (bloqueado(alvo)) {
                erro("muitas-tentativas", "Muitas tentativas de senha para este nick; aguarde 1 minuto");
                return;
            }
            Central.Login login = Central.autenticar(nick, Protocolo.texto(hello, "senha", ""));
            if ("senha-incorreta".equals(login.codigo())) {
                registrarFalha(alvo);
            }
            if (login.erro() != null) {
                Eventos.registrar("Login recusado para " + nick + " de " + ip() + ": " + login.erro());
                erro(login.codigo(), login.erro());
                return;
            }
            recebido.nick = login.nick(); // grafia canônica cadastrada ("ana" → "Ana")
            usuario = recebido.normalizado();
            usuario.cliente = cliente;

            // A sessão entra na difusão ANTES de ler o histórico; o que chegar nesse meio-tempo
            // fica guardado e é enviado logo após o welcome (o cliente descarta ids repetidos).
            Central.entrou(this);
            try {
                canal.enviar(Central.boasVindas(this));
                liberar();
                while (true) {
                    JsonObject pacote = canal.receber();
                    switch (Protocolo.op(pacote)) {
                        case "send" -> Central.receberDoCliente(this, Protocolo.objeto(pacote.get("msg"), MensagemChat.class));
                        case "receipt" -> Central.receberRecibos(this, pacote);
                        case "typing" -> Central.digitando(this, Protocolo.texto(pacote, "para", MensagemChat.SALA_GERAL),
                                Protocolo.logico(pacote, "ativo", false));
                        case "ping" -> {
                            JsonObject pong = Protocolo.pacote("pong");
                            pong.addProperty("servidor", Util.nome());
                            enviar(pong);
                        }
                        case "bye" -> {
                            return;
                        }
                        default -> erro("op-desconhecida", "Operação não suportada: " + Protocolo.op(pacote));
                    }
                }
            } finally {
                Central.saiu(this);
            }
        } catch (SocketTimeoutException e) {
            Eventos.registrar("Sessão " + descricao() + " sem batimento; encerrada");
        } catch (SecurityException e) {
            // Envelope com tag inválida: chave errada ou pacote adulterado.
            RegistroErros.servidor(servico, descricao(), ip(), "SessaoCliente:atender", e);
            Eventos.registrar("Pacote rejeitado de " + ip() + ": " + e.getMessage());
        } catch (IOException e) {
            if (usuario == null) {
                throw e;
            }
        }
    }

    /** Limite de tentativas: 5 senhas erradas por IP+nick em 60 s bloqueiam esse par até a janela passar. */
    private static final java.util.Map<String, java.util.Deque<Long>> FALHAS = new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean bloqueado(String ip) {
        java.util.Deque<Long> f = FALHAS.get(ip);
        if (f == null) {
            return false;
        }
        synchronized (f) {
            long limite = System.currentTimeMillis() - 60000;
            while (!f.isEmpty() && f.peekFirst() < limite) {
                f.pollFirst();
            }
            return f.size() >= 5;
        }
    }

    private static void registrarFalha(String ip) {
        java.util.Deque<Long> f = FALHAS.computeIfAbsent(ip, k -> new java.util.ArrayDeque<>());
        synchronized (f) {
            f.addLast(System.currentTimeMillis());
        }
    }

    private final java.util.List<JsonObject> antesDoWelcome = new java.util.ArrayList<>();
    private boolean liberada;

    /** Envio seguro a partir de qualquer thread; falha encerra a sessão. */
    public boolean enviar(JsonObject pacote) {
        synchronized (antesDoWelcome) {
            if (!liberada) {
                antesDoWelcome.add(pacote);
                return true;
            }
        }
        try {
            canal.enviar(pacote);
            return true;
        } catch (IOException e) {
            fechar();
            return false;
        }
    }

    private void liberar() throws IOException {
        synchronized (antesDoWelcome) {
            for (JsonObject p : antesDoWelcome) {
                canal.enviar(p);
            }
            antesDoWelcome.clear();
            liberada = true;
        }
    }

    private void erro(String codigo, String texto) {
        JsonObject erro = Protocolo.pacote("error");
        erro.addProperty("codigo", codigo);
        erro.addProperty("texto", texto);
        try {
            canal.enviar(erro); // direto: pode ser antes do welcome
        } catch (IOException e) {
            fechar();
        }
    }

    public String descricao() {
        return (nick() == null ? "?" : nick()) + "@" + servico + "/" + canal.remoto();
    }

    void fechar() {
        canal.close();
    }
}
