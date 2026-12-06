import chat.comum.Protocolo;
import com.google.gson.JsonObject;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Image;

/**
 * Espaço de publicidade do cliente desktop. Recebe o aviso do multicast, baixa o GIF por
 * HTTP no servidor web e o desenha; como o componente é o ImageObserver, o GIF anima.
 */
public final class PainelPublicidade extends JComponent {
    private volatile Image imagem;
    private volatile String legenda = "Aguardando anúncio por multicast…";
    private volatile String atual = "";

    public PainelPublicidade() {
        setPreferredSize(new Dimension(320, 138));
        setToolTipText("Publicidade sincronizada por multicast UDP");
    }

    public void mostrar(JsonObject aviso) {
        long seq = Protocolo.longo(aviso, "seq", 0);
        String arquivo = Protocolo.texto(aviso, "arquivo", null);
        if (arquivo == null || !arquivo.matches("[A-Za-z0-9_.-]+") || (seq + "|" + Protocolo.longo(aviso, "emitidoEm", 0)).equals(atual)) {
            return;
        }
        atual = seq + "|" + Protocolo.longo(aviso, "emitidoEm", 0);
        String emissor = Protocolo.texto(aviso, "emissor", "?");
        Thread.ofVirtual().start(() -> {
            try {
                byte[] bytes = Imagens.baixar(Imagens.urlPublicidade(arquivo));
                Image nova = Imagens.animada(bytes);
                SwingUtilities.invokeLater(() -> {
                    imagem = nova;
                    legenda = "Patrocinado · #" + seq + " · multicast do middleware " + emissor;
                    repaint();
                });
            } catch (Exception e) {
                legenda = "Anúncio #" + seq + " (" + arquivo + "): servidor web indisponível";
                repaint();
            }
        });
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        Tema.suavizar(g2);
        g2.setColor(Tema.CINZA_PAINEL);
        g2.fillRect(0, 0, getWidth(), getHeight());
        g2.setColor(Tema.DIVISOR);
        g2.drawLine(0, 0, getWidth(), 0);
        g2.setFont(Tema.fonte(Font.PLAIN, 11));
        g2.setColor(Tema.SECUNDARIO);
        g2.drawString(legenda, 12, 17);
        int largura = getWidth() - 24;
        int altura = Math.min(getHeight() - 30, largura / 3);
        if (imagem != null) {
            java.awt.Shape clip = g2.getClip();
            g2.clip(new java.awt.geom.RoundRectangle2D.Double(12, 24, largura, altura, 14, 14));
            g2.drawImage(imagem, 12, 24, largura, altura, this);
            g2.setClip(clip);
        } else {
            g2.setColor(new Color(0xE2E6E9));
            g2.fillRoundRect(12, 24, largura, altura, 14, 14);
        }
        g2.dispose();
    }
}
