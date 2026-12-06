package chat.comum;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Protocolo JSON v1 compartilhado por middleware, cliente desktop, gateway web e cliente Python.
 * Todo pacote tem o campo {@code op}. Operações:
 * <pre>
 * Cliente → middleware
 *   hello   {cliente, usuario:{nick,avatar,cor}}       identifica a sessão
 *   send    {msg:MensagemChat}                          envia mensagem (id gerado pelo cliente)
 *   typing  {para, ativo}                               indicador "digitando..."
 *   receipt {ids[], estado}                             recibo do destinatário: "entregue" (chegou ao
 *                                                       aparelho) ou "lida" (conversa aberta e janela em foco)
 *   ping    {}                                          batimento da conexão
 * Middleware → cliente
 *   welcome {servidor, papel, usuarios[], historico[], publicidade}
 *   ack     {id, ok, criadoEm, servidor, replicado, erro?}  confirmação após gravar no banco
 *   replicated {id}                                     mensagem chegou ao banco do reserva
 *   message {msg}                                       nova mensagem para o cliente
 *   receipt {id, estado}                                ao remetente: "entregue" (✓✓ cinza) ou "lida" (✓✓ azul);
 *                                                       na sala geral, só quando TODOS os membros entregaram/leram
 *   presence {usuarios[]}                               lista de contatos/online
 *   typing  {de, para, ativo}
 *   pong    {servidor}
 *   error   {codigo, texto}
 * Middleware ↔ middleware (canal de replicação)
 *   peer-hello {servidor}  repl-msg {msg}  repl-user {usuario}  repl-ack {id}
 *   repl-receipt {recibos[]}  repl-receipt-ack {recibos[]}
 *   peer-presence {usuarios[]}  peer-typing {...}  peer-ping/peer-pong
 * Multicast de publicidade
 *   ad {seq, arquivo, titulo, emissor, intervalo}
 * </pre>
 */
public final class Protocolo {
    public static final int VERSAO = 1;
    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private Protocolo() {
    }

    public static JsonObject pacote(String op) {
        JsonObject pacote = new JsonObject();
        pacote.addProperty("op", op);
        pacote.addProperty("v", VERSAO);
        return pacote;
    }

    public static String op(JsonObject pacote) {
        JsonElement op = pacote.get("op");
        return op == null || op.isJsonNull() ? "" : op.getAsString();
    }

    public static JsonElement json(Object objeto) {
        return GSON.toJsonTree(objeto);
    }

    public static <T> T objeto(JsonElement json, Class<T> tipo) {
        return GSON.fromJson(json, tipo);
    }

    public static String texto(JsonObject pacote, String campo, String padrao) {
        JsonElement valor = pacote.get(campo);
        return valor == null || valor.isJsonNull() ? padrao : valor.getAsString();
    }

    public static boolean logico(JsonObject pacote, String campo, boolean padrao) {
        JsonElement valor = pacote.get(campo);
        return valor == null || valor.isJsonNull() ? padrao : valor.getAsBoolean();
    }

    public static long longo(JsonObject pacote, String campo, long padrao) {
        JsonElement valor = pacote.get(campo);
        return valor == null || valor.isJsonNull() ? padrao : valor.getAsLong();
    }

    /** Nickname aceito: 1–24 caracteres visíveis, sem "*" (reservado para a sala geral). */
    public static String validarNick(String nick) {
        if (nick == null) {
            return null;
        }
        String limpo = nick.strip().replaceAll("\\s+", " ");
        if (limpo.isEmpty() || limpo.length() > 24 || limpo.chars().anyMatch(ch -> "*<>&\"'`\\".indexOf(ch) >= 0 || Character.isISOControl(ch) || Character.isSurrogate((char) ch))) {
            // Sem emoji/caracteres fora do BMP: o Collator do Java e a collation do MySQL divergem neles.
            // '*' é a sala geral; <>&"'`\ evitam que um nick vire HTML/rich text em Swing, Qt ou navegador.
            return null;
        }
        return limpo;
    }
}
