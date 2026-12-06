import chat.comum.Cripto;
import chat.comum.Protocolo;
import chat.comum.ReceptorPublicidade;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Publicidade sincronizada por multicast UDP.
 *
 * <p>A cada {@code publicidade.intervalo} segundos o middleware que lidera envia ao
 * grupo multicast (padrão 239.255.10.10:6670) um datagrama cifrado com
 * {"op":"ad","seq":N,"arquivo":"anuncio3.gif",...}. Todos os clientes inscritos no grupo
 * recebem o MESMO aviso ao mesmo tempo e buscam a imagem por HTTP no servidor web.</p>
 *
 * <p>Liderança: o principal sempre anuncia; o reserva só anuncia quando o principal
 * está fora (sem contato pelo link de replicação). O reserva também escuta o grupo
 * para continuar a sequência do principal ao assumir, sem "voltar" ao primeiro anúncio.</p>
 */
public final class Publicidade {
    private static volatile boolean ativa;
    private static volatile boolean encerrado;
    private static volatile long seq;
    private static volatile long ultimoAvisoAlheio;
    private static ReceptorPublicidade receptor;
    private static Thread emissor;

    private Publicidade() {
    }

    static synchronized void iniciar() {
        if (emissor != null) {
            return;
        }
        encerrado = false;
        ativa = Util.config().logico("publicidade.ativa", true);
        receptor = new ReceptorPublicidade(Util.config(), Cripto.global(), Publicidade::avisoRecebido);
        receptor.iniciar();
        emissor = Thread.ofVirtual().name("emissor-publicidade").start(Publicidade::emitir);
        Eventos.registrar("Publicidade: grupo " + grupo() + ":" + porta() + ", intervalo " + intervalo() + " s, "
                + arquivos().size() + " anúncios" + (ativa ? "" : " (desligada)"));
    }

    static synchronized void parar() {
        encerrado = true;
        if (receptor != null) {
            receptor.close();
        }
        if (emissor != null) {
            emissor.interrupt();
        }
        emissor = null;
        receptor = null;
    }

    public static boolean ativa() {
        return ativa;
    }

    public static void ativar(boolean valor) {
        ativa = valor;
        Eventos.registrar("Envio de publicidade " + (valor ? "ATIVADO" : "DESATIVADO"));
    }

    /** Principal lidera; reserva só emite sem contato com o par (failover da publicidade). */
    public static boolean lider() {
        return "principal".equals(Util.papel()) || !Replicacao.parVivo();
    }

    private static void emitir() {
        try (MulticastSocket socket = new MulticastSocket()) {
            socket.setTimeToLive(Util.config().inteiro("multicast.ttl", 4));
            NetworkInterface interfaceRede = ReceptorPublicidade.interfaceConfigurada(Util.config());
            if (interfaceRede != null) {
                socket.setNetworkInterface(interfaceRede);
            }
            InetAddress grupo = InetAddress.getByName(grupo());
            while (!encerrado) {
                try {
                    Thread.sleep(intervalo() * 1000L);
                } catch (InterruptedException e) {
                    return;
                }
                // Outro middleware anunciou há pouco: evita anúncios intercalados.
                boolean alheioRecente = System.currentTimeMillis() - ultimoAvisoAlheio < intervalo() * 1000L - 500;
                if (ativa && lider() && !(alheioRecente && !"principal".equals(Util.papel()))) {
                    anunciar(socket, grupo);
                }
            }
        } catch (IOException e) {
            RegistroErros.servidor(RegistroErros.PUBLICIDADE, null, null, "Publicidade:emitir", e);
            Eventos.registrar("Publicidade parou: " + e.getMessage());
        }
    }

    private static void anunciar(MulticastSocket socket, InetAddress grupo) throws IOException {
        List<String> arquivos = arquivos();
        if (arquivos.isEmpty()) {
            return;
        }
        long proximo = seq + 1;
        String arquivo = arquivos.get((int) ((proximo - 1) % arquivos.size()));
        JsonObject aviso = Protocolo.pacote("ad");
        aviso.addProperty("seq", proximo);
        aviso.addProperty("arquivo", arquivo);
        aviso.addProperty("titulo", tituloDe(arquivo));
        aviso.addProperty("url", Util.config().texto("publicidade.base", "http://127.0.0.1:8080/publicidade/") + arquivo);
        aviso.addProperty("emissor", Util.nome());
        aviso.addProperty("intervalo", intervalo());
        aviso.addProperty("emitidoEm", System.currentTimeMillis());
        byte[] dados = Cripto.global().cifrar(aviso.toString(), Cripto.CANAL_PUBLICIDADE).getBytes(StandardCharsets.UTF_8);
        socket.send(new DatagramPacket(dados, dados.length, grupo, porta()));
        seq = proximo;
        Central.publicidade(aviso);
        Eventos.registrar("Multicast publicidade #" + proximo + ": " + arquivo);
    }

    /** Força o próximo anúncio agora (comando "anuncio" no console). */
    static void anunciarAgora() {
        try (MulticastSocket socket = new MulticastSocket()) {
            socket.setTimeToLive(Util.config().inteiro("multicast.ttl", 4));
            NetworkInterface interfaceRede = ReceptorPublicidade.interfaceConfigurada(Util.config());
            if (interfaceRede != null) {
                socket.setNetworkInterface(interfaceRede);
            }
            anunciar(socket, InetAddress.getByName(grupo()));
        } catch (IOException e) {
            RegistroErros.servidor(RegistroErros.PUBLICIDADE, null, null, "Publicidade:anunciarAgora", e);
        }
    }

    private static void avisoRecebido(JsonObject aviso) {
        if (Util.nome().equals(Protocolo.texto(aviso, "emissor", ""))) {
            return;
        }
        long recebido = Protocolo.longo(aviso, "seq", 0);
        if (recebido > seq) {
            seq = recebido;
        }
        ultimoAvisoAlheio = System.currentTimeMillis();
        Central.publicidade(aviso);
    }

    private static String tituloDe(String arquivo) {
        return Util.config().texto("publicidade.titulo." + arquivo.replaceAll("\\..*$", ""), "Publicidade");
    }

    /**
     * Anúncios da rodada: se {@code publicidade.pasta} aponta para a pasta publicada no servidor
     * web (mesmo host ou pasta compartilhada), lê os arquivos dela a cada ciclo — basta copiar um
     * GIF novo para ele entrar no rodízio. Senão, usa a lista fixa {@code publicidade.arquivos}.
     */
    static List<String> arquivos() {
        String pasta = Util.config().texto("publicidade.pasta", null);
        if (pasta != null) {
            java.io.File[] encontrados = new java.io.File(pasta).listFiles((dir, nome) ->
                    nome.matches("[A-Za-z0-9_.-]+\\.(gif|png|jpe?g|webp)"));
            if (encontrados != null && encontrados.length > 0) {
                return java.util.Arrays.stream(encontrados).map(java.io.File::getName).sorted().toList();
            }
        }
        return Util.config().lista("publicidade.arquivos", "anuncio1.gif,anuncio2.gif,anuncio3.gif,anuncio4.gif,anuncio5.gif");
    }

    static int intervalo() {
        return Math.max(2, Util.config().inteiro("publicidade.intervalo", 10));
    }

    static String grupo() {
        return Util.config().texto("multicast.grupo", "239.255.10.10");
    }

    static int porta() {
        return Util.config().inteiro("multicast.porta", 6670);
    }

    static long seq() {
        return seq;
    }
}
