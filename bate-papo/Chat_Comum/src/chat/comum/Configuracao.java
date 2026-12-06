package chat.comum;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Configuração em camadas, da menor para a maior prioridade:
 * <ol>
 *     <li>{@code /chat.properties} embutido no JAR/WAR pelo build;</li>
 *     <li>arquivo externo indicado por {@code -Dchat.config=...}
 *     (ou {@code config/chat.properties}, se existir no diretório atual);</li>
 *     <li>propriedades da JVM no formato {@code -Dchat.<chave>=valor}.</li>
 * </ol>
 * Assim o mesmo artefato roda no host A ou B só trocando o arquivo ou um -D.
 */
public final class Configuracao {
    private static volatile Configuracao global;
    private final Properties valores = new Properties();
    private final String origem;

    private Configuracao(String arquivoPadrao) {
        try (InputStream embutido = Configuracao.class.getResourceAsStream("/chat.properties")) {
            if (embutido != null) {
                try (Reader leitor = new java.io.InputStreamReader(embutido, StandardCharsets.UTF_8)) {
                    valores.load(leitor);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Configuração embutida inválida", e);
        }
        String externo = System.getProperty("chat.config", arquivoPadrao);
        String carregado = "embutida";
        if (externo != null && Files.isRegularFile(Path.of(externo))) {
            try (Reader leitor = Files.newBufferedReader(Path.of(externo), StandardCharsets.UTF_8)) {
                Properties arquivo = new Properties();
                arquivo.load(leitor);
                // "incluir" permite que middleware-a.properties reaproveite chat.properties
                // (chave, multicast) e sobrescreva apenas o que é específico do servidor.
                String incluir = arquivo.getProperty("incluir");
                if (incluir != null && !incluir.isBlank()) {
                    Path base = Path.of(externo).toAbsolutePath().getParent();
                    try (Reader incluido = Files.newBufferedReader(base.resolve(incluir.trim()), StandardCharsets.UTF_8)) {
                        valores.load(incluido);
                    }
                }
                valores.putAll(arquivo);
                carregado = Path.of(externo).toAbsolutePath().toString();
            } catch (IOException e) {
                throw new IllegalStateException("Não foi possível ler " + externo, e);
            }
        }
        origem = carregado;
    }

    /** Configuração do processo; o arquivo padrão é config/chat.properties. */
    public static Configuracao global() {
        Configuracao atual = global;
        if (atual == null) {
            synchronized (Configuracao.class) {
                if (global == null) {
                    global = new Configuracao("config/chat.properties");
                }
                atual = global;
            }
        }
        return atual;
    }

    public String origem() {
        return origem;
    }

    public String texto(String chave, String padrao) {
        String jvm = System.getProperty("chat." + chave);
        if (jvm != null && !jvm.isBlank()) {
            return jvm.trim();
        }
        String valor = valores.getProperty(chave);
        return valor == null || valor.isBlank() ? padrao : valor.trim();
    }

    public int inteiro(String chave, int padrao) {
        String valor = texto(chave, null);
        try {
            return valor == null ? padrao : Integer.parseInt(valor);
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Valor inteiro inválido para " + chave + ": " + valor, e);
        }
    }

    public boolean logico(String chave, boolean padrao) {
        String valor = texto(chave, null);
        return valor == null ? padrao : Boolean.parseBoolean(valor);
    }

    /** Lista separada por vírgulas, ignorando itens vazios. */
    public List<String> lista(String chave, String padrao) {
        List<String> itens = new ArrayList<>();
        String valor = texto(chave, padrao);
        if (valor != null) {
            for (String item : valor.split(",")) {
                if (!item.isBlank()) {
                    itens.add(item.trim());
                }
            }
        }
        return itens;
    }
}
