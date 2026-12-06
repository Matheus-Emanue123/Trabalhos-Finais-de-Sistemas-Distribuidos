package com.mycompany.chat_cliente_web;

import chat.comum.Protocolo;
import chat.comum.Usuario;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.websocket.CloseReason;
import jakarta.websocket.EndpointConfig;
import jakarta.websocket.OnClose;
import jakarta.websocket.OnError;
import jakarta.websocket.OnMessage;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import jakarta.websocket.server.ServerEndpoint;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Gateway WebSocket do cliente web (/chat/ws).
 *
 * <pre>
 * navegador ──WebSocket (JSON; wss:// em https)──► GatewayChat (GlassFish)
 *           ◄────────────────────────────────────  │
 *                                                  └─ ConexaoChat ──TCP JSON+AES-GCM──► middleware A (ou B)
 * </pre>
 * Também entrega aos navegadores os avisos de publicidade que o {@link GatewayPublicidade}
 * recebe por multicast (navegadores não recebem UDP multicast diretamente).
 */
@ServerEndpoint("/ws")
public class GatewayChat {
    private static final Set<Session> SESSOES = ConcurrentHashMap.newKeySet();
    private static final String HOST = "host";

    private volatile InterfaceMiddlewareWeb middleware;

    @OnOpen
    public void abrir(Session sessao, EndpointConfig config) {
        sessao.getUserProperties().put(HOST, String.valueOf(sessao.getRequestURI().getHost()));
        sessao.setMaxIdleTimeout(0);
        SESSOES.add(sessao);
        JsonObject publicidade = GatewayPublicidade.ultimo();
        if (publicidade != null) {
            enviar(sessao, publicidade.toString());
        }
    }

    /**
     * Primeiro quadro da aba: {"op":"login", nick, senha, avatar, cor}. O perfil vem do
     * sessionStorage da aba (não da sessão HTTP, que é compartilhada por todas as abas do
     * navegador). A senha só segue para o middleware dentro do canal AES-GCM; quem confere é ele.
     */
    private void login(Session sessao, JsonObject p) throws IOException {
        String nick = Protocolo.validarNick(Protocolo.texto(p, "nick", null));
        if (nick == null) {
            sessao.close(new CloseReason(CloseReason.CloseCodes.VIOLATED_POLICY, "Nickname inválido"));
            return;
        }
        Usuario perfil = new Usuario(nick, Protocolo.texto(p, "avatar", null), Protocolo.texto(p, "cor", null)).normalizado();
        sessao.getUserProperties().put(HOST, sessao.getUserProperties().get(HOST) + "/" + nick);
        middleware = new InterfaceMiddlewareWeb(perfil, Protocolo.texto(p, "senha", ""), pacote -> enviar(sessao, pacote.toString()),
                (estado, servidor, endereco, detalhe) -> {
                    JsonObject aviso = Protocolo.pacote("estado");
                    aviso.addProperty("estado", estado.name());
                    aviso.addProperty("servidor", servidor);
                    aviso.addProperty("endereco", endereco);
                    aviso.addProperty("detalhe", detalhe);
                    enviar(sessao, aviso.toString());
                });
        middleware.iniciar();
    }

    /** Pedidos do navegador: send, typing, receipt e demo-error. Nada é repassado sem validação. */
    @OnMessage
    public void receber(Session sessao, String texto) {
        try {
            JsonObject p = JsonParser.parseString(texto).getAsJsonObject();
            if (middleware == null) {
                if ("login".equals(Protocolo.op(p))) {
                    login(sessao, p);
                }
                return;
            }
            switch (Protocolo.op(p)) {
                case "send" -> middleware.enviar(Protocolo.texto(p, "id", null), Protocolo.texto(p, "para", "*"),
                        Protocolo.texto(p, "texto", ""), Protocolo.texto(p, "estilo", "fala"), Protocolo.texto(p, "figurinha", null));
                case "receipt" -> {
                    java.util.List<String> ids = new java.util.ArrayList<>();
                    if (p.has("ids") && p.get("ids").isJsonArray()) {
                        for (com.google.gson.JsonElement e : p.getAsJsonArray("ids")) {
                            if (e.isJsonPrimitive() && ids.size() < 500) {
                                ids.add(e.getAsString());
                            }
                        }
                    }
                    middleware.recibos(ids, Protocolo.texto(p, "estado", ""));
                }
                case "typing" -> middleware.digitando(Protocolo.texto(p, "para", "*"), Protocolo.logico(p, "ativo", false));
                case "demo-error" -> {
                    try {
                        throw new IllegalStateException("Erro Web provocado para demonstração");
                    } catch (IllegalStateException e) {
                        InterfaceMiddlewareWeb.registrar((String) sessao.getUserProperties().get(HOST), "GatewayChat:demonstrarErro", e);
                    }
                }
                default -> {
                    // Operação desconhecida do navegador: ignorada.
                }
            }
        } catch (RuntimeException | IOException e) {
            InterfaceMiddlewareWeb.registrar((String) sessao.getUserProperties().get(HOST), "GatewayChat:receber", e);
        }
    }

    @OnClose
    public void fechar(Session sessao) {
        SESSOES.remove(sessao);
        if (middleware != null) {
            middleware.encerrar();
        }
    }

    @OnError
    public void erro(Session sessao, Throwable erro) {
        if (!(erro instanceof IOException)) {
            InterfaceMiddlewareWeb.registrar(sessao == null ? null : (String) sessao.getUserProperties().get(HOST), "GatewayChat:erro", erro);
        }
    }

    /** Session.getBasicRemote não é thread-safe: serializamos os envios por sessão. */
    static void enviar(Session sessao, String json) {
        if (!sessao.isOpen()) {
            return;
        }
        synchronized (sessao) {
            try {
                sessao.getBasicRemote().sendText(json);
            } catch (IOException | IllegalStateException e) {
                // Aba fechada durante o envio.
            }
        }
    }

    static void difundir(String json) {
        for (Session s : SESSOES) {
            enviar(s, json);
        }
    }
}
