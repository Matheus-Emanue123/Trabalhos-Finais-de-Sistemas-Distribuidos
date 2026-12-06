import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Painel de controle do middleware: estado do banco, do par (replicação), dos serviços
 * por tipo de cliente, da publicidade e a linha do tempo de eventos.
 * Construído em código (sem .form), portanto compila apenas com javac.
 */
public class FrmPainelDeControle extends JFrame {
    private static final Color FUNDO = new Color(0x111B21);
    private static final Color CARTAO = new Color(0x202C33);
    private static final Color TEXTO = new Color(0xE9EDEF);
    private static final Color SECUNDARIO = new Color(0x8696A0);
    private static final Color VERDE = new Color(0x00A884);
    private static final Color VERMELHO = new Color(0xEA4335);

    private final JLabel lblBanco = valor();
    private final JLabel lblPar = valor();
    private final JLabel lblPublicidade = valor();
    private final JLabel lblSessoes = valor();
    private final Map<String, JToggleButton> botoes = new LinkedHashMap<>();
    private final JToggleButton btnPublicidade = alternador("Enviar publicidade");
    private final JToggleButton btnBanco = alternador("Simular queda do banco");
    private final JTextArea eventos = new JTextArea();
    private volatile String estatisticas = "";

    public FrmPainelDeControle() {
        setTitle("Middleware " + Util.nome() + " — Painel de Controle");
        setDefaultCloseOperation(WindowConstants.HIDE_ON_CLOSE);
        JPanel raiz = new JPanel(new BorderLayout(12, 12));
        raiz.setBackground(FUNDO);
        raiz.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));

        JLabel titulo = new JLabel("Middleware " + Util.nome() + "  ·  " + Util.papel().toUpperCase());
        titulo.setForeground(TEXTO);
        titulo.setFont(titulo.getFont().deriveFont(Font.BOLD, 20f));
        raiz.add(titulo, BorderLayout.NORTH);

        JPanel centro = new JPanel(new BorderLayout(12, 12));
        centro.setOpaque(false);
        JPanel cartoes = new JPanel(new GridLayout(2, 2, 10, 10));
        cartoes.setOpaque(false);
        cartoes.add(cartao("Banco de dados", lblBanco));
        cartoes.add(cartao("Middleware par (replicação)", lblPar));
        cartoes.add(cartao("Publicidade multicast", lblPublicidade));
        cartoes.add(cartao("Sessões de clientes", lblSessoes));
        centro.add(cartoes, BorderLayout.NORTH);

        JPanel controles = new JPanel();
        controles.setOpaque(false);
        controles.setLayout(new BoxLayout(controles, BoxLayout.Y_AXIS));
        for (String servico : Util.SERVICOS) {
            String rotulo = switch (servico) {
                case "desktop" -> "Servidor Desktop (Java)";
                case "web" -> "Servidor Web (gateway GlassFish)";
                default -> "Servidor Terceiros (Python)";
            };
            JToggleButton botao = alternador(rotulo + " · porta " + Util.porta(servico));
            botao.addActionListener(e -> alternarServico(servico, botao));
            botoes.put(servico, botao);
            controles.add(botao);
            controles.add(Box.createVerticalStrut(6));
        }
        btnPublicidade.addActionListener(e -> Publicidade.ativar(btnPublicidade.isSelected()));
        controles.add(btnPublicidade);
        controles.add(Box.createVerticalStrut(6));
        btnBanco.addActionListener(e -> {
            Util.banco().simularFalha(btnBanco.isSelected());
            Eventos.registrar(btnBanco.isSelected() ? "Banco DESLIGADO (simulação)" : "Banco religado");
        });
        controles.add(btnBanco);
        controles.add(Box.createVerticalStrut(6));
        JButton btnAnuncio = new JButton("Anunciar agora");
        btnAnuncio.addActionListener(e -> Thread.ofVirtual().start(Publicidade::anunciarAgora));
        estilizar(btnAnuncio);
        controles.add(btnAnuncio);
        centro.add(controles, BorderLayout.WEST);

        eventos.setEditable(false);
        eventos.setBackground(new Color(0x0B141A));
        eventos.setForeground(new Color(0xD1D7DB));
        eventos.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        eventos.setLineWrap(true);
        Eventos.recentes().forEach(l -> eventos.append(l + "\n"));
        Eventos.ouvir(linha -> SwingUtilities.invokeLater(() -> {
            eventos.append(linha + "\n");
            if (eventos.getLineCount() > 400) {
                try {
                    eventos.replaceRange("", 0, eventos.getLineEndOffset(100));
                } catch (javax.swing.text.BadLocationException ignorado) {
                    // Nunca ocorre com offsets válidos.
                }
            }
            eventos.setCaretPosition(eventos.getDocument().getLength());
        }));
        JScrollPane rolagem = new JScrollPane(eventos);
        rolagem.setBorder(BorderFactory.createTitledBorder(BorderFactory.createLineBorder(CARTAO), "Eventos",
                0, 0, null, SECUNDARIO));
        rolagem.setOpaque(false);
        centro.add(rolagem, BorderLayout.CENTER);
        raiz.add(centro, BorderLayout.CENTER);

        setContentPane(raiz);
        setMinimumSize(new Dimension(980, 620));
        setLocationRelativeTo(null);

        new Timer(1000, e -> atualizar()).start();
        Thread.ofVirtual().start(this::coletarEstatisticas);
        atualizar();
    }

    private void alternarServico(String servico, JToggleButton botao) {
        if (botao.isSelected()) {
            try {
                Util.iniciar(servico);
            } catch (java.io.IOException erro) {
                botao.setSelected(false);
                RegistroErros.servidor(servico, null, null, "FrmPainelDeControle:ativar", erro);
                JOptionPane.showMessageDialog(this, "Não foi possível ativar: " + erro.getMessage());
            }
        } else {
            int resposta = JOptionPane.showConfirmDialog(this, "Parar o atendimento de clientes " + servico.toUpperCase()
                    + "? Eles vão migrar automaticamente para o middleware par.", "Confirmação", JOptionPane.YES_NO_OPTION);
            if (resposta == JOptionPane.YES_OPTION) {
                Thread.ofVirtual().start(() -> Util.parar(servico));
            } else {
                botao.setSelected(true);
            }
        }
    }

    private void coletarEstatisticas() {
        while (true) {
            try {
                long[] e = Util.banco().estatisticas();
                estatisticas = e[0] + " mensagens · " + e[1] + " usuários · " + e[2] + " pendentes";
            } catch (Exception erro) {
                estatisticas = "sem acesso: " + Util.banco().ultimoErro();
            }
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void atualizar() {
        boolean bancoOk = Util.banco().disponivel();
        definir(lblBanco, (bancoOk ? "● ONLINE" : "● FORA DO AR") + "<br><small>" + Util.banco().url() + "<br>" + estatisticas + "</small>", bancoOk);
        boolean parVivo = Replicacao.parVivo();
        definir(lblPar, (parVivo ? "● Middleware " + Replicacao.nomePar() + " ativo" : "● Sem contato")
                + "<br><small>" + Util.config().texto("par.endereco", "(nenhum)")
                + (Replicacao.linkSaidaAtivo() ? " · replicando" : " · fila pendente") + "</small>", parVivo);
        definir(lblPublicidade, (Publicidade.ativa() ? (Publicidade.lider() ? "● Emitindo" : "● Em espera (par lidera)") : "● Desligada")
                + "<br><small>#" + Publicidade.seq() + " a cada " + Publicidade.intervalo() + " s · "
                + Publicidade.grupo() + ":" + Publicidade.porta() + "</small>", Publicidade.ativa());
        StringBuilder sessoes = new StringBuilder("● " + Central.quantidadeSessoes() + " conectadas<br><small>");
        for (String s : Util.SERVICOS) {
            sessoes.append(s).append(": ").append(Util.sessoes(s)).append("  ");
        }
        definir(lblSessoes, sessoes + "</small>", Central.quantidadeSessoes() > 0);
        for (Map.Entry<String, JToggleButton> e : botoes.entrySet()) {
            e.getValue().setSelected(Util.ativo(e.getKey()));
        }
        btnPublicidade.setSelected(Publicidade.ativa());
    }

    private static void definir(JLabel rotulo, String html, boolean ok) {
        rotulo.setText("<html>" + html + "</html>");
        rotulo.setForeground(ok ? VERDE : VERMELHO);
    }

    private static JLabel valor() {
        JLabel l = new JLabel();
        l.setFont(l.getFont().deriveFont(Font.BOLD, 14f));
        return l;
    }

    private static JPanel cartao(String titulo, JLabel conteudo) {
        JPanel p = new JPanel(new BorderLayout(4, 4));
        p.setBackground(CARTAO);
        p.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        JLabel t = new JLabel(titulo.toUpperCase());
        t.setForeground(SECUNDARIO);
        t.setFont(t.getFont().deriveFont(Font.PLAIN, 11f));
        p.add(t, BorderLayout.NORTH);
        p.add(conteudo, BorderLayout.CENTER);
        return p;
    }

    private static JToggleButton alternador(String texto) {
        JToggleButton b = new JToggleButton(texto);
        estilizar(b);
        return b;
    }

    private static void estilizar(javax.swing.AbstractButton b) {
        b.setAlignmentX(LEFT_ALIGNMENT);
        b.setMaximumSize(new Dimension(320, 36));
        b.setPreferredSize(new Dimension(320, 36));
        b.setFocusPainted(false);
        b.setBackground(CARTAO);
        b.setForeground(TEXTO);
        b.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
        b.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
        // O Metal pinta o botão selecionado com a própria cor (azul-claro) e ignora o fundo:
        // desligamos essa pintura para o fundo escuro valer e o texto branco continuar legível.
        b.setContentAreaFilled(false);
        b.setOpaque(true);
        if (b instanceof JToggleButton toggle) {
            toggle.addChangeListener(e -> toggle.setBackground(toggle.isSelected() ? new Color(0x005C4B) : CARTAO));
        }
    }
}
