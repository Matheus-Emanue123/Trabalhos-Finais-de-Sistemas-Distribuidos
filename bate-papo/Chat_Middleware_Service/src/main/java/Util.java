import chat.comum.Configuracao;
import chat.comum.Cripto;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Ciclo de vida centralizado do middleware. Console e painel apenas chamam estes métodos.
 *
 * <p>Configuração: {@code -Dchat.config=config/middleware-a.properties} (ou -b). O mesmo JAR
 * roda como principal (A) ou reserva (B); só muda o arquivo: nome, papel, portas, banco e par.</p>
 */
public final class Util {
    public static final List<String> SERVICOS = List.of("desktop", "web", "terceiros");

    private static Configuracao config;
    private static BancoDados banco;
    private static ColetorLogs coletor;
    private static final Map<String, ServicoChat> ATIVOS = new LinkedHashMap<>();

    private Util() {
    }

    public static synchronized void inicializar() throws IOException {
        if (config != null) {
            return;
        }
        config = Configuracao.global();
        Cripto.global(); // falha cedo se a chave AES não existir
        Eventos.registrar("Middleware " + nome() + " (" + papel() + ") iniciando; configuração: " + config.origem());
        banco = new BancoDados(config);
        try {
            banco.inicializar();
            Eventos.registrar("Banco conectado: " + banco.url());
        } catch (java.sql.SQLException e) {
            RegistroErros.servidor(RegistroErros.INTERNAL, null, null, "Util:inicializar", e);
            Eventos.registrar("ATENÇÃO: banco indisponível (" + e.getMessage() + "); novas tentativas a cada operação");
        }
        iniciarLogs();
        Replicacao.iniciar();
        Publicidade.iniciar();
        for (String servico : config.lista("servicos.autoiniciar", "desktop,web,terceiros")) {
            iniciar(servico);
        }
    }

    public static Configuracao config() {
        return config == null ? Configuracao.global() : config;
    }

    public static BancoDados banco() {
        return banco;
    }

    public static String nome() {
        return config().texto("middleware.nome", "A");
    }

    public static String papel() {
        return config().texto("middleware.papel", "principal");
    }

    public static String enderecoBind() {
        return config().texto("bindAddress", "0.0.0.0");
    }

    public static int porta(String servico) {
        int padrao = switch (servico) {
            case "desktop" -> 6661;
            case "web" -> 6663;
            case "terceiros" -> 6667;
            default -> throw new IllegalArgumentException("Serviço desconhecido: " + servico);
        };
        return config().inteiro("porta." + servico, padrao);
    }

    /** Liga o serviço de um tipo de cliente (desktop, web ou terceiros) em sua porta própria. */
    public static synchronized void iniciar(String servico) throws IOException {
        if (ATIVOS.containsKey(servico)) {
            return;
        }
        ServicoChat novo = new ServicoChat(servico, porta(servico));
        novo.iniciar();
        ATIVOS.put(servico, novo);
    }

    public static synchronized void parar(String servico) {
        ServicoChat servicoChat = ATIVOS.remove(servico);
        if (servicoChat != null) {
            servicoChat.parar();
        }
    }

    public static synchronized boolean ativo(String servico) {
        return ATIVOS.containsKey(servico);
    }

    public static synchronized int sessoes(String servico) {
        ServicoChat s = ATIVOS.get(servico);
        return s == null ? 0 : s.quantidadeSessoes();
    }

    // Compatibilidade com os nomes usados no painel/console anteriores.
    public static void iniciarDesktop() throws IOException { iniciar("desktop"); }
    public static void pararDesktop() { parar("desktop"); }
    public static void iniciarWeb() throws IOException { iniciar("web"); }
    public static void pararWeb() { parar("web"); }

    public static synchronized void iniciarLogs() throws IOException {
        if (coletor != null && coletor.ativo()) {
            return;
        }
        ColetorLogs novo = new ColetorLogs();
        novo.iniciar();
        coletor = novo;
    }

    public static synchronized boolean logsAtivos() {
        return coletor != null && coletor.ativo();
    }

    public static synchronized void encerrar() {
        for (String servico : List.copyOf(ATIVOS.keySet())) {
            parar(servico);
        }
        Publicidade.parar();
        Replicacao.parar();
        if (coletor != null) {
            coletor.parar();
        }
        coletor = null;
    }

    /** Resumo do estado, usado pelo comando "status" e pelo painel. */
    public static String status() {
        StringBuilder sb = new StringBuilder();
        sb.append("Middleware ").append(nome()).append(" (").append(papel()).append(")\n");
        sb.append("Banco: ").append(banco != null && banco.disponivel() ? "OK " : "INDISPONÍVEL ")
                .append(banco == null ? "" : banco.url()).append('\n');
        try {
            long[] e = banco.estatisticas();
            sb.append("  mensagens=").append(e[0]).append(" usuarios=").append(e[1]).append(" pendentes de replicação=").append(e[2]).append('\n');
        } catch (Exception ignorado) {
            sb.append("  (estatísticas indisponíveis: ").append(banco == null ? "" : banco.ultimoErro()).append(")\n");
        }
        sb.append("Par: ").append(config().texto("par.endereco", "(nenhum)"))
                .append(Replicacao.parVivo() ? " VIVO" : " SEM CONTATO")
                .append(Replicacao.linkSaidaAtivo() ? ", link de saída ativo" : ", link de saída inativo").append('\n');
        for (String s : SERVICOS) {
            sb.append("Serviço ").append(s).append(" (porta ").append(porta(s)).append("): ")
                    .append(ativo(s) ? "ATIVO, " + sessoes(s) + " sessões" : "parado").append('\n');
        }
        sb.append("Publicidade: ").append(Publicidade.ativa() ? "ativa" : "desligada")
                .append(Publicidade.lider() ? " (líder: emitindo)" : " (aguardando: par lidera)")
                .append(", último #").append(Publicidade.seq()).append('\n');
        sb.append("Coletor de logs: ").append(logsAtivos() ? "ativo" : "parado");
        return sb.toString();
    }
}
