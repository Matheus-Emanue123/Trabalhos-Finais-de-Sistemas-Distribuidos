package chat.comum;

/** Contato exibido na lista lateral; serializado como {"nick","avatar","cor","online","cliente","vistoEm","criadoEm"}. */
public final class Usuario {
    public String nick;
    public String avatar;
    public String cor;
    public boolean online;
    public String cliente;
    public long vistoEm;
    /** Cadastro no banco (epoch ms); define quem já era membro da sala geral quando uma mensagem foi enviada. */
    public long criadoEm;

    public Usuario() {
    }

    public Usuario(String nick, String avatar, String cor) {
        this.nick = nick;
        this.avatar = avatar;
        this.cor = cor;
    }

    public static final java.util.Set<String> AVATARES = java.util.Set.of(
            "homem.png", "menina.png", "sinal-de-interrogacao.png", "manIcon.png", "woman.png", "neutralIcon.png");
    public static final java.util.Set<String> CORES = java.util.Set.of(
            "#1f7aec", "#d93a3a", "#111b21", "#8e44ad", "#00a884", "#e67e22");

    /** Normaliza valores vindos da rede para o conjunto conhecido. */
    public Usuario normalizado() {
        Usuario u = new Usuario(nick, avatar != null && AVATARES.contains(avatar) ? avatar : "sinal-de-interrogacao.png",
                cor != null && cor.matches("#[0-9a-fA-F]{6}") ? cor : "#1f7aec");
        u.online = online;
        u.cliente = cliente;
        u.vistoEm = vistoEm;
        u.criadoEm = criadoEm;
        return u;
    }
}
