package br.ufci.memoria.server;

import br.ufci.memoria.Logs;
import br.ufci.memoria.Main;
import br.ufci.memoria.gateway.WebGateway;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.io.File;
import java.net.URI;
import java.util.List;

/**
 * Painel de controle do servidor (middleware RMI), no mesmo espírito do painel do chat:
 * liga e desliga o serviço, mostra as salas abertas, a MATRIZ OFICIAL sorteada de cada sala
 * e o log em tempo real.
 * <p>
 * THREADS:
 *  - Toda mudança na tela acontece na Event Dispatch Thread (regra do Swing). O log chega de
 *    várias threads (chamadas RMI, callbacks, HTTP) e é repassado com SwingUtilities.invokeLater.
 *  - Ligar/desligar roda numa Virtual Thread, para a janela não congelar enquanto o RMI exporta
 *    o objeto, cria o Registry e sobe o HTTP.
 *  - A tabela de salas é atualizada por um javax.swing.Timer (1 s), que já dispara na EDT.
 */
public class FrmPainelServidor extends JFrame {

    private final JComboBox<String> cbIp = new JComboBox<>();
    private final JTextField txtPortaRegistry = new JTextField("1099", 5);
    private final JTextField txtPortaObjeto = new JTextField("1100", 5);
    private final JCheckBox chkGateway = new JCheckBox("Gateway web neste host", true);
    private final JTextField txtPortaHttp = new JTextField("8080", 5);
    private final JButton btnLigar = new JButton("Ligar servidor");
    private final JButton btnDesligar = new JButton("Desligar");
    private final JButton btnNavegador = new JButton("Abrir no navegador");
    private final JButton btnPastaLogs = new JButton("Pasta de logs");
    private final JLabel lblStatus = new JLabel("Servidor desligado");
    private final DefaultTableModel modeloSalas = new DefaultTableModel(
            new Object[]{"Sala", "Tema", "Jogadores (pontos)", "Status", "Pares"}, 0) {
        @Override public boolean isCellEditable(int r, int c) { return false; }
    };
    private final JTable tblSalas = new JTable(modeloSalas);
    private final JTextArea txtMatriz = new JTextArea(8, 26);
    private final JTextArea txtLog = new JTextArea(12, 80);

    private MemoryGameServer servidor;
    private WebGateway gateway;
    private List<String[]> ultimoResumo = List.of();

    public FrmPainelServidor() {
        super("Jogo da Memória — Painel do Servidor RMI");
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        montarTela();
        Logs.ouvir(linha -> SwingUtilities.invokeLater(() -> {
            txtLog.append(linha + "\n");
            txtLog.setCaretPosition(txtLog.getDocument().getLength());
        }));
        new Timer(1000, e -> atualizarSalas()).start();
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosed(java.awt.event.WindowEvent e) {
                desligar();
                System.exit(0);
            }
        });
        pack();
        setLocationRelativeTo(null);
    }

    private void montarTela() {
        for (String ip : Main.allIps()) cbIp.addItem(ip);
        cbIp.addItem("127.0.0.1");
        cbIp.setEditable(true);
        cbIp.setSelectedItem(Main.detectIp());
        cbIp.setToolTipText("IP desta máquina que os outros hosts enxergam (rede local ou VPN)");

        JPanel config = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
        config.add(new JLabel("IP deste host:"));
        config.add(cbIp);
        config.add(new JLabel("Registry:"));
        config.add(txtPortaRegistry);
        config.add(new JLabel("Objeto:"));
        config.add(txtPortaObjeto);
        config.add(chkGateway);
        config.add(new JLabel("HTTP:"));
        config.add(txtPortaHttp);

        JPanel botoes = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
        botoes.add(btnLigar);
        botoes.add(btnDesligar);
        botoes.add(btnNavegador);
        botoes.add(btnPastaLogs);
        botoes.add(Box.createHorizontalStrut(16));
        lblStatus.setFont(lblStatus.getFont().deriveFont(Font.BOLD));
        botoes.add(lblStatus);
        btnDesligar.setEnabled(false);
        btnNavegador.setEnabled(false);

        JPanel topo = new JPanel(new GridLayout(2, 1));
        topo.add(config);
        topo.add(botoes);

        tblSalas.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        tblSalas.getSelectionModel().addListSelectionListener(e -> mostrarMatriz());
        txtMatriz.setEditable(false);
        txtMatriz.setFont(new Font(Font.MONOSPACED, Font.BOLD, 15));
        JPanel painelMatriz = new JPanel(new BorderLayout());
        painelMatriz.setBorder(BorderFactory.createTitledBorder("Matriz oficial da sala (* = par encontrado)"));
        painelMatriz.add(new JScrollPane(txtMatriz));
        JPanel painelSalas = new JPanel(new BorderLayout());
        painelSalas.setBorder(BorderFactory.createTitledBorder("Salas"));
        painelSalas.add(new JScrollPane(tblSalas));
        JSplitPane meio = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, painelSalas, painelMatriz);
        meio.setResizeWeight(.62);
        meio.setPreferredSize(new Dimension(980, 230));

        txtLog.setEditable(false);
        txtLog.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JPanel painelLog = new JPanel(new BorderLayout());
        painelLog.setBorder(BorderFactory.createTitledBorder("Log (também gravado em logs/servidor.log)"));
        painelLog.add(new JScrollPane(txtLog));

        JPanel conteudo = new JPanel(new BorderLayout(6, 6));
        conteudo.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        conteudo.add(topo, BorderLayout.NORTH);
        conteudo.add(meio, BorderLayout.CENTER);
        conteudo.add(painelLog, BorderLayout.SOUTH);
        setContentPane(conteudo);

        btnLigar.addActionListener(e -> Thread.ofVirtual().start(this::ligar));
        btnDesligar.addActionListener(e -> Thread.ofVirtual().start(this::desligar));
        btnNavegador.addActionListener(e -> abrir("http://localhost:" + txtPortaHttp.getText().trim()));
        btnPastaLogs.addActionListener(e -> {
            try {
                File pasta = new File("logs");
                pasta.mkdirs();
                Desktop.getDesktop().open(pasta);
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(this, "Não foi possível abrir a pasta: " + ex.getMessage());
            }
        });
    }

    private void ligar() {
        try {
            String ip = String.valueOf(cbIp.getSelectedItem()).trim();
            int portaRegistry = Integer.parseInt(txtPortaRegistry.getText().trim());
            int portaObjeto = Integer.parseInt(txtPortaObjeto.getText().trim());
            int portaPedida = Integer.parseInt(txtPortaHttp.getText().trim());
            int portaHttp = portaPedida;
            SwingUtilities.invokeLater(() -> { btnLigar.setEnabled(false); lblStatus.setText("Ligando..."); });
            Main.configurarRmi(ip);
            servidor = MemoryGameServer.start(portaRegistry, portaObjeto);
            if (chkGateway.isSelected()) {
                gateway = new WebGateway(ip, portaRegistry, Main.PORTA_CALLBACK);
                portaHttp = gateway.start(portaPedida);
                int usada = portaHttp;
                SwingUtilities.invokeLater(() -> txtPortaHttp.setText(String.valueOf(usada)));
            }
            String status = "No ar: rmi://" + ip + ":" + portaRegistry + "/" + MemoryGameServer.BINDING_NAME
                    + (gateway != null ? "   ·   http://" + ip + ":" + portaHttp : "");
            SwingUtilities.invokeLater(() -> {
                lblStatus.setText(status);
                lblStatus.setForeground(new Color(0, 128, 60));
                btnDesligar.setEnabled(true);
                btnNavegador.setEnabled(gateway != null);
                cbIp.setEnabled(false);
            });
        } catch (Exception ex) {
            Logs.erro("painel", "falha ao ligar o servidor", ex);
            desligar();
            SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(this,
                    "Não foi possível ligar o servidor:\n" + ex.getMessage()
                            + "\n\nVerifique se as portas estão livres (outra instância aberta?).",
                    "Erro", JOptionPane.ERROR_MESSAGE));
        }
    }

    private void desligar() {
        if (gateway != null) { gateway.stop(); gateway = null; }
        if (servidor != null) { servidor.stop(); servidor = null; }
        SwingUtilities.invokeLater(() -> {
            lblStatus.setText("Servidor desligado");
            lblStatus.setForeground(Color.DARK_GRAY);
            btnLigar.setEnabled(true);
            btnDesligar.setEnabled(false);
            btnNavegador.setEnabled(false);
            cbIp.setEnabled(true);
            modeloSalas.setRowCount(0);
            txtMatriz.setText("");
        });
    }

    private void atualizarSalas() {
        MemoryGameServer s = servidor;
        List<String[]> resumo = s == null ? List.of() : s.roomsSummary();
        String selecionada = tblSalas.getSelectedRow() >= 0 ? (String) modeloSalas.getValueAt(tblSalas.getSelectedRow(), 0) : null;
        ultimoResumo = resumo;
        modeloSalas.setRowCount(0);
        int linha = -1;
        for (String[] r : resumo) {
            modeloSalas.addRow(new Object[]{r[0], "zodiac".equals(r[1]) ? "Zodíaco" : "Pokémon", r[2], status(r[3]), r[4]});
            if (r[0].equals(selecionada)) linha = modeloSalas.getRowCount() - 1;
        }
        if (linha < 0 && !resumo.isEmpty()) linha = 0;
        if (linha >= 0) tblSalas.setRowSelectionInterval(linha, linha);
        mostrarMatriz();
        if (s != null) setTitle("Jogo da Memória — Painel do Servidor RMI  ·  " + s.playerCount() + " jogador(es) conectado(s)");
    }

    private void mostrarMatriz() {
        int i = tblSalas.getSelectedRow();
        txtMatriz.setText(i >= 0 && i < ultimoResumo.size() ? ultimoResumo.get(i)[5] : "");
    }

    private static String status(String s) {
        switch (s) {
            case "WAITING": return "aguardando";
            case "PLAYING": return "em jogo";
            case "FINISHED": return "encerrada";
            default: return s;
        }
    }

    private void abrir(String url) {
        try {
            Desktop.getDesktop().browse(new URI(url));
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "Abra no navegador: " + url);
        }
    }

    public static void abrirPainel() {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) { }
        SwingUtilities.invokeLater(() -> new FrmPainelServidor().setVisible(true));
    }
}
