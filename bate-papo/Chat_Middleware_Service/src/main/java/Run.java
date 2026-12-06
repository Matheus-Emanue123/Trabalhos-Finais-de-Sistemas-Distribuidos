import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.GraphicsEnvironment;

public class Run {
    static MenuServidor menuServidor;

    public static void main(String[] args) throws Exception {
        relancarComConfiguracaoPadrao(args);
        try {
            Util.inicializar();
        } catch (java.io.IOException e) {
            RegistroErros.servidor(RegistroErros.INTERNAL, null, null, "Run:main", e);
            throw new IllegalStateException(e);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(Util::encerrar, "encerrar-servicos"));
        if (java.util.Arrays.asList(args).contains("--cli") || GraphicsEnvironment.isHeadless()) {
            ConsoleServidor.executar();
            return;
        }
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
            } catch (Exception ignorado) {
                // Mantém o padrão.
            }
            menuServidor = new MenuServidor();
        });
    }

    /**
     * {@code java -jar dist/middleware.jar} sem {@code -Dchat.config} (ex.: atalho antigo, duplo clique):
     * relança o processo como o run_standalone.sh faria — pasta do repositório como diretório de trabalho
     * e config/middleware-a.properties — em vez de subir com usuário/senha padrão do banco e caminhos errados.
     */
    private static void relancarComConfiguracaoPadrao(String[] args) throws Exception {
        if (System.getProperty("chat.config") != null) {
            return;
        }
        java.nio.file.Path jar = java.nio.file.Path.of(Run.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        java.nio.file.Path raiz = jar.getParent() == null ? null : jar.getParent().getParent();
        if (!jar.toString().endsWith(".jar") || raiz == null
                || !java.nio.file.Files.isRegularFile(raiz.resolve("config/middleware-a.properties"))) {
            return;
        }
        java.util.List<String> comando = new java.util.ArrayList<>(java.util.List.of(
                java.nio.file.Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Dchat.config=config/middleware-a.properties", "-jar", jar.toString()));
        comando.addAll(java.util.List.of(args));
        System.err.println("Sem -Dchat.config: usando " + raiz.resolve("config/middleware-a.properties"));
        System.exit(new ProcessBuilder(comando).directory(raiz.toFile()).inheritIO().start().waitFor());
    }
}
