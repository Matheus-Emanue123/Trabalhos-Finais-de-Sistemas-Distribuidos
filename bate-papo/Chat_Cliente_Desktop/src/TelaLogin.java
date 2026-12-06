import chat.comum.Protocolo;
import chat.comum.Usuario;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.WindowConstants;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;

/** Tela de entrada: nickname, avatar e cor do nome. */
public final class TelaLogin extends JFrame {
    private static final List<String> AVATARES = List.of("homem.png", "menina.png", "manIcon.png", "woman.png",
            "neutralIcon.png", "sinal-de-interrogacao.png");
    private static final List<String> CORES = List.of("#1f7aec", "#00a884", "#d93a3a", "#8e44ad", "#e67e22", "#111b21");

    private final JTextField txtNick = Tema.campo("Seu nickname");
    private final javax.swing.JPasswordField txtSenha = Tema.campoSenha("No primeiro acesso, a senha escolhida fica cadastrada");
    private final JLabel lblErro = new JLabel(" ");
    private final List<Escolha> avatares = new ArrayList<>();
    private final List<Escolha> cores = new ArrayList<>();
    private final Preferences prefs = Preferences.userNodeForPackage(TelaLogin.class);
    private String avatar;
    private String cor;

    public TelaLogin() {
        this(null);
    }

    /** @param erro motivo de voltar ao login (ex.: senha incorreta), mostrado em vermelho. */
    public TelaLogin(String erro) {
        super("Bate-papo SD");
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        avatar = prefs.get("avatar", "homem.png");
        cor = prefs.get("cor", CORES.get(0));

        JPanel fundo = new JPanel(new GridBagLayout()) {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                g.setColor(Tema.VERDE_ESCURO);
                g.fillRect(0, 0, getWidth(), 222);
            }
        };
        fundo.setBackground(new Color(0xD1D7DB));

        JPanel cartao = new JPanel();
        cartao.setLayout(new BoxLayout(cartao, BoxLayout.Y_AXIS));
        cartao.setBackground(Tema.BRANCO);
        cartao.setBorder(BorderFactory.createEmptyBorder(32, 44, 28, 44));

        JLabel titulo = new JLabel("Bate-papo SD");
        titulo.setFont(Tema.fonte(Font.BOLD, 26));
        titulo.setForeground(Tema.TEXTO);
        JLabel subtitulo = new JLabel("<html>Converse com clientes Desktop, Web e Python pela mesma rede.<br>"
                + "Mensagens em JSON protegidas por AES-256-GCM.</html>");
        subtitulo.setFont(Tema.fonte(Font.PLAIN, 14));
        subtitulo.setForeground(Tema.SECUNDARIO);

        txtNick.setText(prefs.get("nick", ""));
        txtNick.setBackground(Tema.CINZA_PAINEL);
        txtNick.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        txtNick.addActionListener(e -> txtSenha.requestFocusInWindow());
        txtSenha.setBackground(Tema.CINZA_PAINEL);
        txtSenha.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        txtSenha.addActionListener(e -> entrar());
        lblErro.putClientProperty("html.disable", Boolean.TRUE);
        if (erro != null) {
            lblErro.setText(erro);
        }

        JPanel linhaAvatares = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        linhaAvatares.setOpaque(false);
        for (String a : AVATARES) {
            Escolha e = new Escolha(52, () -> a.equals(avatar)) {
                @Override
                void desenhar(Graphics2D g, int x, int y, int t) {
                    Tema.desenharAvatar(g, x, y, t, a, "?", null);
                }
            };
            e.ao(() -> {
                avatar = a;
                avatares.forEach(Component::repaint);
            });
            avatares.add(e);
            linhaAvatares.add(e);
        }

        JPanel linhaCores = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        linhaCores.setOpaque(false);
        for (String c : CORES) {
            Escolha e = new Escolha(36, () -> c.equalsIgnoreCase(cor)) {
                @Override
                void desenhar(Graphics2D g, int x, int y, int t) {
                    g.setColor(Color.decode(c));
                    g.fillOval(x, y, t, t);
                }
            };
            e.ao(() -> {
                cor = c;
                cores.forEach(Component::repaint);
            });
            cores.add(e);
            linhaCores.add(e);
        }

        JButton btnEntrar = Tema.botaoPrimario("Entrar na conversa");
        btnEntrar.setAlignmentX(Component.LEFT_ALIGNMENT);
        btnEntrar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 46));
        btnEntrar.setPreferredSize(new Dimension(300, 46));
        btnEntrar.addActionListener(e -> entrar());

        lblErro.setForeground(Tema.VERMELHO);
        lblErro.setFont(Tema.fonte(Font.PLAIN, 13));

        JLabel rodape = new JLabel("<html>Middlewares: " + String.join(" → ", Util.middlewares())
                + " (failover automático)<br>Servidor web: " + Util.webBase() + "</html>");
        rodape.setFont(Tema.fonte(Font.PLAIN, 12));
        rodape.setForeground(Tema.SECUNDARIO);

        for (JComponent c : new JComponent[]{titulo, subtitulo, txtNick, txtSenha, linhaAvatares, linhaCores, lblErro, rodape}) {
            c.setAlignmentX(Component.LEFT_ALIGNMENT);
        }
        cartao.add(titulo);
        cartao.add(Box.createVerticalStrut(6));
        cartao.add(subtitulo);
        cartao.add(Box.createVerticalStrut(24));
        cartao.add(rotulo("Nickname"));
        cartao.add(Box.createVerticalStrut(6));
        cartao.add(txtNick);
        cartao.add(Box.createVerticalStrut(14));
        cartao.add(rotulo("Senha"));
        cartao.add(Box.createVerticalStrut(6));
        cartao.add(txtSenha);
        cartao.add(Box.createVerticalStrut(18));
        cartao.add(rotulo("Avatar"));
        cartao.add(Box.createVerticalStrut(8));
        cartao.add(linhaAvatares);
        cartao.add(Box.createVerticalStrut(18));
        cartao.add(rotulo("Cor do seu nome"));
        cartao.add(Box.createVerticalStrut(8));
        cartao.add(linhaCores);
        cartao.add(Box.createVerticalStrut(8));
        cartao.add(lblErro);
        cartao.add(Box.createVerticalStrut(8));
        cartao.add(btnEntrar);
        cartao.add(Box.createVerticalStrut(18));
        cartao.add(rodape);
        cartao.setPreferredSize(new Dimension(520, cartao.getPreferredSize().height));

        fundo.add(cartao);
        setContentPane(fundo);
        setMinimumSize(new Dimension(760, 740));
        setSize(1000, 760);
        setLocationRelativeTo(null);
        Imagens.aoCarregar(() -> avatares.forEach(Component::repaint));
    }

    private static JLabel rotulo(String texto) {
        JLabel l = new JLabel(texto.toUpperCase());
        l.setFont(Tema.fonte(Font.BOLD, 12));
        l.setForeground(Tema.VERDE_ESCURO);
        return l;
    }

    private void entrar() {
        String nick = Protocolo.validarNick(txtNick.getText());
        if (nick == null) {
            lblErro.setText("Nickname de 1 a 24 caracteres, sem * < > & aspas ou barra invertida.");
            txtNick.requestFocusInWindow();
            return;
        }
        String senha = new String(txtSenha.getPassword());
        if (senha.length() < 4) {
            lblErro.setText("A senha precisa de pelo menos 4 caracteres.");
            txtSenha.requestFocusInWindow();
            return;
        }
        prefs.put("nick", nick);
        prefs.put("avatar", avatar);
        prefs.put("cor", cor);
        Util.nickname = nick;
        Util.avatar = avatar;
        Util.cor = cor;
        TelaChat chat = new TelaChat(new Usuario(nick, avatar, cor), senha);
        chat.setBounds(getBounds());
        chat.setVisible(true);
        dispose();
    }

    /** Opção circular clicável (avatar ou cor) com anel verde quando selecionada. */
    private abstract static class Escolha extends JComponent {
        private final int tamanho;
        private final java.util.function.BooleanSupplier selecionada;
        private Runnable acao = () -> { };

        Escolha(int tamanho, java.util.function.BooleanSupplier selecionada) {
            this.tamanho = tamanho;
            this.selecionada = selecionada;
            setPreferredSize(new Dimension(tamanho + 8, tamanho + 8));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    acao.run();
                }
            });
        }

        void ao(Runnable acao) {
            this.acao = acao;
        }

        abstract void desenhar(Graphics2D g, int x, int y, int t);

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Tema.suavizar(g2);
            desenhar(g2, 4, 4, tamanho);
            if (selecionada.getAsBoolean()) {
                g2.setColor(Tema.VERDE);
                g2.setStroke(new BasicStroke(3f));
                g2.drawOval(1, 1, tamanho + 5, tamanho + 5);
            }
            g2.dispose();
        }
    }

    static JLabel centralizado(String texto) {
        JLabel l = new JLabel(texto, SwingConstants.CENTER);
        l.setLayout(new BorderLayout());
        return l;
    }
}
