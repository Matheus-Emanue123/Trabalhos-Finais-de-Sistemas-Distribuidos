package chat.comum;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.Closeable;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * Recebe os avisos de publicidade enviados por multicast UDP pelo middleware.
 * O datagrama traz um envelope AES-GCM (canal "publicidade") com {"op":"ad","seq",...,"arquivo"}.
 * O cliente apenas recebe o identificador; a imagem é buscada por HTTP no servidor web.
 * Avisos com seq já visto (ex.: A e B anunciando durante a troca) são ignorados.
 */
public final class ReceptorPublicidade implements Closeable {
    private final Configuracao config;
    private final Cripto cripto;
    private final Consumer<JsonObject> aoReceber;
    private volatile MulticastSocket socket;
    private volatile boolean fechado;

    public ReceptorPublicidade(Configuracao config, Cripto cripto, Consumer<JsonObject> aoReceber) {
        this.config = config;
        this.cripto = cripto;
        this.aoReceber = aoReceber;
    }

    public void iniciar() {
        Thread.ofVirtual().name("receptor-publicidade").start(this::executar);
    }

    private static final long JANELA_MS = 120_000;
    /** Avisos já entregues (emissor|seq|arquivo), limitados aos mais recentes. */
    private final java.util.Set<String> vistos = java.util.Collections.newSetFromMap(new java.util.LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, Boolean> maisAntigo) {
            return size() > 256;
        }
    });

    private void executar() {
        String grupo = config.texto("multicast.grupo", "239.255.10.10");
        int porta = config.inteiro("multicast.porta", 6670);
        while (!fechado) {
            try (MulticastSocket ms = new MulticastSocket(porta)) {
                socket = ms;
                ms.setSoTimeout(30000);
                NetworkInterface interfaceRede = interfaceConfigurada(config);
                ms.joinGroup(new InetSocketAddress(InetAddress.getByName(grupo), 0), interfaceRede);
                byte[] buffer = new byte[8192];
                while (!fechado) {
                    DatagramPacket pacote = new DatagramPacket(buffer, buffer.length);
                    try {
                        ms.receive(pacote);
                    } catch (SocketTimeoutException semAviso) {
                        continue;
                    }
                    try {
                        String json = cripto.decifrar(new String(pacote.getData(), 0, pacote.getLength(), StandardCharsets.UTF_8),
                                Cripto.CANAL_PUBLICIDADE);
                        JsonObject aviso = JsonParser.parseString(json).getAsJsonObject();
                        String chave = Protocolo.texto(aviso, "emissor", "?") + "|" + Protocolo.longo(aviso, "seq", -1)
                                + "|" + Protocolo.texto(aviso, "arquivo", "") + "|" + Protocolo.longo(aviso, "emitidoEm", 0);
                        long idade = Math.abs(System.currentTimeMillis() - Protocolo.longo(aviso, "emitidoEm", 0));
                        // Anti-replay: datagramas antigos (gravados e reinjetados) ou repetidos são descartados.
                        // A tolerância cobre diferença de relógio entre hosts (sincronize com NTP).
                        if ("ad".equals(Protocolo.op(aviso)) && idade <= JANELA_MS && vistos.add(chave)) {
                            aviso.addProperty("origemIp", pacote.getAddress().getHostAddress());
                            aoReceber.accept(aviso);
                        }
                    } catch (RuntimeException invalido) {
                        // Datagrama de terceiros ou adulterado: descartado sem derrubar o receptor.
                        System.err.println("Aviso de publicidade descartado: " + invalido.getMessage());
                    }
                }
            } catch (IOException e) {
                if (!fechado) {
                    System.err.println("Receptor multicast indisponível (" + e.getMessage() + "); nova tentativa em 5 s");
                    try {
                        Thread.sleep(5000);
                    } catch (InterruptedException interrompido) {
                        return;
                    }
                }
            }
        }
    }

    /** multicast.interface pode ser o nome (wlp2s0) ou um IP local; vazio = padrão do SO. */
    public static NetworkInterface interfaceConfigurada(Configuracao config) throws IOException {
        String nome = config.texto("multicast.interface", null);
        if (nome == null) {
            return null;
        }
        NetworkInterface porNome = NetworkInterface.getByName(nome);
        if (porNome != null) {
            return porNome;
        }
        NetworkInterface porIp = NetworkInterface.getByInetAddress(InetAddress.getByName(nome));
        if (porIp == null) {
            throw new IOException("Interface multicast não encontrada: " + nome);
        }
        return porIp;
    }

    @Override
    public void close() {
        fechado = true;
        MulticastSocket ms = socket;
        if (ms != null) {
            ms.close();
        }
    }
}
