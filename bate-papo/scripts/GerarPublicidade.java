import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * Gera os GIFs animados de publicidade (marcas fictícias) usados na demonstração.
 * Uso: java scripts/GerarPublicidade.java Publicidade
 * Os arquivos ficam numa pasta publicada pelo servidor web em /publicidade/.
 */
public class GerarPublicidade {
    private static final int LARGURA = 600;
    private static final int ALTURA = 200;
    private static final int QUADROS = 16;

    record Anuncio(String arquivo, String marca, String slogan, String selo, Color c1, Color c2) { }

    public static void main(String[] args) throws Exception {
        File pasta = new File(args.length > 0 ? args[0] : "Publicidade");
        pasta.mkdirs();
        Anuncio[] anuncios = {
                new Anuncio("anuncio1.gif", "Café Multicast", "Um grão, todos os hosts recebem.", "☕ 2 por 1", new Color(0x6F4E37), new Color(0xC08552)),
                new Anuncio("anuncio2.gif", "Pizzaria Failover", "Caiu o forno A? O forno B assume!", "🍕 -30%", new Color(0xC0392B), new Color(0xF39C12)),
                new Anuncio("anuncio3.gif", "Academia Réplica", "Treine em dobro: banco A + banco B.", "💪 1º mês grátis", new Color(0x1E8449), new Color(0x58D68D)),
                new Anuncio("anuncio4.gif", "Livraria GCM", "Histórias autenticadas, sem spoiler.", "📚 Frete 0", new Color(0x1F3A93), new Color(0x5DADE2)),
                new Anuncio("anuncio5.gif", "UFCI Cloud", "Hospede seu middleware em 1 clique.", "☁ Teste já", new Color(0x6C3483), new Color(0xE8DAEF)),
        };
        for (Anuncio a : anuncios) {
            gerar(a, new File(pasta, a.arquivo()));
            System.out.println("Gerado " + a.arquivo());
        }
    }

    private static void gerar(Anuncio a, File destino) throws Exception {
        ImageWriter escritor = ImageIO.getImageWritersBySuffix("gif").next();
        try (ImageOutputStream saida = ImageIO.createImageOutputStream(destino)) {
            escritor.setOutput(saida);
            escritor.prepareWriteSequence(null);
            for (int q = 0; q < QUADROS; q++) {
                BufferedImage quadro = desenhar(a, q);
                ImageWriteParam parametros = escritor.getDefaultWriteParam();
                IIOMetadata meta = escritor.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(quadro), parametros);
                configurar(meta, q == 0);
                escritor.writeToSequence(new IIOImage(quadro, null, meta), parametros);
            }
            escritor.endWriteSequence();
        } finally {
            escritor.dispose();
        }
    }

    private static BufferedImage desenhar(Anuncio a, int q) {
        BufferedImage img = new BufferedImage(LARGURA, ALTURA, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setPaint(new GradientPaint(0, 0, a.c1(), LARGURA, ALTURA, a.c2()));
        g.fillRect(0, 0, LARGURA, ALTURA);
        // Círculos decorativos que "pulsam".
        double fase = 2 * Math.PI * q / QUADROS;
        g.setColor(new Color(255, 255, 255, 40));
        int r = (int) (140 + 20 * Math.sin(fase));
        g.fillOval(LARGURA - r - 20, -r / 3, r, r);
        g.fillOval(-r / 2, ALTURA - r / 2, r, r);
        // Brilho que atravessa o banner.
        int x = (int) ((LARGURA + 200) * q / (double) QUADROS) - 100;
        g.setPaint(new GradientPaint(x - 60, 0, new Color(255, 255, 255, 0), x, 0, new Color(255, 255, 255, 70), true));
        g.fillRect(x - 60, 0, 120, ALTURA);

        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 46));
        g.drawString(a.marca(), 32, 82);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 24));
        g.drawString(a.slogan(), 34, 124);

        // Selo com leve "pulo".
        int dy = (int) (4 * Math.sin(fase * 2));
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 22));
        int largura = g.getFontMetrics().stringWidth(a.selo()) + 32;
        RoundRectangle2D selo = new RoundRectangle2D.Double(34, 140 + dy, largura, 40, 40, 40);
        g.setColor(new Color(255, 255, 255, 230));
        g.fill(selo);
        g.setColor(a.c1().darker());
        g.drawString(a.selo(), 50, 168 + dy);
        g.setStroke(new BasicStroke(3));
        g.setColor(new Color(255, 255, 255, 90));
        g.drawRoundRect(4, 4, LARGURA - 9, ALTURA - 9, 24, 24);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        g.setColor(new Color(255, 255, 255, 170));
        g.drawString("Publicidade fictícia · Sistemas Distribuídos 2026", LARGURA - 330, ALTURA - 16);
        g.dispose();
        return img;
    }

    /** Atraso de 120 ms por quadro e laço infinito (extensão NETSCAPE2.0). */
    private static void configurar(IIOMetadata meta, boolean primeiro) throws Exception {
        String formato = meta.getNativeMetadataFormatName();
        IIOMetadataNode raiz = (IIOMetadataNode) meta.getAsTree(formato);
        IIOMetadataNode controle = filho(raiz, "GraphicControlExtension");
        controle.setAttribute("disposalMethod", "none");
        controle.setAttribute("userInputFlag", "FALSE");
        controle.setAttribute("transparentColorFlag", "FALSE");
        controle.setAttribute("delayTime", "12");
        controle.setAttribute("transparentColorIndex", "0");
        if (primeiro) {
            IIOMetadataNode extensoes = filho(raiz, "ApplicationExtensions");
            IIOMetadataNode app = new IIOMetadataNode("ApplicationExtension");
            app.setAttribute("applicationID", "NETSCAPE");
            app.setAttribute("authenticationCode", "2.0");
            app.setUserObject(new byte[]{1, 0, 0});
            extensoes.appendChild(app);
        }
        meta.setFromTree(formato, raiz);
    }

    private static IIOMetadataNode filho(IIOMetadataNode raiz, String nome) {
        for (int i = 0; i < raiz.getLength(); i++) {
            if (raiz.item(i).getNodeName().equalsIgnoreCase(nome)) {
                return (IIOMetadataNode) raiz.item(i);
            }
        }
        IIOMetadataNode novo = new IIOMetadataNode(nome);
        raiz.appendChild(novo);
        return novo;
    }
}
