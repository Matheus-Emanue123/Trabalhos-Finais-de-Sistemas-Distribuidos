import javax.swing.SwingUtilities;
import javax.swing.ToolTipManager;
import javax.swing.UIManager;

/** Cliente desktop Java: abre a tela de login; a conexão começa ao entrar. */
public class Run {
    public static void main(String[] args) {
        System.setProperty("awt.useSystemAAFontSettings", "lcd");
        System.setProperty("swing.aatext", "true");
        SwingUtilities.invokeLater(() -> {
            configurarTema();
            new TelaLogin().setVisible(true);
        });
    }

    static void configurarTema() {
            try {
                UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
                UIManager.put("ScrollBar.width", 10);
                UIManager.put("PopupMenu.background", Tema.BRANCO);
                UIManager.put("MenuItem.background", Tema.BRANCO);
                UIManager.put("MenuItem.selectionBackground", Tema.CINZA_PAINEL);
                UIManager.put("MenuItem.font", Tema.fonte(java.awt.Font.PLAIN, 14));
                UIManager.put("TabbedPane.font", Tema.fonte(java.awt.Font.PLAIN, 13));
                UIManager.put("ToolTip.font", Tema.fonte(java.awt.Font.PLAIN, 12));
            } catch (Exception e) {
                // Mantém o tema padrão.
            }
            ToolTipManager.sharedInstance().setInitialDelay(300);
    }
}
