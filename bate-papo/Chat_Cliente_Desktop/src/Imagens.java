import javax.imageio.ImageIO;
import java.awt.Image;
import java.awt.Toolkit;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Imagens buscadas por HTTP no servidor web central (/figurinhas e /publicidade).
 * Carregamento assíncrono (Virtual Thread) com cache; se o servidor web estiver fora,
 * avatares/figurinhas caem para a cópia embutida no JAR.
 */
public final class Imagens {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private static final Map<String, BufferedImage> CACHE = new ConcurrentHashMap<>();
    private static final Set<String> CARREGANDO = ConcurrentHashMap.newKeySet();
    private static final List<Runnable> OUVINTES = new CopyOnWriteArrayList<>();

    public static final List<String> FIGURINHAS = List.of("coracao", "beijo", "dinheiro", "homem", "menina", "sinal-de-interrogacao");

    private Imagens() {
    }

    public static String urlFigurinha(String arquivo) {
        return Util.webBase() + "/figurinhas/" + arquivo;
    }

    public static String urlPublicidade(String arquivo) {
        return Util.webBase() + "/publicidade/" + arquivo;
    }

    /** Devolve a imagem se já carregada; caso contrário inicia o download e devolve null. */
    public static BufferedImage obter(String arquivo) {
        BufferedImage imagem = CACHE.get(arquivo);
        if (imagem == null && CARREGANDO.add(arquivo)) {
            Thread.ofVirtual().start(() -> carregar(arquivo));
        }
        return imagem;
    }

    public static void aoCarregar(Runnable ouvinte) {
        OUVINTES.add(ouvinte);
    }

    public static void removerOuvinte(Runnable ouvinte) {
        OUVINTES.remove(ouvinte);
    }

    private static void carregar(String arquivo) {
        BufferedImage imagem = null;
        try {
            byte[] bytes = baixar(urlFigurinha(arquivo));
            imagem = ImageIO.read(new java.io.ByteArrayInputStream(bytes));
        } catch (IOException | InterruptedException e) {
            try (InputStream local = Imagens.class.getResourceAsStream("/images/" + arquivo)) {
                if (local != null) {
                    imagem = ImageIO.read(local);
                }
            } catch (IOException ignorado) {
                // Fica sem imagem: o avatar usa iniciais.
            }
        }
        if (imagem != null) {
            CACHE.put(arquivo, imagem);
            OUVINTES.forEach(Runnable::run);
        } else {
            // Permite nova tentativa mais tarde (ex.: GlassFish subiu depois do cliente).
            Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(10000);
                } catch (InterruptedException e) {
                    return;
                }
                CARREGANDO.remove(arquivo);
            });
        }
    }

    public static byte[] baixar(String url) throws IOException, InterruptedException {
        HttpResponse<byte[]> resposta = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        if (resposta.statusCode() != 200) {
            throw new IOException("HTTP " + resposta.statusCode() + " em " + url);
        }
        return resposta.body();
    }

    /**
     * GIF animado: ImageIcon espera o primeiro quadro (MediaTracker) e mantém a animação;
     * o componente que desenha a imagem é o ImageObserver que recebe os próximos quadros.
     */
    public static Image animada(byte[] bytes) {
        return new javax.swing.ImageIcon(Toolkit.getDefaultToolkit().createImage(bytes)).getImage();
    }
}
