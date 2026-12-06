package chat.comum;

import com.google.gson.JsonObject;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

/**
 * Envia exceções capturadas ao coletor de logs do middleware (HTTP POST /errors),
 * com o corpo protegido pelo mesmo envelope AES-GCM (canal "logs").
 * Tenta o coletor do principal e depois o do reserva. Falhas vão só ao stderr.
 */
public final class TelemetriaErros {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    private TelemetriaErros() {
    }

    public static void erro(String tipoCliente, String computador, String origem, Throwable erro) {
        Thread.ofVirtual().start(() -> enviarAgora(tipoCliente, computador, origem, String.valueOf(erro)));
    }

    public static boolean enviarAgora(String tipoCliente, String computador, String origem, String mensagem) {
        JsonObject corpo = Protocolo.pacote("error-report");
        corpo.addProperty("tipo", tipoCliente);
        corpo.addProperty("computador", computador == null ? hostLocal() : computador);
        corpo.addProperty("origem", origem);
        corpo.addProperty("mensagem", mensagem);
        String envelope = Cripto.global().cifrar(corpo.toString(), Cripto.CANAL_LOGS);
        List<String> coletores = Configuracao.global().lista("logs.enderecos", "127.0.0.1:6664,127.0.0.1:7664");
        for (String coletor : coletores) {
            try {
                HttpResponse<Void> resposta = HTTP.send(HttpRequest.newBuilder(URI.create("http://" + coletor + "/errors"))
                                .timeout(Duration.ofSeconds(3)).header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString(envelope)).build(),
                        HttpResponse.BodyHandlers.discarding());
                if (resposta.statusCode() / 100 == 2) {
                    return true;
                }
            } catch (Exception falha) {
                System.err.println("Coletor " + coletor + " indisponível: " + falha.getMessage());
            }
        }
        System.err.println("Erro não registrado remotamente: " + origem + " | " + mensagem);
        return false;
    }

    private static String hostLocal() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "desconhecido";
        }
    }
}
