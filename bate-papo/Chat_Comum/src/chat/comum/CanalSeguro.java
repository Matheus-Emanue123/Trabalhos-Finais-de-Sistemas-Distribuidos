package chat.comum;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Enquadramento sobre TCP: [4 bytes big-endian com o tamanho][envelope AES-GCM em UTF-8].
 * O TCP é um fluxo de bytes; o prefixo de tamanho delimita cada pacote JSON sem
 * depender de quebras de linha. Escritas são sincronizadas: várias threads podem
 * enviar pelo mesmo socket sem intercalar bytes de pacotes diferentes.
 *
 * <p><b>Anti-replay.</b> Ao abrir, os dois lados trocam nonces aleatórios de 128 bits
 * (servidor primeiro, depois cliente). Todo quadro seguinte é autenticado (AAD do GCM) com
 * {@code canal|nonceServidor.nonceCliente|sentido|contador}: um quadro gravado de outra
 * conexão (nonces diferentes), refletido de volta (sentido trocado), repetido, descartado
 * ou reordenado (contador fora de sequência) falha na verificação da tag.</p>
 */
public final class CanalSeguro implements Closeable {
    public static final int TAMANHO_MAXIMO = 4 * 1024 * 1024;

    private final Socket socket;
    private final DataInputStream entrada;
    private final DataOutputStream saida;
    private static final SecureRandom ALEATORIO = new SecureRandom();
    private static final int TAMANHO_NONCE = 16;

    private final Cripto cripto;
    private final String prefixoEnvio;
    private final String prefixoRecebimento;
    private long contadorEnvio;
    private long contadorRecebimento;

    /**
     * Abre o canal e faz o handshake de nonces (bloqueia até concluir; use timeout no socket).
     * @param servidor true no lado que aceitou a conexão (middleware), false no lado que conectou.
     */
    public CanalSeguro(Socket socket, Cripto cripto, String canal, boolean servidor) throws IOException {
        this.socket = socket;
        this.cripto = cripto;
        socket.setTcpNoDelay(true);
        this.entrada = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        this.saida = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        String nonceServidor;
        String nonceCliente;
        if (servidor) {
            nonceServidor = novoNonce();
            escrever(cripto.cifrar(nonce(nonceServidor), canal + "|hs1"));
            nonceCliente = lerNonce(cripto.decifrar(ler(), canal + "|hs2|" + nonceServidor));
        } else {
            nonceServidor = lerNonce(cripto.decifrar(ler(), canal + "|hs1"));
            nonceCliente = novoNonce();
            escrever(cripto.cifrar(nonce(nonceCliente), canal + "|hs2|" + nonceServidor));
        }
        String sessao = canal + "|" + nonceServidor + "." + nonceCliente + "|";
        this.prefixoEnvio = sessao + (servidor ? "s>c|" : "c>s|");
        this.prefixoRecebimento = sessao + (servidor ? "c>s|" : "s>c|");
    }

    private static String novoNonce() {
        byte[] bytes = new byte[TAMANHO_NONCE];
        ALEATORIO.nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static String nonce(String valor) {
        JsonObject o = new JsonObject();
        o.addProperty("op", "nonce");
        o.addProperty("nonce", valor);
        return o.toString();
    }

    private static String lerNonce(String json) {
        try {
            String valor = JsonParser.parseString(json).getAsJsonObject().get("nonce").getAsString();
            if (Base64.getDecoder().decode(valor).length != TAMANHO_NONCE) {
                throw new SecurityException("Nonce de tamanho inválido");
            }
            return valor;
        } catch (RuntimeException e) {
            throw e instanceof SecurityException se ? se : new SecurityException("Handshake inválido", e);
        }
    }

    public Socket socket() {
        return socket;
    }

    /** Serializa → cifra → enquadra → envia. */
    public void enviar(JsonObject pacote) throws IOException {
        synchronized (saida) {
            // Cifrar dentro do bloqueio: a ordem dos contadores é a ordem no fio.
            escrever(cripto.cifrar(pacote.toString(), prefixoEnvio + contadorEnvio++));
        }
    }

    private void escrever(String envelope) throws IOException {
        byte[] bytes = envelope.getBytes(StandardCharsets.UTF_8);
        synchronized (saida) {
            saida.writeInt(bytes.length);
            saida.write(bytes);
            saida.flush();
        }
    }

    /** Lê o quadro → decifra/autentica → desserializa. Bloqueia até chegar um pacote. */
    public JsonObject receber() throws IOException {
        String envelope = ler();
        synchronized (entrada) {
            return JsonParser.parseString(cripto.decifrar(envelope, prefixoRecebimento + contadorRecebimento++)).getAsJsonObject();
        }
    }

    private String ler() throws IOException {
        int tamanho;
        try {
            tamanho = entrada.readInt();
        } catch (EOFException e) {
            throw new EOFException("Conexão encerrada pelo outro lado");
        }
        if (tamanho <= 0 || tamanho > TAMANHO_MAXIMO) {
            throw new IOException("Quadro com tamanho inválido: " + tamanho);
        }
        byte[] bytes = new byte[tamanho];
        entrada.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    public String remoto() {
        return socket.getInetAddress() == null ? "?" : socket.getInetAddress().getHostAddress() + ":" + socket.getPort();
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException ignorado) {
            // Fechamento idempotente.
        }
    }
}
