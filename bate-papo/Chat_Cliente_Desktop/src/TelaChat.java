import chat.comum.ConexaoChat;
import chat.comum.Configuracao;
import chat.comum.Cripto;
import chat.comum.MensagemChat;
import chat.comum.Protocolo;
import chat.comum.ReceptorPublicidade;
import chat.comum.TelemetriaErros;
import chat.comum.Usuario;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.net.InetAddress;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Janela principal do cliente desktop: lista de conversas à esquerda (sala geral + conversas
 * privadas), conversa à direita, publicidade sincronizada no rodapé da lista.
 * Toda a rede roda em Virtual Threads (ConexaoChat); a interface só é tocada na EDT.
 */
public final class TelaChat extends JFrame {
    private static final String SALA = MensagemChat.SALA_GERAL;
    private static final String[] EMOJIS = {"😀", "😁", "😂", "🤣", "😊", "😍", "😘", "😎", "🤔", "😮", "😢", "😭",
            "😡", "👍", "👎", "👏", "🙏", "💪", "🎉", "🔥", "❤️", "💔", "👌", "✅"};

    private record Aviso(long quando, String texto) { }

    private final Usuario eu;
    private final ConexaoChat conexao;
    private final ReceptorPublicidade receptor;

    private final Map<String, MensagemChat> mensagens = new LinkedHashMap<>();
    private final Map<String, PainelMensagens.Estado> estados = new HashMap<>();
    private final Map<String, Usuario> usuarios = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, Integer> naoLidas = new HashMap<>();
    private final Map<String, Map<String, Long>> digitando = new HashMap<>();
    private final List<Aviso> avisos = new ArrayList<>();
    private String conversaAtual = SALA;
    private String servidor;
    private ConexaoChat.Estado estadoConexao = ConexaoChat.Estado.CONECTANDO;
    private String estiloAtual = "fala";
    private long ultimoDigitandoEnviado;
    private boolean avisouQueda;

    private final ListaConversas lista = new ListaConversas();
    private final JTextField busca = Tema.campo("Pesquisar ou começar uma nova conversa");
    private final PainelMensagens painel;
    private final JScrollPane rolagem;
    private final JLabel lblStatus = new JLabel();
    private final JLabel lblTitulo = Tema.rotuloTexto();
    private final JLabel lblSubtitulo = Tema.rotuloTexto();
    private final JLabel lblMeuNome = Tema.rotuloTexto();
    private final JLabel banner = Tema.rotuloTexto();
    private final JTextField campo = Tema.campo("Digite uma mensagem");
    private final JButton btnEstilo = new JButton();
    private final PainelPublicidade publicidade = new PainelPublicidade();
    private final AvatarCabecalho avatarCabecalho = new AvatarCabecalho();
    private final Timer pararDigitando = new Timer(3500, e -> enviarDigitando(false));

    private final String senha;
    private final Runnable ouvinteImagens = () -> SwingUtilities.invokeLater(this::repaint);
    private final Timer relogio = new Timer(1000, e -> expirarDigitando());
    /** Motivo para voltar ao login ao fechar (senha incorreta, "Sair"); null = fechar o programa. */
    private String voltarAoLogin;

    public TelaChat(Usuario eu, String senha) {
        super("Bate-papo SD — " + eu.nick);
        this.eu = eu.normalizado();
        this.senha = senha;
        this.painel = new PainelMensagens(eu.nick);
        this.rolagem = new JScrollPane(painel, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        usuarios.put(eu.nick, this.eu);
        montar();

        conexao = new ConexaoChat(Util.middlewares(), Cripto.global(), this::hello, p -> SwingUtilities.invokeLater(() -> processar(p)),
                (estado, srv, endereco, detalhe) -> SwingUtilities.invokeLater(() -> mudouEstado(estado, srv, endereco, detalhe)));
        receptor = new ReceptorPublicidade(Configuracao.global(), Cripto.global(),
                aviso -> SwingUtilities.invokeLater(() -> publicidade.mostrar(aviso)));
        conexao.iniciar();
        receptor.iniciar();

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                conexao.close();
                receptor.close();
                Imagens.removerOuvinte(ouvinteImagens); // "Sair" → login: a janela antiga não fica presa
                relogio.stop();
                pararDigitando.stop();
                if (voltarAoLogin != null) {
                    new TelaLogin(voltarAoLogin.isEmpty() ? null : voltarAoLogin).setVisible(true);
                } else {
                    System.exit(0);
                }
            }

            @Override
            public void windowActivated(WindowEvent e) {
                zerarNaoLidas(conversaAtual);
                marcarLidas();
            }
        });
        Imagens.aoCarregar(ouvinteImagens);
        relogio.start();
        pararDigitando.setRepeats(false);
        abrirConversa(SALA);
    }

    private JsonObject hello() {
        JsonObject hello = Protocolo.pacote("hello");
        hello.addProperty("cliente", "desktop");
        hello.addProperty("senha", senha);
        hello.add("usuario", Protocolo.json(eu));
        return hello;
    }

    // ================================================================ interface

    private void montar() {
        JSplitPane divisao = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, montarLateral(), montarConversa());
        divisao.setDividerLocation(390);
        divisao.setDividerSize(1);
        divisao.setBorder(null);
        divisao.setContinuousLayout(true);
        setContentPane(divisao);
        setMinimumSize(new Dimension(900, 600));
        setSize(1180, 760);
        setLocationRelativeTo(null);
    }

    private JComponent montarLateral() {
        JPanel lateral = new JPanel(new BorderLayout());
        lateral.setBackground(Tema.BRANCO);
        lateral.setMinimumSize(new Dimension(300, 200));

        JPanel topo = new JPanel(new BorderLayout(10, 0));
        topo.setBackground(Tema.CINZA_PAINEL);
        topo.setBorder(BorderFactory.createEmptyBorder(10, 16, 10, 10));
        topo.setPreferredSize(new Dimension(300, 64));
        JComponent meuAvatar = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                Tema.desenharAvatar((Graphics2D) g, 0, 2, 40, eu.avatar, eu.nick, Tema.cor(eu.cor, Tema.VERDE));
            }
        };
        meuAvatar.setPreferredSize(new Dimension(40, 44));
        JPanel identidade = new JPanel();
        identidade.setOpaque(false);
        identidade.setLayout(new BoxLayout(identidade, BoxLayout.Y_AXIS));
        JLabel nome = lblMeuNome;
        nome.setText(eu.nick);
        nome.setFont(Tema.fonte(Font.BOLD, 15));
        nome.setForeground(Tema.cor(eu.cor, Tema.TEXTO));
        lblStatus.setFont(Tema.fonte(Font.PLAIN, 12));
        identidade.add(nome);
        identidade.add(lblStatus);
        JButton menu = Tema.botaoPlano("⋮", "Menu");
        menu.addActionListener(e -> mostrarMenu(menu));
        topo.add(meuAvatar, BorderLayout.WEST);
        topo.add(identidade, BorderLayout.CENTER);
        topo.add(menu, BorderLayout.EAST);

        JPanel caixaBusca = new JPanel(new BorderLayout());
        caixaBusca.setBackground(Tema.BRANCO);
        caixaBusca.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        busca.setBackground(Tema.CINZA_PAINEL);
        busca.setFont(Tema.fonte(Font.PLAIN, 14));
        busca.getDocument().addDocumentListener(aoMudar(this::atualizarLista));
        caixaBusca.add(busca);

        JPanel norte = new JPanel(new BorderLayout());
        norte.add(topo, BorderLayout.NORTH);
        norte.add(caixaBusca, BorderLayout.SOUTH);

        lista.addListSelectionListener(e -> {
            ListaConversas.Item item = lista.getSelectedValue();
            if (!e.getValueIsAdjusting() && item != null && !item.id.equals(conversaAtual)) {
                abrirConversa(item.id);
            }
        });
        JScrollPane rolagemLista = new JScrollPane(lista);
        rolagemLista.setBorder(null);
        Tema.rolagemFina(rolagemLista);
        rolagemLista.getVerticalScrollBar().setUnitIncrement(24);

        lateral.add(norte, BorderLayout.NORTH);
        lateral.add(rolagemLista, BorderLayout.CENTER);
        lateral.add(publicidade, BorderLayout.SOUTH);
        return lateral;
    }

    private JComponent montarConversa() {
        JPanel conversa = new JPanel(new BorderLayout());

        JPanel cabecalho = new JPanel(new BorderLayout(12, 0));
        cabecalho.setBackground(Tema.CINZA_PAINEL);
        cabecalho.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 1, 1, 0, Tema.DIVISOR),
                BorderFactory.createEmptyBorder(10, 16, 10, 16)));
        cabecalho.setPreferredSize(new Dimension(400, 64));
        JPanel textos = new JPanel();
        textos.setOpaque(false);
        textos.setLayout(new BoxLayout(textos, BoxLayout.Y_AXIS));
        lblTitulo.setFont(Tema.fonte(Font.BOLD, 16));
        lblTitulo.setForeground(Tema.TEXTO);
        lblSubtitulo.setFont(Tema.fonte(Font.PLAIN, 13));
        lblSubtitulo.setForeground(Tema.SECUNDARIO);
        textos.add(Box.createVerticalGlue());
        textos.add(lblTitulo);
        textos.add(lblSubtitulo);
        textos.add(Box.createVerticalGlue());
        JButton erro = Tema.botaoPlano("⚠", "Demonstrar erro (envia exceção ao coletor de logs)");
        erro.addActionListener(e -> demonstrarErro());
        cabecalho.add(avatarCabecalho, BorderLayout.WEST);
        cabecalho.add(textos, BorderLayout.CENTER);
        cabecalho.add(erro, BorderLayout.EAST);

        banner.setOpaque(true);
        banner.setFont(Tema.fonte(Font.PLAIN, 13));
        banner.setBorder(BorderFactory.createEmptyBorder(7, 16, 7, 16));
        banner.setVisible(false);

        JPanel norte = new JPanel(new BorderLayout());
        norte.add(cabecalho, BorderLayout.NORTH);
        norte.add(banner, BorderLayout.SOUTH);

        rolagem.setBorder(null);
        Tema.rolagemFina(rolagem);
        rolagem.getVerticalScrollBar().setUnitIncrement(30);
        rolagem.getViewport().setBackground(Tema.FUNDO_CHAT);
        painel.aoClicarErro(m -> {
            estados.put(m.id, PainelMensagens.Estado.PENDENTE);
            painel.atualizarEstado(m.id, PainelMensagens.Estado.PENDENTE);
            conexao.enviarMensagem(m);
        });

        conversa.add(norte, BorderLayout.NORTH);
        conversa.add(rolagem, BorderLayout.CENTER);
        conversa.add(montarEntrada(), BorderLayout.SOUTH);
        return conversa;
    }

    private JComponent montarEntrada() {
        JPanel entrada = new JPanel(new BorderLayout(8, 0));
        entrada.setBackground(Tema.CINZA_PAINEL);
        entrada.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        JButton emoji = Tema.botaoPlano("☺", "Emojis e figurinhas");
        emoji.setFont(Tema.fonte(Font.PLAIN, 24));
        JPopupMenu seletor = montarSeletor();
        emoji.addActionListener(e -> seletor.show(emoji, 0, -seletor.getPreferredSize().height - 4));

        btnEstilo.setFont(Tema.fonte(Font.BOLD, 12));
        btnEstilo.setFocusPainted(false);
        btnEstilo.setBackground(Tema.BRANCO);
        btnEstilo.setForeground(Tema.VERDE_ESCURO);
        btnEstilo.setBorder(new Tema.BordaArredondada(Tema.DIVISOR, 18, new java.awt.Insets(6, 12, 6, 12)));
        btnEstilo.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        btnEstilo.setToolTipText("Modo da mensagem: Fala, Grita ou Xinga");
        JPopupMenu estilos = new JPopupMenu();
        for (String[] opcao : new String[][]{{"fala", "💬 Fala"}, {"grita", "📢 Grita"}, {"xinga", "🤬 Xinga"}}) {
            JMenuItem item = new JMenuItem(opcao[1]);
            item.setFont(Tema.fonte(Font.PLAIN, 14));
            item.addActionListener(e -> definirEstilo(opcao[0]));
            estilos.add(item);
        }
        btnEstilo.addActionListener(e -> estilos.show(btnEstilo, 0, -estilos.getPreferredSize().height - 4));
        definirEstilo("fala");

        campo.addActionListener(e -> enviarTexto());
        campo.getDocument().addDocumentListener(aoMudar(() -> {
            if (!campo.getText().isEmpty()) {
                enviarDigitando(true);
                pararDigitando.restart();
            }
        }));

        JButton enviar = new JButton("➤") {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                Tema.suavizar(g2);
                g2.setColor(getModel().isRollover() ? Tema.VERDE_ESCURO : Tema.VERDE);
                g2.fillOval(0, 0, getWidth() - 1, getHeight() - 1);
                g2.dispose();
                super.paintComponent(g);
            }
        };
        enviar.setForeground(Color.WHITE);
        enviar.setFont(Tema.fonte(Font.BOLD, 18));
        enviar.setContentAreaFilled(false);
        enviar.setBorderPainted(false);
        enviar.setFocusPainted(false);
        enviar.setRolloverEnabled(true);
        enviar.setPreferredSize(new Dimension(44, 44));
        enviar.setMargin(new java.awt.Insets(0, 0, 0, 0));
        enviar.setToolTipText("Enviar");
        enviar.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        enviar.addActionListener(e -> enviarTexto());

        JPanel esquerda = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        esquerda.setOpaque(false);
        esquerda.add(emoji);
        esquerda.add(btnEstilo);
        entrada.add(esquerda, BorderLayout.WEST);
        entrada.add(campo, BorderLayout.CENTER);
        entrada.add(enviar, BorderLayout.EAST);
        return entrada;
    }

    private JPopupMenu montarSeletor() {
        JPopupMenu popup = new JPopupMenu();
        JTabbedPane abas = new JTabbedPane();
        JPanel gradeEmojis = new JPanel(new GridLayout(0, 8, 2, 2));
        gradeEmojis.setBackground(Tema.BRANCO);
        for (String e : EMOJIS) {
            JButton b = Tema.botaoPlano(e, null);
            b.setFont(Tema.fonte(Font.PLAIN, 22));
            b.setPreferredSize(new Dimension(42, 42));
            b.addActionListener(ev -> {
                campo.replaceSelection(e);
                campo.requestFocusInWindow();
            });
            gradeEmojis.add(b);
        }
        JPanel gradeFigurinhas = new JPanel(new GridLayout(2, 3, 8, 8));
        gradeFigurinhas.setBackground(Tema.BRANCO);
        gradeFigurinhas.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        for (String nome : Imagens.FIGURINHAS) {
            JButton b = new JButton() {
                @Override
                protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    Tema.suavizar(g2);
                    if (getModel().isRollover()) {
                        g2.setColor(Tema.HOVER);
                        g2.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                    }
                    BufferedImage img = Imagens.obter(nome + ".png");
                    if (img != null) {
                        g2.drawImage(img, 8, 8, getWidth() - 16, getHeight() - 16, null);
                    }
                    g2.dispose();
                }
            };
            b.setPreferredSize(new Dimension(76, 76));
            b.setContentAreaFilled(false);
            b.setBorderPainted(false);
            b.setRolloverEnabled(true);
            b.setToolTipText("Enviar figurinha " + nome);
            b.addActionListener(ev -> {
                popup.setVisible(false);
                enviar(MensagemChat.nova(eu.nick, conversaAtual, "", estiloAtual, nome, "desktop"));
            });
            gradeFigurinhas.add(b);
        }
        abas.addTab("Emojis", gradeEmojis);
        abas.addTab("Figurinhas", gradeFigurinhas);
        popup.add(abas);
        return popup;
    }

    private void mostrarMenu(JComponent origem) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem conexaoInfo = new JMenuItem("Detalhes da conexão");
        conexaoInfo.addActionListener(e -> JOptionPane.showMessageDialog(this,
                "<html><b>Middlewares (ordem de failover):</b> " + String.join(" → ", conexao.enderecos())
                        + "<br><b>Conectado a:</b> " + (servidor == null ? "—" : "middleware " + servidor)
                        + "<br><b>Mensagens aguardando confirmação:</b> " + conexao.quantidadePendentes()
                        + "<br><b>Protocolo:</b> JSON v" + Protocolo.VERSAO + " em envelope AES-256-GCM (kid " + Cripto.global().kid() + ")"
                        + "<br><b>Publicidade:</b> multicast " + Configuracao.global().texto("multicast.grupo", "239.255.10.10")
                        + ":" + Configuracao.global().texto("multicast.porta", "6670")
                        + "<br><b>Servidor web:</b> " + Util.webBase() + "</html>",
                "Conexão", JOptionPane.INFORMATION_MESSAGE));
        JMenuItem erro = new JMenuItem("Demonstrar erro (telemetria)");
        erro.addActionListener(e -> demonstrarErro());
        JMenuItem sair = new JMenuItem("Sair");
        sair.addActionListener(e -> {
            voltarAoLogin = ""; // "Sair" volta à tela de login, como no cliente web
            dispose();
        });
        menu.add(conexaoInfo);
        menu.add(erro);
        menu.addSeparator();
        menu.add(sair);
        menu.show(origem, origem.getWidth() - menu.getPreferredSize().width, origem.getHeight());
    }

    private void definirEstilo(String estilo) {
        estiloAtual = estilo;
        btnEstilo.setText(switch (estilo) {
            case "grita" -> "📢 Grita ▾";
            case "xinga" -> "🤬 Xinga ▾";
            default -> "💬 Fala ▾";
        });
    }

    // ================================================================ envio

    private void enviarTexto() {
        String texto = converterEmoticons(campo.getText().strip());
        if (texto.isEmpty()) {
            return;
        }
        if (texto.length() > 2000) {
            JOptionPane.showMessageDialog(this, "A mensagem pode ter no máximo 2000 caracteres.");
            return;
        }
        enviar(MensagemChat.nova(eu.nick, conversaAtual, texto, estiloAtual, null, "desktop"));
        campo.setText("");
        definirEstilo("fala");
        pararDigitando.stop();
        enviarDigitando(false);
    }

    private void enviar(MensagemChat m) {
        registrar(m, PainelMensagens.Estado.PENDENTE, false);
        conexao.enviarMensagem(m);
        rolarParaFim();
    }

    /** Emoticons do chat original convertidos em emojis. */
    static String converterEmoticons(String texto) {
        return texto.replace("</3", "💔").replace("<3", "❤️").replace("<ok>", "👌").replace(":-)", "😁")
                .replace(";-)", "😉").replace("-_-", "😑").replace("s2_s2", "😍");
    }

    private void enviarDigitando(boolean ativo) {
        long agora = System.currentTimeMillis();
        if (ativo && agora - ultimoDigitandoEnviado < 2500) {
            return;
        }
        ultimoDigitandoEnviado = ativo ? agora : 0;
        JsonObject p = Protocolo.pacote("typing");
        p.addProperty("para", conversaAtual);
        p.addProperty("ativo", ativo);
        conexao.enviar(p);
    }

    private void demonstrarErro() {
        try {
            throw new IllegalStateException("Erro desktop provocado para demonstração");
        } catch (IllegalStateException e) {
            String host;
            try {
                host = InetAddress.getLocalHost().getHostName();
            } catch (Exception ex) {
                host = "desconhecido";
            }
            TelemetriaErros.erro("desktop", host + "/" + eu.nick, "TelaChat:demonstrarErro", e);
            adicionarAviso("⚠ Erro de demonstração enviado ao coletor de logs (client_desktop_errors.log)");
        }
    }

    // ================================================================ protocolo

    private void processar(JsonObject p) {
        switch (Protocolo.op(p)) {
            case "welcome" -> {
                servidor = Protocolo.texto(p, "servidor", "?");
                String voce = Protocolo.texto(p, "voce", eu.nick);
                if (!voce.equals(eu.nick)) { // grafia canônica cadastrada ("ana" → "Ana")
                    usuarios.remove(eu.nick);
                    eu.nick = voce;
                    usuarios.put(voce, eu);
                    painel.definirEu(voce);
                    lblMeuNome.setText(voce);
                    setTitle("Bate-papo SD — " + voce);
                }
                atualizarUsuarios(p.get("usuarios"));
                List<String> recebidas = new ArrayList<>();
                for (JsonElement e : p.getAsJsonArray("historico")) {
                    MensagemChat m = Protocolo.objeto(e, MensagemChat.class);
                    registrar(m, null, true);
                    if (!m.de.equals(eu.nick)) {
                        recebidas.add(m.id);
                    }
                }
                // ✓✓ cinza para o remetente: chegou a este aparelho (o middleware ignora repetidos).
                conexao.enviarRecibos(recebidas, MensagemChat.ENTREGUE);
                if (p.has("publicidade")) {
                    publicidade.mostrar(p.getAsJsonObject("publicidade"));
                }
                if (p.has("aviso")) {
                    adicionarAviso("⚠ " + Protocolo.texto(p, "aviso", ""));
                }
                reconstruir();
                marcarLidas();
            }
            case "message" -> {
                MensagemChat m = Protocolo.objeto(p.get("msg"), MensagemChat.class);
                boolean nova = !mensagens.containsKey(m.id);
                registrar(m, null, false);
                String conversa = m.conversaPara(eu.nick);
                if (nova && !m.de.equals(eu.nick)) {
                    // Conversa aberta com a janela em foco = lida (✓✓ azul); senão só entregue (✓✓ cinza).
                    if (conversa.equals(conversaAtual) && isActive()) {
                        lidasEnviadas.add(m.id);
                        conexao.enviarRecibos(List.of(m.id), MensagemChat.LIDA);
                    } else {
                        conexao.enviarRecibos(List.of(m.id), MensagemChat.ENTREGUE);
                    }
                }
                if (nova && !m.de.equals(eu.nick) && (!conversa.equals(conversaAtual) || !isActive())) {
                    naoLidas.merge(conversa, 1, Integer::sum);
                    atualizarLista();
                    atualizarTitulo();
                    if (!isActive()) {
                        java.awt.Toolkit.getDefaultToolkit().beep();
                    }
                }
                Map<String, Long> dig = digitando.get(conversa);
                if (dig != null && dig.remove(m.de) != null) {
                    atualizarCabecalho();
                }
            }
            case "ack" -> {
                String id = Protocolo.texto(p, "id", "");
                MensagemChat m = mensagens.get(id);
                if (Protocolo.logico(p, "ok", false)) {
                    if (m != null) {
                        m.criadoEm = Protocolo.longo(p, "criadoEm", m.criadoEm);
                        m.servidor = Protocolo.texto(p, "servidor", m.servidor);
                    }
                    definirEstado(id, PainelMensagens.Estado.ENVIADA);
                } else {
                    definirEstado(id, PainelMensagens.Estado.ERRO);
                    adicionarAviso("⚠ " + Protocolo.texto(p, "erro", "Mensagem recusada") + " — clique no ! para reenviar");
                }
            }
            case "receipt" -> {
                PainelMensagens.Estado estado = PainelMensagens.Estado.doProtocolo(Protocolo.texto(p, "estado", null));
                if (estado != null) {
                    definirEstado(Protocolo.texto(p, "id", ""), estado);
                }
            }
            case "presence" -> {
                atualizarUsuarios(p.get("usuarios"));
                atualizarLista();
                atualizarCabecalho();
            }
            case "typing" -> {
                String de = Protocolo.texto(p, "de", "");
                String para = Protocolo.texto(p, "para", SALA);
                String conversa = SALA.equals(para) ? SALA : de;
                if (Protocolo.logico(p, "ativo", false)) {
                    digitando.computeIfAbsent(conversa, k -> new HashMap<>()).put(de, System.currentTimeMillis() + 6000);
                } else if (digitando.containsKey(conversa)) {
                    digitando.get(conversa).remove(de);
                }
                atualizarLista();
                atualizarCabecalho();
            }
            case "error" -> {
                String codigo = Protocolo.texto(p, "codigo", "");
                if (Set.of("senha-incorreta", "senha-curta", "nick-invalido", "muitas-tentativas").contains(codigo)) {
                    voltarAoLogin = Protocolo.texto(p, "texto", "Login recusado");
                    dispose();
                } else {
                    adicionarAviso("⚠ Middleware: " + Protocolo.texto(p, "texto", "erro"));
                }
            }
            default -> {
                // pong e outros: nada a fazer na interface.
            }
        }
    }

    private void mudouEstado(ConexaoChat.Estado estado, String srv, String endereco, String detalhe) {
        estadoConexao = estado;
        switch (estado) {
            case CONECTADO -> {
                servidor = srv;
                boolean reserva = !"A".equals(srv);
                adicionarAviso((reserva ? "🔁 Failover: conectado ao middleware " + srv + " (reserva)"
                        : "🔒 Conectado ao middleware " + srv + " (principal)") + " · " + endereco);
                mostrarBanner(reserva ? "Conectado ao middleware reserva " + srv + " (" + endereco + "). As conversas continuam normalmente."
                        : null, new Color(0xE7F8F1));
                avisouQueda = false;
            }
            case DESCONECTADO -> {
                adicionarAviso("⚠ " + detalhe + " — reconectando automaticamente…");
                avisouQueda = true;
                mostrarBanner("Sem conexão com o middleware. Procurando o principal e o reserva…", Tema.AMARELO_AVISO);
            }
            case CONECTANDO -> {
                if (servidor == null || avisouQueda) {
                    mostrarBanner("Conectando a " + endereco + "…", Tema.AMARELO_AVISO);
                }
            }
            default -> {
            }
        }
        atualizarStatus();
    }

    // ================================================================ modelo

    private void registrar(MensagemChat m, PainelMensagens.Estado estado, boolean emLote) {
        MensagemChat existente = mensagens.get(m.id);
        if (existente != null) {
            existente.criadoEm = m.criadoEm > 0 ? m.criadoEm : existente.criadoEm;
            existente.servidor = m.servidor != null ? m.servidor : existente.servidor;
            if (estados.get(m.id) == PainelMensagens.Estado.PENDENTE || estados.get(m.id) == PainelMensagens.Estado.ERRO) {
                definirEstado(m.id, PainelMensagens.Estado.ENVIADA);
            }
            PainelMensagens.Estado doServidor = PainelMensagens.Estado.doProtocolo(m.estado);
            if (doServidor != null) {
                definirEstado(m.id, doServidor);
            }
            return;
        }
        mensagens.put(m.id, m);
        PainelMensagens.Estado doServidor = PainelMensagens.Estado.doProtocolo(m.estado);
        estados.put(m.id, estado != null ? estado : doServidor != null ? doServidor : PainelMensagens.Estado.ENVIADA);
        if (!usuarios.containsKey(m.de)) {
            usuarios.put(m.de, new Usuario(m.de, null, null).normalizado());
        }
        if (emLote) {
            return;
        }
        String conversa = m.conversaPara(eu.nick);
        if (conversa.equals(conversaAtual)) {
            List<MensagemChat> daConversa = mensagensDe(conversaAtual);
            boolean ultima = daConversa.get(daConversa.size() - 1) == m;
            if (ultima) {
                JScrollBar barra = rolagem.getVerticalScrollBar();
                boolean noFim = barra.getValue() + barra.getVisibleAmount() >= barra.getMaximum() - 80;
                MensagemChat anterior = daConversa.size() > 1 ? daConversa.get(daConversa.size() - 2) : null;
                if (anterior == null || !Tema.dia(chave(anterior)).equals(Tema.dia(chave(m)))) {
                    painel.adicionarData(Tema.rotuloDia(Tema.dia(chave(m))));
                }
                adicionarBalao(m, painel.terminaEmChip() ? null : anterior);
                painel.revalidate();
                painel.repaint();
                if (noFim || m.de.equals(eu.nick)) {
                    rolarParaFim();
                }
            } else {
                reconstruir();
            }
        }
        atualizarLista();
    }

    private void definirEstado(String id, PainelMensagens.Estado estado) {
        if (!mensagens.containsKey(id)) {
            return;
        }
        PainelMensagens.Estado atual = estados.get(id);
        if (atual != null && atual.confirmado() && (!estado.confirmado() || estado.ordinal() < atual.ordinal())) {
            return; // o recibo pode chegar antes do ack: ✓ → ✓✓ → ✓✓ azul nunca regride.
        }
        estados.put(id, estado);
        painel.atualizarEstado(id, estado);
    }

    private static long chave(MensagemChat m) {
        return m.criadoEm > 0 ? m.criadoEm : m.enviadoEm;
    }

    private List<MensagemChat> mensagensDe(String conversa) {
        return mensagens.values().stream().filter(m -> m.conversaPara(eu.nick).equals(conversa))
                .sorted(Comparator.comparingLong(TelaChat::chave)).collect(Collectors.toList());
    }

    private void atualizarUsuarios(JsonElement json) {
        if (json == null) {
            return;
        }
        List<Usuario> lista = Protocolo.GSON.fromJson(json, new TypeToken<List<Usuario>>() { }.getType());
        for (Usuario u : usuarios.values()) {
            u.online = false;
        }
        for (Usuario u : lista) {
            usuarios.put(u.nick, u);
        }
        atualizarLista();
    }

    private void adicionarAviso(String texto) {
        Aviso aviso = new Aviso(System.currentTimeMillis(), texto);
        avisos.add(aviso);
        JScrollBar barra = rolagem.getVerticalScrollBar();
        boolean noFim = barra.getValue() + barra.getVisibleAmount() >= barra.getMaximum() - 80;
        painel.adicionarAviso(texto);
        painel.revalidate();
        painel.repaint();
        if (noFim) {
            rolarParaFim();
        }
    }

    // ================================================================ telas

    private void abrirConversa(String id) {
        if (!SALA.equals(id) && !usuarios.containsKey(id)) {
            return;
        }
        if (!campo.getText().isEmpty()) {
            enviarDigitando(false);
        }
        conversaAtual = id;
        zerarNaoLidas(id);
        marcarLidas();
        reconstruir();
        atualizarLista();
        atualizarCabecalho();
        campo.requestFocusInWindow();
    }

    /** Recibos "lida" já enviados nesta sessão (o middleware também ignora repetidos). */
    private final Set<String> lidasEnviadas = new java.util.HashSet<>();

    /** Conversa aberta + janela em foco: as mensagens dos outros nela ficam lidas (✓✓ azul para eles). */
    private void marcarLidas() {
        if (!isActive()) {
            return;
        }
        List<String> ids = new ArrayList<>();
        for (MensagemChat m : mensagensDe(conversaAtual)) {
            if (!m.de.equals(eu.nick) && lidasEnviadas.add(m.id)) {
                ids.add(m.id);
            }
        }
        conexao.enviarRecibos(ids, MensagemChat.LIDA);
    }

    private void zerarNaoLidas(String conversa) {
        if (naoLidas.remove(conversa) != null) {
            atualizarLista();
            atualizarTitulo();
        }
    }

    /** Remonta a conversa aberta: mensagens ordenadas, separadores de dia e avisos no tempo certo. */
    private void reconstruir() {
        painel.limpar();
        List<MensagemChat> lista = mensagensDe(conversaAtual);
        int a = 0;
        LocalDate diaAnterior = null;
        MensagemChat anterior = null;
        for (MensagemChat m : lista) {
            while (a < avisos.size() && avisos.get(a).quando() <= chave(m)) {
                painel.adicionarAviso(avisos.get(a++).texto());
                anterior = null;
            }
            LocalDate dia = Tema.dia(chave(m));
            if (!dia.equals(diaAnterior)) {
                painel.adicionarData(Tema.rotuloDia(dia));
                diaAnterior = dia;
                anterior = null;
            }
            adicionarBalao(m, anterior);
            anterior = m;
        }
        while (a < avisos.size()) {
            painel.adicionarAviso(avisos.get(a++).texto());
        }
        painel.revalidate();
        painel.repaint();
        rolarParaFim();
    }

    private void adicionarBalao(MensagemChat m, MensagemChat anterior) {
        boolean continuacao = anterior != null && anterior.de.equals(m.de)
                && chave(m) - chave(anterior) < 5 * 60 * 1000;
        Usuario autor = usuarios.get(m.de);
        painel.adicionar(m, estados.getOrDefault(m.id, PainelMensagens.Estado.ENVIADA), SALA.equals(conversaAtual),
                continuacao, Tema.cor(autor == null ? null : autor.cor, Tema.VERDE_ESCURO));
    }

    private void rolarParaFim() {
        SwingUtilities.invokeLater(() -> {
            rolagem.validate();
            JScrollBar barra = rolagem.getVerticalScrollBar();
            barra.setValue(barra.getMaximum());
        });
    }

    private void atualizarLista() {
        String filtro = busca.getText().strip().toLowerCase(Locale.ROOT);
        Map<String, MensagemChat> ultimas = new HashMap<>();
        for (MensagemChat m : mensagens.values()) {
            String c = m.conversaPara(eu.nick);
            MensagemChat u = ultimas.get(c);
            if (u == null || chave(m) >= chave(u)) {
                ultimas.put(c, m);
            }
        }
        List<ListaConversas.Item> itens = new ArrayList<>();
        ListaConversas.Item sala = item(SALA, "Sala geral", null, null, false, ultimas.get(SALA));
        long online = usuarios.values().stream().filter(u -> u.online).count();
        if (sala.previa.isEmpty()) {
            sala.previa = online + " participante(s) online";
        }
        List<ListaConversas.Item> privadas = new ArrayList<>();
        for (Usuario u : usuarios.values()) {
            if (!u.nick.equals(eu.nick)) {
                privadas.add(item(u.nick, u.nick, u.avatar, u.cor, u.online, ultimas.get(u.nick)));
            }
        }
        privadas.sort(Comparator.comparingLong((ListaConversas.Item i) -> -i.hora)
                .thenComparing(i -> !i.online).thenComparing(i -> i.titulo.toLowerCase(Locale.ROOT)));
        if (filtro.isEmpty() || "sala geral".contains(filtro)) {
            itens.add(sala);
        }
        for (ListaConversas.Item i : privadas) {
            if (filtro.isEmpty() || i.titulo.toLowerCase(Locale.ROOT).contains(filtro)) {
                itens.add(i);
            }
        }
        lista.definir(itens, conversaAtual);
    }

    private ListaConversas.Item item(String id, String titulo, String avatar, String cor, boolean online, MensagemChat ultima) {
        ListaConversas.Item i = new ListaConversas.Item();
        i.id = id;
        i.titulo = titulo;
        i.avatar = avatar;
        i.cor = Tema.cor(cor, Tema.VERDE);
        i.online = online;
        i.naoLidas = naoLidas.getOrDefault(id, 0);
        if (ultima != null) {
            String autor = ultima.de.equals(eu.nick) ? "Você: " : SALA.equals(id) ? ultima.de + ": " : "";
            String conteudo = ultima.texto == null || ultima.texto.isBlank() ? "🖼 Figurinha" : ultima.texto.replace('\n', ' ');
            i.previa = autor + conteudo;
            i.hora = chave(ultima);
        } else if (!SALA.equals(id)) {
            i.previa = online ? "online" : Tema.vistoPorUltimo(usuarios.get(id) == null ? 0 : usuarios.get(id).vistoEm);
        }
        Map<String, Long> dig = digitando.get(id);
        if (dig != null && !dig.isEmpty()) {
            i.digitando = true;
            i.digitandoTexto = SALA.equals(id) ? String.join(", ", dig.keySet()) + " digitando…" : "digitando…";
        }
        return i;
    }

    private void atualizarCabecalho() {
        Map<String, Long> dig = digitando.getOrDefault(conversaAtual, Map.of());
        if (SALA.equals(conversaAtual)) {
            lblTitulo.setText("Sala geral");
            List<String> online = usuarios.values().stream().filter(u -> u.online)
                    .map(u -> u.nick.equals(eu.nick) ? "você" : u.nick + " (" + rotuloCliente(u.cliente) + ")")
                    .collect(Collectors.toList());
            lblSubtitulo.setText(!dig.isEmpty() ? String.join(", ", dig.keySet()) + " digitando…"
                    : online.isEmpty() ? "ninguém online" : String.join(", ", online));
        } else {
            Usuario u = usuarios.get(conversaAtual);
            lblTitulo.setText(conversaAtual);
            lblSubtitulo.setText(!dig.isEmpty() ? "digitando…" : u != null && u.online
                    ? "online · cliente " + rotuloCliente(u.cliente) : Tema.vistoPorUltimo(u == null ? 0 : u.vistoEm));
        }
        lblSubtitulo.setForeground(dig.isEmpty() ? Tema.SECUNDARIO : new Color(0x1FA855));
        avatarCabecalho.repaint();
    }

    private static String rotuloCliente(String cliente) {
        return switch (cliente == null ? "" : cliente) {
            case "web" -> "Web";
            case "python" -> "Python";
            case "desktop" -> "Desktop";
            default -> "?";
        };
    }

    private void atualizarStatus() {
        switch (estadoConexao) {
            case CONECTADO -> {
                lblStatus.setText("● online · middleware " + servidor + ("A".equals(servidor) ? " (principal)" : " (reserva)"));
                lblStatus.setForeground(new Color(0x1FA855));
            }
            case DESCONECTADO, CONECTANDO -> {
                lblStatus.setText("● reconectando…");
                lblStatus.setForeground(new Color(0xD48806));
            }
            default -> {
                lblStatus.setText("● desconectado");
                lblStatus.setForeground(Tema.VERMELHO);
            }
        }
    }

    private void atualizarTitulo() {
        int total = naoLidas.values().stream().mapToInt(Integer::intValue).sum();
        setTitle((total > 0 ? "(" + total + ") " : "") + "Bate-papo SD — " + eu.nick);
    }

    private void mostrarBanner(String texto, Color cor) {
        banner.setVisible(texto != null);
        if (texto != null) {
            banner.setText(texto);
            banner.setBackground(cor);
        }
    }

    private void expirarDigitando() {
        long agora = System.currentTimeMillis();
        boolean mudou = false;
        for (Map<String, Long> m : digitando.values()) {
            mudou |= m.values().removeIf(expira -> expira < agora);
        }
        if (mudou) {
            atualizarLista();
            atualizarCabecalho();
        }
    }

    private static DocumentListener aoMudar(Runnable acao) {
        return new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                acao.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                acao.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                acao.run();
            }
        };
    }

    /** Avatar da conversa aberta no cabeçalho. */
    private final class AvatarCabecalho extends JComponent {
        AvatarCabecalho() {
            setPreferredSize(new Dimension(42, 44));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (!SALA.equals(conversaAtual)) {
                        Usuario u = usuarios.get(conversaAtual);
                        JOptionPane.showMessageDialog(TelaChat.this, conversaAtual + "\n"
                                + (u != null && u.online ? "online pelo cliente " + rotuloCliente(u.cliente)
                                : Tema.vistoPorUltimo(u == null ? 0 : u.vistoEm)), "Contato", JOptionPane.PLAIN_MESSAGE);
                    }
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g;
            if (SALA.equals(conversaAtual)) {
                Tema.desenharIconeGrupo(g2, 0, 2, 40);
            } else {
                Usuario u = usuarios.get(conversaAtual);
                Tema.desenharAvatar(g2, 0, 2, 40, u == null ? null : u.avatar, conversaAtual,
                        Tema.cor(u == null ? null : u.cor, Tema.VERDE));
            }
        }
    }
}
