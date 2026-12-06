import chat.comum.Configuracao;

import java.util.List;

/** Perfil da sessão e endereços lidos de config/chat.properties (ou -Dchat.*). */
public final class Util {
    public static String nickname = "";
    public static String cor = "#1f7aec";
    public static String avatar = "sinal-de-interrogacao.png";

    private Util() {
    }

    /** Middlewares do serviço desktop: principal primeiro, reserva depois. */
    public static List<String> middlewares() {
        // Compatibilidade: -Dchat.host=IP aponta A e B para o mesmo host (portas 6661/7661).
        String host = Configuracao.global().texto("host", null);
        if (host != null) {
            return List.of(host + ":6661", host + ":7661");
        }
        return Configuracao.global().lista("middleware.desktop", "127.0.0.1:6661,127.0.0.1:7661");
    }

    public static String webBase() {
        return Configuracao.global().texto("web.base", "http://127.0.0.1:8080").replaceAll("/+$", "");
    }
}
