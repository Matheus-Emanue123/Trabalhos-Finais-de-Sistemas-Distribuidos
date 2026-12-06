import chat.comum.MensagemChat;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JViewport;
import javax.swing.Scrollable;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.LayoutManager;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Área de mensagens no estilo dos mensageiros: fundo bege, balões verdes (enviadas) à
 * direita e brancos (recebidas) à esquerda, separadores de data e avisos do sistema.
 * Cada linha calcula a própria altura para a largura atual (quebra de linha correta).
 */
public final class PainelMensagens extends JPanel implements Scrollable {
    /** Estados de entrega das minhas mensagens (regra do WhatsApp). */
    public enum Estado {
        PENDENTE, ENVIADA, ENTREGUE, LIDA, ERRO;

        /** "enviada" | "entregue" | "lida" do protocolo; null se desconhecido. */
        public static Estado doProtocolo(String estado) {
            if (estado == null) {
                return null;
            }
            return switch (estado) {
                case chat.comum.MensagemChat.ENVIADA -> ENVIADA;
                case chat.comum.MensagemChat.ENTREGUE -> ENTREGUE;
                case chat.comum.MensagemChat.LIDA -> LIDA;
                default -> null;
            };
        }

        /** Entrega confirmada (ENVIADA, ENTREGUE, LIDA): só avança, nunca regride. */
        public boolean confirmado() {
            return this == ENVIADA || this == ENTREGUE || this == LIDA;
        }
    }

    /** Linha da lista (balão, data ou aviso): sabe a altura para uma largura. */
    interface Linha {
        int altura(int largura);
    }

    private final Map<String, Balao> baloes = new HashMap<>();
    private volatile String eu;
    private Consumer<MensagemChat> aoClicarErro = m -> { };

    /** O middleware pode devolver a grafia canônica do nick no welcome ("ana" → "Ana"). */
    public void definirEu(String nick) {
        this.eu = nick;
    }

    public PainelMensagens(String eu) {
        this.eu = eu;
        setLayout(new Empilhamento());
        setBackground(Tema.FUNDO_CHAT);
    }

    public void aoClicarErro(Consumer<MensagemChat> acao) {
        this.aoClicarErro = acao;
    }

    public void limpar() {
        removeAll();
        baloes.clear();
    }

    public void adicionarData(String rotulo) {
        add(new Chip(rotulo, Tema.CHIP_DATA, Tema.SECUNDARIO));
    }

    public void adicionarAviso(String texto) {
        add(new Chip(texto, Tema.AMARELO_AVISO, new Color(0x54656F)));
    }

    /** @param continuacao true quando o remetente anterior é o mesmo (sem "rabinho" e menos espaço) */
    public void adicionar(MensagemChat m, Estado estado, boolean grupo, boolean continuacao, Color corNome) {
        Balao b = new Balao(m, m.de.equals(eu), grupo && !m.de.equals(eu) && !continuacao, !continuacao, corNome);
        b.estado = estado;
        baloes.put(m.id, b);
        add(b);
    }

    public void atualizarEstado(String id, Estado estado) {
        Balao b = baloes.get(id);
        if (b != null) {
            b.estado = estado;
            b.repaint();
        }
    }

    /** true se o último item é um aviso/data: o próximo balão mostra autor e "rabinho". */
    public boolean terminaEmChip() {
        int n = getComponentCount();
        return n > 0 && getComponent(n - 1) instanceof Chip;
    }

    public boolean contem(String id) {
        return baloes.containsKey(id);
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        // Textura discreta de fundo (pontos), como o papel de parede padrão dos mensageiros.
        g.setColor(new Color(0, 0, 0, 10));
        for (int y = 12; y < getHeight(); y += 28) {
            for (int x = (y / 28 % 2) * 14 + 8; x < getWidth(); x += 28) {
                g.fillOval(x, y, 3, 3);
            }
        }
    }

    // ------------------------------------------------------------- Scrollable

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return getPreferredSize();
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle r, int orientacao, int direcao) {
        return 24;
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle r, int orientacao, int direcao) {
        return r.height - 40;
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return true;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        return getParent() instanceof JViewport v && v.getHeight() > getPreferredSize().height;
    }

    /** Empilha as linhas verticalmente, cada uma com a altura calculada para a largura do painel. */
    private static final class Empilhamento implements LayoutManager {
        private static final int MARGEM = 10;

        @Override
        public void addLayoutComponent(String nome, Component c) {
        }

        @Override
        public void removeLayoutComponent(Component c) {
        }

        private static int largura(Container pai) {
            Container vp = pai.getParent();
            return vp instanceof JViewport ? vp.getWidth() : Math.max(pai.getWidth(), 400);
        }

        @Override
        public Dimension preferredLayoutSize(Container pai) {
            int w = largura(pai);
            int h = MARGEM;
            for (Component c : pai.getComponents()) {
                h += ((Linha) c).altura(w);
            }
            return new Dimension(w, h + MARGEM);
        }

        @Override
        public Dimension minimumLayoutSize(Container pai) {
            return new Dimension(200, 100);
        }

        @Override
        public void layoutContainer(Container pai) {
            int w = pai.getWidth();
            int y = MARGEM;
            for (Component c : pai.getComponents()) {
                int h = ((Linha) c).altura(w);
                c.setBounds(0, y, w, h);
                if (c instanceof Balao b) {
                    b.posicionar(w);
                }
                y += h;
            }
        }
    }

    // ------------------------------------------------------------- chip (data/aviso)

    private static final class Chip extends JComponent implements Linha {
        private final String texto;
        private final Color fundo;
        private final Color cor;

        Chip(String texto, Color fundo, Color cor) {
            this.texto = texto;
            this.fundo = fundo;
            this.cor = cor;
            setFont(Tema.fonte(Font.PLAIN, 12.5f));
        }

        @Override
        public int altura(int largura) {
            return 40;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Tema.suavizar(g2);
            g2.setFont(getFont());
            FontMetrics fm = g2.getFontMetrics();
            String t = texto;
            while (fm.stringWidth(t) > getWidth() - 80 && t.length() > 4) {
                t = t.substring(0, t.length() - 2);
            }
            if (!t.equals(texto)) {
                t += "…";
            }
            int w = fm.stringWidth(t) + 24;
            int x = (getWidth() - w) / 2;
            g2.setColor(new Color(0, 0, 0, 18));
            g2.fillRoundRect(x, 9, w, 26, 10, 10);
            g2.setColor(fundo);
            g2.fillRoundRect(x, 8, w, 26, 10, 10);
            g2.setColor(cor);
            g2.drawString(t, x + 12, 8 + (26 - fm.getHeight()) / 2 + fm.getAscent());
            g2.dispose();
        }
    }

    // ------------------------------------------------------------- balão

    private final class Balao extends JComponent implements Linha {
        private static final int PAD_X = 9;
        private static final int PAD_Y = 6;
        private static final int RODAPE = 16;
        private static final int NOME = 19;
        private static final int FIGURINHA = 128;
        private static final int MARGEM_LATERAL = 56;

        private final MensagemChat m;
        private final boolean minha;
        private final boolean mostrarNome;
        private final boolean rabinho;
        private final Color corNome;
        private final JTextArea texto;
        private final boolean soFigurinha;
        private Estado estado = Estado.ENVIADA;
        private Rectangle balao = new Rectangle();

        Balao(MensagemChat m, boolean minha, boolean mostrarNome, boolean rabinho, Color corNome) {
            this.m = m;
            this.minha = minha;
            this.mostrarNome = mostrarNome;
            this.rabinho = rabinho;
            this.corNome = corNome;
            this.soFigurinha = (m.texto == null || m.texto.isBlank()) && m.figurinha != null;
            setLayout(null);
            String conteudo = m.texto == null ? "" : m.texto;
            Font fonte = Tema.fonte(Font.PLAIN, 14.5f);
            Color corTexto = Tema.TEXTO;
            if ("grita".equals(m.estilo)) {
                conteudo = "📢 " + conteudo.toUpperCase();
                fonte = Tema.fonte(Font.BOLD, 18);
            } else if ("xinga".equals(m.estilo)) {
                conteudo = "🤬 " + conteudo.toUpperCase() + "!!!!!";
                fonte = Tema.fonte(Font.BOLD, 20);
                corTexto = new Color(0xC62828);
            }
            texto = new JTextArea(conteudo);
            texto.setFont(fonte);
            texto.setForeground(corTexto);
            texto.setLineWrap(true);
            texto.setWrapStyleWord(true);
            texto.setEditable(false);
            texto.setOpaque(false);
            texto.setBorder(null);
            texto.setSelectionColor(new Color(0xB3D7FF));
            if (!conteudo.isEmpty()) {
                add(texto);
            }
            setToolTipText(dica());
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (estado == Estado.ERRO) {
                        aoClicarErro.accept(m);
                    }
                }
            });
        }

        private String dica() {
            String origem = switch (m.cliente == null ? "" : m.cliente) {
                case "web" -> "cliente Web";
                case "python" -> "cliente Python";
                default -> "cliente Desktop";
            };
            return "<html>Enviada pelo " + origem + (m.servidor != null ? " · recebida pelo middleware " + m.servidor : "")
                    + "<br><small>id " + m.id + "</small></html>";
        }

        private int larguraMaxima(int largura) {
            return Math.max(160, (int) ((largura - 2 * MARGEM_LATERAL) * 0.78));
        }

        /** Calcula o retângulo do balão e posiciona o texto para a largura do painel. */
        private Dimension medir(int largura) {
            int max = larguraMaxima(largura) - 2 * PAD_X;
            FontMetrics fm = texto.getFontMetrics(texto.getFont());
            int natural = 0;
            for (String linha : texto.getText().split("\n", -1)) {
                natural = Math.max(natural, fm.stringWidth(linha) + 4);
            }
            int larguraTexto = texto.getText().isEmpty() ? 0 : Math.min(natural, max);
            int alturaTexto = 0;
            if (larguraTexto > 0) {
                texto.setSize(larguraTexto, Short.MAX_VALUE);
                alturaTexto = texto.getPreferredSize().height;
            }
            FontMetrics fmNome = getFontMetrics(Tema.fonte(Font.BOLD, 13));
            int larguraNome = mostrarNome ? fmNome.stringWidth(m.de) + 4 : 0;
            int larguraRodape = getFontMetrics(Tema.fonte(Font.PLAIN, 11)).stringWidth(rodape()) + (minha ? 26 : 6);
            int conteudo = Math.max(Math.max(larguraTexto, larguraNome), larguraRodape);
            int altura = PAD_Y + (mostrarNome ? NOME : 0) + alturaTexto + RODAPE + PAD_Y;
            if (m.figurinha != null) {
                conteudo = Math.max(conteudo, FIGURINHA);
                altura += FIGURINHA + (alturaTexto > 0 ? 4 : 0);
            }
            return new Dimension(conteudo + 2 * PAD_X, altura);
        }

        void posicionar(int largura) {
            Dimension d = medir(largura);
            int x = minha ? largura - MARGEM_LATERAL / 2 - d.width - 8 : MARGEM_LATERAL / 2 + 8;
            balao = new Rectangle(x, rabinho ? 6 : 1, d.width, d.height);
            int y = balao.y + PAD_Y + (mostrarNome ? NOME : 0) + (m.figurinha != null ? FIGURINHA + 4 : 0);
            texto.setBounds(balao.x + PAD_X, y, texto.getWidth(), texto.getHeight() == Short.MAX_VALUE
                    ? texto.getPreferredSize().height : texto.getPreferredSize().height);
        }

        @Override
        public int altura(int largura) {
            return medir(largura).height + (rabinho ? 8 : 3);
        }

        private String rodape() {
            String origem = switch (m.cliente == null ? "" : m.cliente) {
                case "web" -> "web · ";
                case "python" -> "python · ";
                default -> "desktop · ";
            };
            long quando = m.criadoEm > 0 ? m.criadoEm : m.enviadoEm;
            return (minha ? "" : origem) + Tema.hora(quando);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Tema.suavizar(g2);
            Rectangle r = balao;
            Color fundo = minha ? Tema.BALAO_MEU : Tema.BALAO_OUTRO;
            if (!soFigurinha) {
                g2.setColor(new Color(0, 0, 0, 22));
                g2.fillRoundRect(r.x, r.y + 1, r.width, r.height, 16, 16);
                g2.setColor(fundo);
                g2.fillRoundRect(r.x, r.y, r.width, r.height, 16, 16);
                if (rabinho) {
                    Path2D cauda = new Path2D.Double();
                    if (minha) {
                        cauda.moveTo(r.x + r.width - 10, r.y);
                        cauda.lineTo(r.x + r.width + 8, r.y);
                        cauda.lineTo(r.x + r.width, r.y + 12);
                    } else {
                        cauda.moveTo(r.x + 10, r.y);
                        cauda.lineTo(r.x - 8, r.y);
                        cauda.lineTo(r.x, r.y + 12);
                    }
                    cauda.closePath();
                    g2.fill(cauda);
                }
            }
            int y = r.y + PAD_Y;
            if (mostrarNome) {
                g2.setFont(Tema.fonte(Font.BOLD, 13));
                g2.setColor(corNome);
                g2.drawString(m.de, r.x + PAD_X, y + 14);
                y += NOME;
            }
            if (m.figurinha != null) {
                BufferedImage img = Imagens.obter(m.figurinha + ".png");
                if (img != null) {
                    double escala = Math.min((double) FIGURINHA / img.getWidth(), (double) FIGURINHA / img.getHeight());
                    int w = (int) (img.getWidth() * escala);
                    int h = (int) (img.getHeight() * escala);
                    int x = minha ? r.x + r.width - PAD_X - w : r.x + PAD_X;
                    g2.drawImage(img, x, y + (FIGURINHA - h) / 2, w, h, null);
                } else {
                    g2.setColor(new Color(0, 0, 0, 20));
                    g2.fillRoundRect(r.x + PAD_X, y, FIGURINHA, FIGURINHA, 12, 12);
                }
            }
            // Rodapé: hora (+ origem) e, nas minhas, o estado de entrega.
            g2.setFont(Tema.fonte(Font.PLAIN, 11));
            String rod = rodape();
            FontMetrics fm = g2.getFontMetrics();
            int baseRodape = r.y + r.height - PAD_Y - 2;
            int xFim = r.x + r.width - PAD_X - (minha ? 20 : 0);
            if (soFigurinha) {
                g2.setColor(new Color(0, 0, 0, 90));
                g2.fillRoundRect(xFim - fm.stringWidth(rod) - 6, baseRodape - 12, fm.stringWidth(rod) + (minha ? 32 : 12), 16, 8, 8);
                g2.setColor(Color.WHITE);
            } else {
                g2.setColor(Tema.SECUNDARIO);
            }
            g2.drawString(rod, xFim - fm.stringWidth(rod), baseRodape);
            if (minha) {
                desenharEstado(g2, xFim + 4, baseRodape - 9);
            }
            g2.dispose();
        }

        /**
         * Relógio = aguardando o servidor; ✓ = enviada (gravada no servidor); ✓✓ cinza = entregue ao
         * aparelho do destinatário; ✓✓ azul = lida (na sala geral: por todos os membros); ! = falhou.
         */
        private void desenharEstado(Graphics2D g, int x, int y) {
            g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            switch (estado) {
                case PENDENTE -> {
                    g.setColor(Tema.SECUNDARIO);
                    g.drawOval(x + 2, y, 10, 10);
                    g.drawLine(x + 7, y + 2, x + 7, y + 5);
                    g.drawLine(x + 7, y + 5, x + 9, y + 7);
                }
                case ENVIADA -> {
                    g.setColor(Tema.SECUNDARIO);
                    check(g, x + 2, y);
                }
                case ENTREGUE, LIDA -> {
                    g.setColor(estado == Estado.LIDA ? Tema.AZUL_LIDO : Tema.SECUNDARIO);
                    check(g, x, y);
                    check(g, x + 5, y);
                }
                case ERRO -> {
                    g.setColor(Tema.VERMELHO);
                    g.fillOval(x + 1, y - 1, 13, 13);
                    g.setColor(Color.WHITE);
                    g.setFont(Tema.fonte(Font.BOLD, 10));
                    g.drawString("!", x + 6, y + 9);
                }
            }
        }

        private void check(Graphics2D g, int x, int y) {
            g.drawLine(x, y + 5, x + 3, y + 8);
            g.drawLine(x + 3, y + 8, x + 10, y + 1);
        }

        @Override
        public String getToolTipText(MouseEvent e) {
            String estadoTexto = switch (estado) {
                case PENDENTE -> "Aguardando confirmação do middleware";
                case ENVIADA -> "Enviada (gravada no middleware " + (m.servidor == null ? "" : m.servidor) + ")";
                case ENTREGUE -> m.paraSalaGeral() ? "Entregue a todos os participantes" : "Entregue";
                case LIDA -> m.paraSalaGeral() ? "Lida por todos os participantes" : "Lida";
                case ERRO -> "Não gravada — clique para reenviar";
            };
            return minha ? "<html>" + estadoTexto + "<br>" + dica().substring(6) : dica();
        }
    }
}
