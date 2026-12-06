package chat.comum;

import java.util.Objects;
import java.util.UUID;

/**
 * Mensagem de bate-papo, serializada/desserializada pelo Gson nos campos JSON:
 * <pre>
 * {"id":"uuid","de":"Ana","para":"*","tipo":"texto","texto":"oi","estilo":"fala",
 *  "figurinha":null,"cliente":"desktop","servidor":"A","enviadoEm":1733..., "criadoEm":1733...}
 * </pre>
 * O {@code id} é gerado pelo cliente (UUID v4) e é a chave primária nos dois bancos:
 * reenvios após failover e a replicação A↔B tornam-se idempotentes.
 */
public final class MensagemChat {
    public static final String SALA_GERAL = "*";

    /** Estados de entrega (regra do WhatsApp), do ponto de vista do remetente. */
    public static final String ENVIADA = "enviada";
    public static final String ENTREGUE = "entregue";
    public static final String LIDA = "lida";

    public String id;
    public String de;
    /** "*" para a sala geral ou o nickname do destinatário (conversa privada). */
    public String para;
    /** "texto" ou "figurinha". */
    public String tipo;
    public String texto;
    /** "fala", "grita" ou "xinga", herdados do chat original. */
    public String estilo;
    public String figurinha;
    /** Tipo do cliente que originou: desktop, web ou python. */
    public String cliente;
    /** Middleware que recebeu a mensagem do cliente (A ou B). */
    public String servidor;
    /** Relógio do cliente, só informativo. */
    public long enviadoEm;
    /** Relógio do middleware que persistiu primeiro; define a ordem exibida. */
    public long criadoEm;
    /**
     * Só nas mensagens do próprio usuário vindas no histórico do welcome: "enviada" (✓),
     * "entregue" (✓✓ cinza) ou "lida" (✓✓ azul). Calculado a partir da tabela recibos; não é gravado.
     */
    public String estado;

    /** Ordem dos estados: pendente(0) &lt; enviada(1) &lt; entregue(2) &lt; lida(3). Nunca regridem. */
    public static int ordemEstado(String estado) {
        if (estado == null) {
            return 0;
        }
        return switch (estado) {
            case ENVIADA -> 1;
            case ENTREGUE -> 2;
            case LIDA -> 3;
            default -> 0;
        };
    }

    public static MensagemChat nova(String de, String para, String texto, String estilo, String figurinha, String cliente) {
        MensagemChat m = new MensagemChat();
        m.id = UUID.randomUUID().toString();
        m.de = de;
        m.para = para == null || para.isBlank() ? SALA_GERAL : para;
        m.figurinha = figurinha;
        m.tipo = figurinha != null && (texto == null || texto.isBlank()) ? "figurinha" : "texto";
        m.texto = texto == null ? "" : texto;
        m.estilo = estilo == null ? "fala" : estilo;
        m.cliente = cliente;
        m.enviadoEm = System.currentTimeMillis();
        return m;
    }

    public boolean paraSalaGeral() {
        return para == null || SALA_GERAL.equals(para);
    }

    /** Identificador da conversa do ponto de vista de {@code eu}: "*" ou o outro participante. */
    public String conversaPara(String eu) {
        if (paraSalaGeral()) {
            return SALA_GERAL;
        }
        return Objects.equals(de, eu) ? para : de;
    }

    /** Verdadeiro se {@code nick} pode ver a mensagem (sala geral ou participante da privada). */
    public boolean visivelPara(String nick) {
        return paraSalaGeral() || Objects.equals(de, nick) || Objects.equals(para, nick);
    }
}
