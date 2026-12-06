package br.ufci.memoria.gateway;

import br.ufci.memoria.common.GameException;
import br.ufci.memoria.common.GameListener;
import br.ufci.memoria.common.MemoryGameService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.rmi.NoSuchObjectException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.server.UnicastRemoteObject;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import br.ufci.memoria.Logs;

/**
 * GATEWAY WEB = cliente Java RMI + servidor HTTP.
 * <p>
 * O navegador não fala RMI. Este processo Java faz a ponte:
 * <pre>
 *   navegador --HTTP POST /api/action--> gateway --RMI flipCard()--> servidor
 *   navegador <--SSE "state"------------ gateway <--RMI onState()--- servidor (callback)
 * </pre>
 * Cada jogador pode rodar o seu próprio gateway na própria máquina (recomendado
 * para a demonstração com hosts distintos) ou abrir o gateway de outro host.
 */
public class WebGateway {

    private final String serverHost;
    private final int registryPort;
    private final int callbackPort;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    // THREADS: Platform Thread única (daemon), agendada a cada 5 s para limpar abas fechadas.
    private final ScheduledExecutorService reaper = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "session-reaper");
        t.setDaemon(true);
        return t;
    });
    private volatile MemoryGameService service;
    private HttpServer http;

    public WebGateway(String serverHost, int registryPort, int callbackPort) {
        this.serverHost = serverHost;
        this.registryPort = registryPort;
        this.callbackPort = callbackPort;
    }

    /**
     * Sobe o HTTP na porta pedida; se ela estiver ocupada (ex.: GlassFish na 8080), tenta as
     * próximas de 10 em 10 (8090, 8100…). Retorna a porta realmente usada.
     */
    public int start(int httpPort) throws IOException {
        int porta = httpPort;
        for (int tentativa = 0; ; tentativa++, porta += 10) {
            try {
                http = HttpServer.create(new InetSocketAddress("0.0.0.0", porta), 64);
                break;
            } catch (java.net.BindException ocupada) {
                if (tentativa == 4) throw ocupada;
                System.out.println("Porta HTTP " + porta + " ocupada; tentando " + (porta + 10) + "...");
            }
        }
        // THREADS: Virtual Threads (uma por requisição).
        //  - Cada aba do navegador mantém um canal SSE aberto o tempo todo (/api/events), parado
        //    esperando os callbacks do servidor, e faz requisições curtas a cada jogada. Com threads
        //    do sistema operacional, cada aba aberta prenderia uma thread pesada; com virtual
        //    threads isso custa poucos KB, então dá para atender muitas abas sem um pool grande.
        http.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        http.createContext("/api/login", this::handleLogin);
        http.createContext("/api/events", this::handleEvents);
        http.createContext("/api/action", this::handleAction);
        http.createContext("/api/config", ex -> sendJson(ex, 200,
                "{\"server\":" + Json.str(serverHost + ":" + registryPort)
                        + ",\"gateway\":" + Json.str(System.getProperty("java.rmi.server.hostname")) + "}"));
        http.createContext("/", this::handleStatic);
        http.start();
        reaper.scheduleAtFixedRate(this::reapSessions, 5, 5, TimeUnit.SECONDS);
        Logs.gateway("HTTP em http://" + System.getProperty("java.rmi.server.hostname") + ":" + porta
                + "  (cliente RMI de " + serverHost + ":" + registryPort + ", callbacks na porta " + callbackPort + ")");
        try {
            service();
            Logs.gateway("conectado ao servidor RMI.");
        } catch (RemoteException e) {
            Logs.gateway("servidor RMI ainda indisponível (" + e.getMessage() + "). Tentaremos de novo a cada jogada.");
        }
        return porta;
    }

    /** Desliga o HTTP, desregistra as sessões no servidor e desexporta os callbacks. */
    public void stop() {
        if (http != null) http.stop(0);
        reaper.shutdownNow();
        for (Session s : sessions.values()) {
            try { rmi(svc -> { svc.unregister(s.playerId); return null; }); } catch (Exception ignored) { }
            unexport(s);
        }
        sessions.clear();
        Logs.gateway("gateway desligado");
    }

    // =========================================================== RMI

    /** Obtém (e guarda) o stub remoto via lookup no RMI Registry do servidor. */
    private MemoryGameService service() throws RemoteException {
        MemoryGameService s = service;
        if (s == null) {
            try {
                s = (MemoryGameService) LocateRegistry.getRegistry(serverHost, registryPort)
                        .lookup(MemoryGameService.BINDING_NAME);
                service = s;
            } catch (java.rmi.NotBoundException e) {
                throw new RemoteException("serviço não registrado no servidor", e);
            }
        }
        return s;
    }

    private interface RemoteCall<T> {
        T call(MemoryGameService s) throws RemoteException, GameException;
    }

    /** Executa uma chamada RMI; se a conexão caiu, refaz o lookup e tenta mais uma vez. */
    private <T> T rmi(RemoteCall<T> call) throws RemoteException, GameException {
        try {
            return call.call(service());
        } catch (RemoteException e) {
            service = null;
            return call.call(service());
        }
    }

    // =========================================================== HTTP

    private void handleLogin(HttpExchange ex) throws IOException {
        if (!"POST".equals(ex.getRequestMethod())) { sendJson(ex, 405, error("Use POST")); return; }
        Map<String, String> form = parseForm(readBody(ex));
        String name = form.getOrDefault("name", "Jogador");
        Session s = new Session(UUID.randomUUID().toString(), name);
        try {
            // exporta o objeto de callback: o servidor poderá invocar métodos nele remotamente
            GameListener stub = (GameListener) UnicastRemoteObject.exportObject(s, callbackPort);
            s.playerId = rmi(svc -> svc.register(name, stub));
            sessions.put(s.sid, s);
            Logs.gateway("" + name + " entrou (sessão " + s.sid.substring(0, 8) + ")");
            sendJson(ex, 200, "{\"ok\":true,\"sid\":" + Json.str(s.sid) + ",\"playerId\":" + Json.str(s.playerId) + "}");
        } catch (RemoteException | GameException e) {
            unexport(s);
            sendJson(ex, 503, error("Não foi possível falar com o servidor RMI em " + serverHost + ":" + registryPort
                    + ". Verifique se ele está rodando e se o IP está correto."));
        }
    }

    /** Canal Server-Sent Events: fica aberto e recebe os eventos empurrados pelos callbacks RMI. */
    private void handleEvents(HttpExchange ex) throws IOException {
        Map<String, String> q = parseForm(ex.getRequestURI().getRawQuery());
        Session s = sessions.get(q.getOrDefault("sid", ""));
        if (s == null) { sendJson(ex, 404, error("Sessão expirada")); return; }
        ex.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.getResponseHeaders().set("Connection", "keep-alive");
        ex.sendResponseHeaders(200, 0);
        Session.Stream out = new Session.Stream(ex.getResponseBody());
        s.streams.add(out);
        s.lastSeen = System.currentTimeMillis();
        s.push("hello", "{\"playerId\":" + Json.str(s.playerId) + ",\"name\":" + Json.str(s.name) + "}");
        s.push("lobby", s.lastLobby);
        s.push("state", s.lastState);
        try {
            while (s.streams.contains(out) && sessions.containsKey(s.sid)) {
                Thread.sleep(10_000);
                out.write(": keep-alive\n\n".getBytes(StandardCharsets.UTF_8));
                s.lastSeen = System.currentTimeMillis();
            }
        } catch (IOException | InterruptedException ignored) {
            // navegador fechou a aba / perdeu a conexão
        } finally {
            s.streams.remove(out);
            s.lastSeen = System.currentTimeMillis();
            out.close();
        }
    }

    private void handleAction(HttpExchange ex) throws IOException {
        if (!"POST".equals(ex.getRequestMethod())) { sendJson(ex, 405, error("Use POST")); return; }
        Map<String, String> f = parseForm(readBody(ex));
        Session s = sessions.get(f.getOrDefault("sid", ""));
        if (s == null) { sendJson(ex, 401, error("Sessão expirada. Recarregue a página.")); return; }
        s.lastSeen = System.currentTimeMillis();
        String pid = s.playerId;
        try {
            String action = f.getOrDefault("action", "");
            switch (action) {
                case "create":
                    String roomId = rmi(svc -> svc.createRoom(pid, f.getOrDefault("theme", "zodiac"),
                            num(f, "pairs", 12), num(f, "maxPlayers", 3)));
                    sendJson(ex, 200, "{\"ok\":true,\"roomId\":" + Json.str(roomId) + "}");
                    return;
                case "join":    rmi(svc -> { svc.joinRoom(pid, f.get("roomId")); return null; }); break;
                case "leave":   rmi(svc -> { svc.leaveRoom(pid); return null; }); break;
                case "start":   rmi(svc -> { svc.startGame(pid); return null; }); break;
                case "restart": rmi(svc -> { svc.restart(pid); return null; }); break;
                case "flip":    rmi(svc -> { svc.flipCard(pid, num(f, "row", -1), num(f, "col", -1)); return null; }); break;
                default: sendJson(ex, 400, error("Ação desconhecida: " + action)); return;
            }
            sendJson(ex, 200, "{\"ok\":true}");
        } catch (GameException e) {
            sendJson(ex, 200, error(e.getMessage()));
        } catch (RemoteException e) {
            Logs.erro("gateway", "chamada RMI falhou", e);
            sendJson(ex, 503, error("Servidor RMI indisponível: " + e.getMessage()));
        }
    }

    private void handleStatic(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if (path.equals("/")) path = "/index.html";
        if (path.contains("..")) { ex.sendResponseHeaders(400, -1); ex.close(); return; }
        byte[] data = null;
        Path dev = Paths.get("web" + path);  // modo desenvolvimento: pasta web/ ao lado
        if (Files.isRegularFile(dev)) data = Files.readAllBytes(dev);
        if (data == null) {
            try (InputStream in = WebGateway.class.getResourceAsStream("/web" + path)) {
                if (in != null) data = in.readAllBytes();
            }
        }
        if (data == null) {
            byte[] nf = "404".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(404, nf.length);
            ex.getResponseBody().write(nf);
            ex.close();
            return;
        }
        ex.getResponseHeaders().set("Content-Type", mime(path));
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.sendResponseHeaders(200, data.length);
        ex.getResponseBody().write(data);
        ex.close();
    }

    // =========================================================== sessões

    /** Aba fechada há mais de 15 s: desregistra no servidor e remove o callback. */
    private void reapSessions() {
        long now = System.currentTimeMillis();
        for (Session s : sessions.values()) {
            if (s.streams.isEmpty() && now - s.lastSeen > 15_000) {
                sessions.remove(s.sid);
                try {
                    rmi(svc -> { svc.unregister(s.playerId); return null; });
                } catch (Exception ignored) { }
                unexport(s);
                Logs.gateway("sessão de " + s.name + " encerrada (aba fechada)");
            }
        }
    }

    private static void unexport(Session s) {
        try {
            UnicastRemoteObject.unexportObject(s, true);
        } catch (NoSuchObjectException ignored) { }
    }

    // =========================================================== util

    private static int num(Map<String, String> f, String k, int def) {
        try { return Integer.parseInt(f.get(k)); } catch (Exception e) { return def; }
    }

    private static String error(String msg) {
        return "{\"ok\":false,\"error\":" + Json.str(msg) + "}";
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            in.transferTo(bos);
            return bos.toString(StandardCharsets.UTF_8);
        }
    }

    private static Map<String, String> parseForm(String s) {
        Map<String, String> m = new HashMap<>();
        if (s == null || s.isEmpty()) return m;
        for (String kv : s.split("&")) {
            int i = kv.indexOf('=');
            if (i <= 0) continue;
            m.put(URLDecoder.decode(kv.substring(0, i), StandardCharsets.UTF_8),
                  URLDecoder.decode(kv.substring(i + 1), StandardCharsets.UTF_8));
        }
        return m;
    }

    private static void sendJson(HttpExchange ex, int code, String json) throws IOException {
        byte[] data = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(code, data.length);
        ex.getResponseBody().write(data);
        ex.close();
    }

    private static String mime(String path) {
        if (path.endsWith(".html")) return "text/html; charset=utf-8";
        if (path.endsWith(".css")) return "text/css; charset=utf-8";
        if (path.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (path.endsWith(".svg")) return "image/svg+xml";
        if (path.endsWith(".png")) return "image/png";
        if (path.endsWith(".webp")) return "image/webp";
        if (path.endsWith(".ico")) return "image/x-icon";
        return "application/octet-stream";
    }
}
