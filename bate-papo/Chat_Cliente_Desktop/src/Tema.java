import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JTextField;
import javax.swing.border.AbstractBorder;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Paleta, fontes e utilitários de desenho no estilo dos mensageiros populares. */
public final class Tema {
    public static final Color VERDE_ESCURO = new Color(0x008069);
    public static final Color VERDE = new Color(0x00A884);
    public static final Color CINZA_PAINEL = new Color(0xF0F2F5);
    public static final Color BRANCO = Color.WHITE;
    public static final Color FUNDO_CHAT = new Color(0xEFEAE2);
    public static final Color BALAO_MEU = new Color(0xD9FDD3);
    public static final Color BALAO_OUTRO = Color.WHITE;
    public static final Color TEXTO = new Color(0x111B21);
    public static final Color SECUNDARIO = new Color(0x667781);
    public static final Color DIVISOR = new Color(0xE9EDEF);
    public static final Color SELECAO = new Color(0xF0F2F5);
    public static final Color HOVER = new Color(0xF5F6F6);
    public static final Color AZUL_LIDO = new Color(0x53BDEB);
    public static final Color VERMELHO = new Color(0xEA0038);
    public static final Color AMARELO_AVISO = new Color(0xFFF3C4);
    public static final Color CHIP_DATA = new Color(0xFFFFFF);

    private static final String FAMILIA = Font.SANS_SERIF; // lógica: usa fallback do sistema para emojis
    private static final ZoneId FUSO = ZoneId.systemDefault();

    private Tema() {
    }

    public static Font fonte(int estilo, float tamanho) {
        return new Font(FAMILIA, estilo, Math.round(tamanho));
    }

    public static void suavizar(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
    }

    public static Color cor(String hex, Color padrao) {
        try {
            return hex == null ? padrao : Color.decode(hex);
        } catch (NumberFormatException e) {
            return padrao;
        }
    }

    /** Avatar circular: imagem do servidor de figurinhas ou iniciais coloridas como reserva. */
    public static void desenharAvatar(Graphics2D g, int x, int y, int tamanho, String arquivo, String nome, Color corBase) {
        suavizar(g);
        Ellipse2D circulo = new Ellipse2D.Double(x, y, tamanho, tamanho);
        BufferedImage imagem = arquivo == null ? null : Imagens.obter(arquivo);
        if (imagem != null) {
            g.setColor(new Color(0xDFE5E7));
            g.fill(circulo);
            java.awt.Shape anterior = g.getClip();
            g.clip(circulo);
            int margem = tamanho / 8;
            g.drawImage(imagem, x + margem, y + margem, tamanho - 2 * margem, tamanho - 2 * margem, null);
            g.setClip(anterior);
        } else {
            g.setColor(corBase == null ? new Color(0xDFE5E7) : corBase);
            g.fill(circulo);
            String iniciais = nome == null || nome.isBlank() ? "?" : nome.substring(0, 1).toUpperCase();
            g.setColor(Color.WHITE);
            g.setFont(fonte(Font.BOLD, tamanho * 0.42f));
            FontMetrics fm = g.getFontMetrics();
            g.drawString(iniciais, x + (tamanho - fm.stringWidth(iniciais)) / 2, y + (tamanho - fm.getHeight()) / 2 + fm.getAscent());
        }
    }

    public static void desenharIconeGrupo(Graphics2D g, int x, int y, int tamanho) {
        suavizar(g);
        g.setColor(new Color(0xDFE5E7));
        g.fillOval(x, y, tamanho, tamanho);
        g.setColor(Color.WHITE);
        int c = tamanho / 2;
        g.fillOval(x + c - tamanho / 5 - tamanho / 7, y + tamanho / 5, tamanho / 4, tamanho / 4);
        g.fillOval(x + c + tamanho / 14, y + tamanho / 5, tamanho / 4, tamanho / 4);
        g.fillArc(x + tamanho / 8, y + tamanho / 2, tamanho * 3 / 8, tamanho / 2, 0, 180);
        g.fillArc(x + tamanho / 2, y + tamanho / 2, tamanho * 3 / 8, tamanho / 2, 0, 180);
    }

    public static String hora(long epochMs) {
        return DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(epochMs).atZone(FUSO));
    }

    public static LocalDate dia(long epochMs) {
        return Instant.ofEpochMilli(epochMs).atZone(FUSO).toLocalDate();
    }

    /** "HOJE", "ONTEM", dia da semana ou data, como nos separadores dos mensageiros. */
    public static String rotuloDia(LocalDate dia) {
        LocalDate hoje = LocalDate.now(FUSO);
        if (dia.equals(hoje)) {
            return "HOJE";
        }
        if (dia.equals(hoje.minusDays(1))) {
            return "ONTEM";
        }
        return DateTimeFormatter.ofPattern("dd/MM/yyyy").format(dia);
    }

    /** Horário curto para a lista de conversas: HH:mm hoje, "Ontem" ou dd/MM. */
    public static String horaLista(long epochMs) {
        if (epochMs <= 0) {
            return "";
        }
        LocalDate dia = dia(epochMs);
        LocalDate hoje = LocalDate.now(FUSO);
        if (dia.equals(hoje)) {
            return hora(epochMs);
        }
        if (dia.equals(hoje.minusDays(1))) {
            return "Ontem";
        }
        return DateTimeFormatter.ofPattern("dd/MM").format(dia);
    }

    public static String vistoPorUltimo(long epochMs) {
        if (epochMs <= 0) {
            return "offline";
        }
        LocalDate dia = dia(epochMs);
        String quando = dia.equals(LocalDate.now(FUSO)) ? "hoje" : dia.equals(LocalDate.now(FUSO).minusDays(1)) ? "ontem"
                : "em " + DateTimeFormatter.ofPattern("dd/MM").format(dia);
        return "visto por último " + quando + " às " + hora(epochMs);
    }

    /** Campo arredondado com texto de exemplo (placeholder). */
    /** JLabel que nunca interpreta HTML (dados vindos da rede: nicks, avisos, prévias). */
    public static javax.swing.JLabel rotuloTexto() {
        javax.swing.JLabel l = new javax.swing.JLabel();
        l.putClientProperty("html.disable", Boolean.TRUE);
        return l;
    }

    /** Campo de senha com o mesmo visual arredondado e texto de exemplo. */
    public static javax.swing.JPasswordField campoSenha(String exemplo) {
        javax.swing.JPasswordField campo = new javax.swing.JPasswordField() {
            @Override
            protected void paintComponent(Graphics g) {
                pintarCampo(this, g, exemplo, () -> super.paintComponent(g));
            }
        };
        return estilizarCampo(campo);
    }

    private static void pintarCampo(JTextField c, Graphics g, String exemplo, Runnable superPaint) {
        Graphics2D g2 = (Graphics2D) g.create();
        suavizar(g2);
        g2.setColor(c.getBackground());
        g2.fillRoundRect(0, 0, c.getWidth() - 1, c.getHeight() - 1, 18, 18);
        g2.dispose();
        superPaint.run();
        if (c.getDocument().getLength() == 0 && !c.isFocusOwner()) {
            Graphics2D g3 = (Graphics2D) g.create();
            suavizar(g3);
            g3.setColor(SECUNDARIO);
            g3.setFont(c.getFont());
            Insets in = c.getInsets();
            FontMetrics fm = g3.getFontMetrics();
            g3.drawString(exemplo, in.left, (c.getHeight() - fm.getHeight()) / 2 + fm.getAscent());
            g3.dispose();
        }
    }

    public static JTextField campo(String exemplo) {
        JTextField campo = new JTextField() {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                suavizar(g2);
                g2.setColor(getBackground());
                g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 18, 18);
                g2.dispose();
                super.paintComponent(g);
                if (getText().isEmpty() && !isFocusOwner()) {
                    Graphics2D g3 = (Graphics2D) g.create();
                    suavizar(g3);
                    g3.setColor(SECUNDARIO);
                    g3.setFont(getFont());
                    Insets in = getInsets();
                    FontMetrics fm = g3.getFontMetrics();
                    g3.drawString(exemplo, in.left, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
                    g3.dispose();
                }
            }
        };
        return estilizarCampo(campo);
    }

    private static <T extends JTextField> T estilizarCampo(T campo) {
        campo.setOpaque(false);
        campo.setBackground(BRANCO);
        campo.setForeground(TEXTO);
        campo.setCaretColor(VERDE_ESCURO);
        campo.setFont(fonte(Font.PLAIN, 15));
        campo.setBorder(BorderFactory.createEmptyBorder(9, 14, 9, 14));
        campo.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusGained(java.awt.event.FocusEvent e) {
                campo.repaint();
            }

            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                campo.repaint();
            }
        });
        return campo;
    }

    /** Botão plano (ícone/texto) sem a moldura padrão do Swing. */
    public static JButton botaoPlano(String texto, String dica) {
        JButton b = new JButton(texto) {
            @Override
            protected void paintComponent(Graphics g) {
                if (getModel().isRollover() || getModel().isPressed()) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    suavizar(g2);
                    g2.setColor(new Color(0, 0, 0, getModel().isPressed() ? 30 : 15));
                    g2.fillOval(0, 0, getWidth() - 1, getHeight() - 1);
                    g2.dispose();
                }
                super.paintComponent(g);
            }
        };
        b.setToolTipText(dica);
        b.setFont(fonte(Font.PLAIN, 20));
        b.setForeground(new Color(0x54656F));
        b.setContentAreaFilled(false);
        b.setBorderPainted(false);
        b.setFocusPainted(false);
        b.setRolloverEnabled(true);
        b.setOpaque(false);
        b.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        b.setPreferredSize(new java.awt.Dimension(40, 40));
        b.setMargin(new Insets(0, 0, 0, 0));
        return b;
    }

    /** Barra de rolagem fina e discreta, como nos mensageiros modernos. */
    public static void rolagemFina(javax.swing.JScrollPane rolagem) {
        javax.swing.JScrollBar barra = rolagem.getVerticalScrollBar();
        barra.setPreferredSize(new java.awt.Dimension(8, 8));
        barra.setOpaque(false);
        barra.setUI(new javax.swing.plaf.basic.BasicScrollBarUI() {
            @Override
            protected void configureScrollBarColors() {
                thumbColor = new Color(0, 0, 0, 60);
                trackColor = new Color(0, 0, 0, 0);
            }

            @Override
            protected JButton createDecreaseButton(int o) {
                return semTamanho();
            }

            @Override
            protected JButton createIncreaseButton(int o) {
                return semTamanho();
            }

            private JButton semTamanho() {
                JButton b = new JButton();
                b.setPreferredSize(new java.awt.Dimension(0, 0));
                return b;
            }

            @Override
            protected void paintTrack(Graphics g, javax.swing.JComponent c, java.awt.Rectangle r) {
            }

            @Override
            protected void paintThumb(Graphics g, javax.swing.JComponent c, java.awt.Rectangle r) {
                if (r.isEmpty()) {
                    return;
                }
                Graphics2D g2 = (Graphics2D) g.create();
                suavizar(g2);
                g2.setColor(isDragging ? new Color(0, 0, 0, 110) : thumbColor);
                g2.fillRoundRect(r.x + 1, r.y + 2, r.width - 2, r.height - 4, 8, 8);
                g2.dispose();
            }
        });
    }

    /** Botão verde principal (Entrar). */
    public static JButton botaoPrimario(String texto) {
        JButton b = new JButton(texto) {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                suavizar(g2);
                g2.setColor(getModel().isPressed() ? VERDE_ESCURO.darker() : getModel().isRollover() ? VERDE_ESCURO : VERDE);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), getHeight(), getHeight());
                g2.dispose();
                super.paintComponent(g);
            }
        };
        b.setForeground(Color.WHITE);
        b.setFont(fonte(Font.BOLD, 15));
        b.setContentAreaFilled(false);
        b.setBorderPainted(false);
        b.setFocusPainted(false);
        b.setRolloverEnabled(true);
        b.setOpaque(false);
        b.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        return b;
    }

    /** Borda arredondada simples, usada em cartões e chips. */
    public static final class BordaArredondada extends AbstractBorder {
        private final Color cor;
        private final int raio;
        private final Insets margem;

        public BordaArredondada(Color cor, int raio, Insets margem) {
            this.cor = cor;
            this.raio = raio;
            this.margem = margem;
        }

        @Override
        public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
            Graphics2D g2 = (Graphics2D) g.create();
            suavizar(g2);
            g2.setColor(cor);
            g2.setStroke(new BasicStroke(1f));
            g2.drawRoundRect(x, y, w - 1, h - 1, raio, raio);
            g2.dispose();
        }

        @Override
        public Insets getBorderInsets(Component c) {
            return margem;
        }
    }

    public static void semBorda(JComponent c) {
        c.setBorder(BorderFactory.createEmptyBorder());
    }
}
