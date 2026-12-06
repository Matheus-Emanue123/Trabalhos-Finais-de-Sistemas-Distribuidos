import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.List;
import java.util.Objects;

/** Lista lateral de conversas: avatar, nome, prévia da última mensagem, hora e não lidas. */
public final class ListaConversas extends JList<ListaConversas.Item> {
    /** Uma conversa: a sala geral ("*") ou uma conversa privada com outro usuário. */
    public static final class Item {
        public String id;
        public String titulo;
        public String avatar;
        public Color cor;
        public boolean online;
        public String previa = "";
        public long hora;
        public int naoLidas;
        public boolean digitando;
        public String digitandoTexto = "digitando…";

        @Override
        public boolean equals(Object o) {
            return o instanceof Item i && Objects.equals(i.id, id);
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(id);
        }
    }

    private final DefaultListModel<Item> modelo = new DefaultListModel<>();

    public ListaConversas() {
        setModel(modelo);
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        setCellRenderer(new Renderizador());
        setFixedCellHeight(72);
        setBackground(Tema.BRANCO);
    }

    /** Substitui os itens preservando a seleção atual. */
    public void definir(List<Item> itens, String selecionado) {
        modelo.clear();
        int indice = -1;
        for (int i = 0; i < itens.size(); i++) {
            modelo.addElement(itens.get(i));
            if (itens.get(i).id.equals(selecionado)) {
                indice = i;
            }
        }
        if (indice >= 0) {
            setSelectedIndex(indice);
        }
    }

    private static final class Renderizador extends JComponent implements ListCellRenderer<Item> {
        private Item item;
        private boolean selecionado;

        Renderizador() {
            setPreferredSize(new Dimension(300, 72));
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends Item> lista, Item valor, int indice, boolean sel, boolean foco) {
            this.item = valor;
            this.selecionado = sel;
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            Tema.suavizar(g2);
            g2.setColor(selecionado ? Tema.SELECAO : Tema.BRANCO);
            g2.fillRect(0, 0, getWidth(), getHeight());
            if ("*".equals(item.id)) {
                Tema.desenharIconeGrupo(g2, 14, 12, 48);
            } else {
                Tema.desenharAvatar(g2, 14, 12, 48, item.avatar, item.titulo, item.cor);
                if (item.online) {
                    g2.setColor(Color.WHITE);
                    g2.fillOval(48, 46, 15, 15);
                    g2.setColor(new Color(0x25D366));
                    g2.fillOval(50, 48, 11, 11);
                }
            }
            int x = 76;
            int direita = getWidth() - 14;
            g2.setColor(Tema.DIVISOR);
            g2.drawLine(x, getHeight() - 1, getWidth(), getHeight() - 1);

            g2.setFont(Tema.fonte(Font.PLAIN, 12));
            FontMetrics fmHora = g2.getFontMetrics();
            String hora = Tema.horaLista(item.hora);
            g2.setColor(item.naoLidas > 0 ? new Color(0x1FA855) : Tema.SECUNDARIO);
            g2.drawString(hora, direita - fmHora.stringWidth(hora), 30);

            g2.setFont(Tema.fonte(Font.PLAIN, 16));
            g2.setColor(Tema.TEXTO);
            g2.drawString(cortar(g2, item.titulo, direita - fmHora.stringWidth(hora) - x - 8), x, 31);

            int larguraBadge = 0;
            if (item.naoLidas > 0) {
                String n = item.naoLidas > 99 ? "99+" : String.valueOf(item.naoLidas);
                g2.setFont(Tema.fonte(Font.BOLD, 12));
                FontMetrics fm = g2.getFontMetrics();
                larguraBadge = Math.max(20, fm.stringWidth(n) + 12);
                g2.setColor(new Color(0x25D366));
                g2.fillRoundRect(direita - larguraBadge, 41, larguraBadge, 20, 20, 20);
                g2.setColor(Color.WHITE);
                g2.drawString(n, direita - larguraBadge + (larguraBadge - fm.stringWidth(n)) / 2, 56);
            }
            g2.setFont(Tema.fonte(Font.PLAIN, 14));
            String previa = item.digitando ? item.digitandoTexto : item.previa;
            g2.setColor(item.digitando ? new Color(0x1FA855) : Tema.SECUNDARIO);
            g2.drawString(cortar(g2, previa, direita - larguraBadge - x - 8), x, 56);
            g2.dispose();
        }

        private static String cortar(Graphics2D g, String texto, int largura) {
            if (texto == null) {
                return "";
            }
            FontMetrics fm = g.getFontMetrics();
            if (fm.stringWidth(texto) <= largura) {
                return texto;
            }
            String t = texto;
            while (t.length() > 1 && fm.stringWidth(t + "…") > largura) {
                t = t.substring(0, t.length() - 1);
            }
            return t + "…";
        }
    }
}
