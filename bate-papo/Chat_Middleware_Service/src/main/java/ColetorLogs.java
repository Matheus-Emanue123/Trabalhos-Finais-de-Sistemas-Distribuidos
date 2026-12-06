import chat.comum.Cripto;
import chat.comum.Protocolo;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Coletor independente de logs de clientes: POST /errors com envelope AES-GCM (canal "logs")
 * contendo {"tipo","computador","origem","mensagem"}. Grava client_&lt;tipo&gt;_errors.log.
 */
public final class ColetorLogs {
    private HttpServer servidor;
    private ExecutorService executor;

    public synchronized void iniciar() throws IOException {
        if (servidor != null) {
            return;
        }
        int porta = Util.config().inteiro("porta.logs", 6664);
        HttpServer novo = HttpServer.create(new InetSocketAddress(Util.enderecoBind(), porta), 0);
        executor = Executors.newVirtualThreadPerTaskExecutor();
        novo.setExecutor(executor);
        novo.createContext("/errors", this::atender);
        novo.start();
        servidor = novo;
        Eventos.registrar("Coletor de logs ouvindo na porta " + porta);
    }

    private void atender(HttpExchange troca) throws IOException {
        int status = 204;
        try (troca) {
            if (!"POST".equals(troca.getRequestMethod())) {
                status = 405;
            } else {
                String envelope = new String(troca.getRequestBody().readNBytes(64 * 1024), StandardCharsets.UTF_8);
                try {
                    JsonObject corpo = JsonParser.parseString(Cripto.global().decifrar(envelope, Cripto.CANAL_LOGS)).getAsJsonObject();
                    RegistroErros.cliente(Protocolo.texto(corpo, "tipo", ""), Protocolo.texto(corpo, "computador", null),
                            troca.getRemoteAddress().getAddress().getHostAddress(), Protocolo.texto(corpo, "origem", null),
                            Protocolo.texto(corpo, "mensagem", null));
                    Eventos.registrar("Log de cliente " + Protocolo.texto(corpo, "tipo", "?") + " recebido: "
                            + Protocolo.texto(corpo, "origem", "?"));
                } catch (SecurityException | IllegalArgumentException | IllegalStateException e) {
                    status = 400;
                    RegistroErros.servidor(RegistroErros.COLETOR, null, troca.getRemoteAddress().getAddress().getHostAddress(),
                            "ColetorLogs:atender", e);
                }
            }
            troca.sendResponseHeaders(status, -1);
        } catch (IOException e) {
            RegistroErros.servidor(RegistroErros.COLETOR, null, troca.getRemoteAddress().getAddress().getHostAddress(),
                    "ColetorLogs:atender", e);
        }
    }

    public synchronized boolean ativo() {
        return servidor != null;
    }

    public synchronized void parar() {
        if (servidor != null) {
            servidor.stop(1);
            executor.shutdownNow();
            try {
                executor.awaitTermination(3, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        servidor = null;
    }
}
