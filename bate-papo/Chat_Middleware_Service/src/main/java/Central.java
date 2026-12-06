import chat.comum.MensagemChat;
import chat.comum.Protocolo;
import chat.comum.Usuario;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Núcleo do bate-papo: valida, persiste, confirma, distribui e manda replicar.
 *
 * <pre>
 * cliente --send--> SessaoCliente --> Central.receberDoCliente
 *     1. valida e carimba (remetente da sessão, servidor, criadoEm)
 *     2. INSERT no banco local + pendência de replicação (mesma transação)
 *     3. entrega "message" às sessões locais que podem ver a mensagem
 *     4. replica ao par (até 1,5 s, numa virtual thread: não bloqueia a leitura da sessão)
 *     5. "ack" ao remetente ("replicado": true/false); se atrasar, "replicated" chega depois
 * </pre>
 *
 * <p>Identidade: o nick é comparado como o MySQL compara (utf8mb4_unicode_ci: sem
 * diferenciar maiúsculas/acentos). Por isso o login e o destinatário são convertidos para a
 * grafia canônica cadastrada ("ana" → "Ana"), e todas as comparações em Java usam essa grafia.</p>
 */
public final class Central {
    private static final Set<SessaoCliente> SESSOES = ConcurrentHashMap.newKeySet();
    private static final Map<String, Usuario> CACHE_USUARIOS = new ConcurrentHashMap<>();
    private static volatile List<Usuario> presencaPar = List.of();
    private static volatile JsonObject publicidadeAtual;
    private static final Set<String> ESTILOS = Set.of("fala", "grita", "xinga");
    private static final int TAMANHO_MAXIMO_TEXTO = 2000;
    /** nick canônico → hash PBKDF2 (cache para autenticar mesmo com o banco momentaneamente fora). */
    private static final Map<String, String> HASHES = new ConcurrentHashMap<>();
    private static final java.text.Collator COLLATION = criarCollation();

    private static java.text.Collator criarCollation() {
        java.text.Collator c = java.text.Collator.getInstance(java.util.Locale.of("pt", "BR"));
        c.setStrength(java.text.Collator.PRIMARY); // ignora maiúsculas e acentos, como utf8mb4_unicode_ci
        return c;
    }

    record Login(String nick, String codigo, String erro) {
    }

    // ----------------------------------------------------------- autenticação

    /** Confere a senha do nick (ou cadastra no primeiro acesso) e devolve a grafia canônica. */
    static Login autenticar(String nick, String senha) {
        String canonico = nick;
        String hash;
        try {
            Usuario existente = Util.banco().usuario(nick);
            if (existente != null) {
                canonico = existente.nick;
            }
            hash = existente == null ? null : Util.banco().senhaHash(canonico);
        } catch (SQLException e) {
            String emMemoria = canonicoEmMemoria(nick);
            canonico = emMemoria == null ? nick : emMemoria;
            hash = HASHES.get(chave(canonico));
            if (hash == null) {
                // Sem banco e sem hash em cache não dá para saber se o nick já existe: recusar
                // (erro NÃO fatal: o cliente tenta o outro middleware). Nunca cadastrar às cegas.
                return new Login(null, "banco-indisponivel", "Banco indisponível para autenticar " + canonico);
            }
        }
        if (hash == null) {
            hash = HASHES.get(chave(canonico));
        }
        if (hash != null) {
            if (!Senhas.confere(senha, hash)) {
                return new Login(null, "senha-incorreta", "Senha incorreta para " + canonico);
            }
            HASHES.putIfAbsent(chave(canonico), hash);
            return new Login(canonico, null, null);
        }
        if (senha == null || senha.length() < Senhas.TAMANHO_MINIMO) {
            return new Login(null, "senha-curta", "Primeiro acesso de " + canonico + ": escolha uma senha de pelo menos "
                    + Senhas.TAMANHO_MINIMO + " caracteres");
        }
        String atual = HASHES.putIfAbsent(chave(canonico), Senhas.gerar(senha));
        if (atual != null && !Senhas.confere(senha, atual)) {
            return new Login(null, "senha-incorreta", "Senha incorreta para " + canonico);
        }
        Eventos.registrar("Novo usuário " + canonico + " cadastrado com senha");
        return new Login(canonico, null, null);
    }

    static String hashSenha(String nick) {
        return HASHES.get(chave(nick));
    }

    /** Hash vindo do par pela replicação: só é aceito se ainda não houver senha local. */
    static void senhaDoPar(String nick, String hash) {
        if (nick != null && hash != null && hash.startsWith("pbkdf2$")) {
            HASHES.putIfAbsent(chave(nick), hash);
        }
    }

    /** Chave do cache de senhas igual para "Ana", "ana" e "Âna" (mesma regra do MySQL). */
    private static String chave(String nick) {
        return java.util.HexFormat.of().formatHex(COLLATION.getCollationKey(nick).toByteArray());
    }

    private static String canonicoEmMemoria(String nick) {
        for (String conhecido : CACHE_USUARIOS.keySet()) {
            if (COLLATION.compare(conhecido, nick) == 0) {
                return conhecido;
            }
        }
        return null;
    }

    /** Grafia canônica de um destinatário; null se o usuário não existe. */
    private static String canonicoDestino(String nick) {
        String emMemoria = canonicoEmMemoria(nick);
        if (emMemoria != null) {
            return emMemoria;
        }
        try {
            Usuario u = Util.banco().usuario(nick);
            return u == null ? null : u.nick;
        } catch (SQLException e) {
            return nick; // banco fora: mantém como veio
        }
    }

    private Central() {
    }

    // ----------------------------------------------------------- sessões

    static JsonObject boasVindas(SessaoCliente sessao) {
        JsonObject welcome = Protocolo.pacote("welcome");
        welcome.addProperty("servidor", Util.nome());
        welcome.addProperty("papel", Util.papel());
        welcome.addProperty("voce", sessao.nick());
        List<MensagemChat> historico = List.of();
        try {
            long agora = System.currentTimeMillis();
            Util.banco().salvarUsuario(sessao.usuario(), sessao.cliente(), agora, agora);
            String hash = HASHES.get(chave(sessao.nick()));
            if (hash != null) {
                Util.banco().definirSenha(sessao.nick(), hash, true);
            }
            historico = Util.banco().historico(sessao.nick(), Util.config().inteiro("historico.limite", 500));
            // ✓ / ✓✓ cinza / ✓✓ azul das mensagens do próprio usuário, a partir dos recibos gravados.
            List<MensagemChat> minhas = historico.stream().filter(m -> m.de.equals(sessao.nick())).toList();
            Map<String, String> estados = Util.banco().estados(minhas);
            for (MensagemChat m : minhas) {
                m.estado = estados.getOrDefault(m.id, MensagemChat.ENVIADA);
            }
        } catch (SQLException e) {
            RegistroErros.servidor("internal", sessao.descricao(), sessao.ip(), "Central:boasVindas", e);
            welcome.addProperty("aviso", "Banco de dados indisponível: histórico não carregado");
        }
        CACHE_USUARIOS.put(sessao.nick(), copiaOffline(sessao.usuario()));
        welcome.add("historico", Protocolo.json(historico));
        welcome.add("usuarios", Protocolo.json(usuarios(sessao.usuario())));
        if (publicidadeAtual != null) {
            welcome.add("publicidade", publicidadeAtual);
        }
        return welcome;
    }

    static void entrou(SessaoCliente sessao) {
        SESSOES.add(sessao);
        Eventos.registrar("Entrou " + sessao.descricao() + " (cliente " + sessao.cliente() + ")");
        Replicacao.replicarUsuario(sessao.usuario(), sessao.cliente());
        presencaMudou();
    }

    static void saiu(SessaoCliente sessao) {
        if (!SESSOES.remove(sessao)) {
            return;
        }
        Eventos.registrar("Saiu " + sessao.descricao());
        long agora = System.currentTimeMillis();
        Usuario cache = CACHE_USUARIOS.get(sessao.nick());
        if (cache != null) {
            cache.vistoEm = agora;
        }
        try {
            Util.banco().marcarVisto(sessao.nick(), agora);
        } catch (SQLException e) {
            RegistroErros.servidor("internal", sessao.descricao(), sessao.ip(), "Central:saiu", e);
        }
        presencaMudou();
    }

    public static int quantidadeSessoes() {
        return SESSOES.size();
    }

    public static List<String> descricaoSessoes() {
        List<String> lista = new ArrayList<>();
        for (SessaoCliente s : SESSOES) {
            lista.add(s.descricao());
        }
        lista.sort(String::compareTo);
        return lista;
    }

    // ----------------------------------------------------------- mensagens

    static void receberDoCliente(SessaoCliente sessao, MensagemChat m) {
        String problema = validar(m);
        if (problema != null) {
            // Erro de validação é definitivo: o cliente não deve reenviar a mesma mensagem.
            sessao.enviar(ackErro(m == null ? null : m.id, problema, true));
            return;
        }
        // Carimbo do servidor: o remetente é SEMPRE o da sessão autenticada pelo hello.
        m.estado = null; // calculado pelos recibos, nunca aceito do cliente
        m.de = sessao.nick();
        m.cliente = sessao.cliente();
        m.servidor = Util.nome();
        m.criadoEm = System.currentTimeMillis();
        try {
            if (Util.banco().inserirMensagem(m, sessao.usuario(), true)) {
                Eventos.registrar("Gravada no banco " + Util.nome() + ": " + resumo(m));
                entregarLocal(m);
                // A espera pelo par (até 1,5 s) não pode travar a leitura desta sessão (pings, outras mensagens).
                MensagemChat gravada = m;
                Thread.ofVirtual().name("replicar-" + m.id.substring(0, 8)).start(() -> {
                    boolean replicada = Replicacao.replicarSincrono(gravada, sessao.usuario());
                    if (!replicada) {
                        // O repl-ack pode ter chegado logo após o timeout (e o "replicated" já ter saído):
                        // a outbox é a verdade.
                        try {
                            replicada = !Util.banco().pendente(gravada.id);
                        } catch (SQLException ignorado) {
                            // Mantém false: o cliente guarda a mensagem para reenviar no failover.
                        }
                    }
                    sessao.enviar(ackOk(gravada, replicada));
                });
                return;
            }
            // Reenvio após failover: já existe (aqui ou recebida por replicação).
            MensagemChat existente = Util.banco().buscar(m.id);
            if (existente != null && !existente.de.equalsIgnoreCase(sessao.nick())) {
                sessao.enviar(ackErro(m.id, "Identificador já usado por outra mensagem", true));
                return;
            }
            if (existente != null) {
                m = existente;
            }
            Eventos.registrar("Duplicata ignorada (id " + m.id.substring(0, 8) + ") de " + sessao.descricao());
            sessao.enviar(ackOk(m, !Util.banco().pendente(m.id)));
        } catch (SQLException e) {
            RegistroErros.servidor(sessao.servico(), sessao.descricao(), sessao.ip(), "Central:receberDoCliente", e);
            Eventos.registrar("FALHA ao gravar mensagem de " + sessao.nick() + ": " + e.getMessage());
            sessao.enviar(ackErro(m.id, "Banco de dados indisponível; a mensagem não foi gravada", false));
        }
    }

    private static JsonObject ackOk(MensagemChat m, boolean replicada) {
        JsonObject ack = Protocolo.pacote("ack");
        ack.addProperty("id", m.id);
        ack.addProperty("ok", true);
        ack.addProperty("criadoEm", m.criadoEm);
        ack.addProperty("servidor", m.servidor);
        ack.addProperty("replicado", replicada);
        return ack;
    }

    private static JsonObject ackErro(String id, String erro, boolean definitivo) {
        JsonObject ack = Protocolo.pacote("ack");
        ack.addProperty("id", id);
        ack.addProperty("ok", false);
        ack.addProperty("erro", erro);
        ack.addProperty("definitivo", definitivo);
        return ack;
    }

    /** Mensagem vinda do middleware par pela replicação. Retorna true se foi gravada (ou já existia). */
    static boolean receberDoPar(MensagemChat m, Usuario remetente) throws SQLException {
        if (remetente != null) {
            CACHE_USUARIOS.putIfAbsent(remetente.nick, copiaOffline(remetente));
        }
        boolean nova = Util.banco().inserirMensagem(m, remetente, false);
        if (nova) {
            Eventos.registrar("Réplica recebida do middleware " + m.servidor + " e gravada no banco " + Util.nome() + ": " + resumo(m));
            // Clientes conectados neste middleware também veem mensagens enviadas ao par.
            entregarLocal(m);
        }
        return true;
    }

    /** O par confirmou a gravação: remove a pendência e avisa o remetente (✓✓). */
    static void confirmadaPeloPar(MensagemChat m) {
        try {
            Util.banco().removerPendente(m.id);
        } catch (SQLException e) {
            RegistroErros.servidor("replicacao", null, null, "Central:confirmadaPeloPar", e);
            return;
        }
        JsonObject aviso = Protocolo.pacote("replicated");
        aviso.addProperty("id", m.id);
        for (SessaoCliente s : SESSOES) {
            if (m.de.equals(s.nick())) {
                s.enviar(aviso);
            }
        }
    }

    // ----------------------------------------------------------- recibos (✓✓ cinza / azul)

    private static final int MAXIMO_IDS_RECIBO = 500;

    /**
     * Recibo do destinatário: "entregue" (a mensagem chegou ao cliente dele) ou "lida" (ele está
     * com a conversa aberta e a janela em foco). Grava, replica ao par e avisa o remetente.
     */
    static void receberRecibos(SessaoCliente sessao, JsonObject pacote) {
        String estado = Protocolo.texto(pacote, "estado", "");
        if (!MensagemChat.ENTREGUE.equals(estado) && !MensagemChat.LIDA.equals(estado) || !pacote.has("ids")
                || !pacote.get("ids").isJsonArray()) {
            return;
        }
        java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
        for (com.google.gson.JsonElement e : pacote.getAsJsonArray("ids")) {
            if (ids.size() >= MAXIMO_IDS_RECIBO) {
                break;
            }
            if (e.isJsonPrimitive() && e.getAsString().matches("[0-9a-fA-F-]{36}")) {
                ids.add(e.getAsString());
            }
        }
        if (ids.isEmpty()) {
            return;
        }
        try {
            // Só vale para mensagens que o usuário pode ver e que não são dele.
            List<MensagemChat> alvos = Util.banco().confirmaveisPor(sessao.nick(), new ArrayList<>(ids));
            long agora = System.currentTimeMillis();
            Long lidaEm = MensagemChat.LIDA.equals(estado) ? agora : null;
            List<BancoDados.Recibo> recibos = new ArrayList<>();
            for (MensagemChat m : alvos) {
                recibos.add(new BancoDados.Recibo(m.id, sessao.nick(), agora, lidaEm));
            }
            Set<String> mudaram = Util.banco().mesclarRecibos(recibos, true);
            if (mudaram.isEmpty()) {
                return;
            }
            Replicacao.replicarRecibos(recibos.stream().filter(r -> mudaram.contains(r.id())).toList());
            avisarRemetentes(alvos.stream().filter(m -> mudaram.contains(m.id)).toList());
        } catch (SQLException e) {
            RegistroErros.servidor(sessao.servico(), sessao.descricao(), sessao.ip(), "Central:receberRecibos", e);
        }
    }

    /** Recibos gravados por clientes do par. Lança SQLException para o par manter a pendência. */
    static void recibosDoPar(List<BancoDados.Recibo> recibos) throws SQLException {
        Set<String> mudaram = Util.banco().mesclarRecibos(recibos, false);
        if (!mudaram.isEmpty()) {
            // Remetentes conectados AQUI também precisam ver os ✓✓ dados no outro middleware.
            avisarRemetentes(Util.banco().resumos(mudaram));
        }
    }

    /** Envia "receipt" às sessões dos remetentes cujas mensagens ficaram entregues ou lidas. */
    private static void avisarRemetentes(List<MensagemChat> mensagens) throws SQLException {
        if (mensagens.isEmpty()) {
            return;
        }
        Map<String, String> estados = Util.banco().estados(mensagens);
        for (MensagemChat m : mensagens) {
            String estado = estados.get(m.id);
            if (estado == null || MensagemChat.ENVIADA.equals(estado)) {
                continue; // sala geral ainda sem todos os membros: continua ✓
            }
            JsonObject aviso = Protocolo.pacote("receipt");
            aviso.addProperty("id", m.id);
            aviso.addProperty("estado", estado);
            for (SessaoCliente s : SESSOES) {
                if (m.de.equals(s.nick())) {
                    s.enviar(aviso);
                }
            }
        }
    }

    private static void entregarLocal(MensagemChat m) {
        JsonObject pacote = Protocolo.pacote("message");
        pacote.add("msg", Protocolo.json(m));
        for (SessaoCliente s : SESSOES) {
            if (m.visivelPara(s.nick())) {
                s.enviar(pacote);
            }
        }
    }

    private static String validar(MensagemChat m) {
        if (m == null || m.id == null) {
            return "Mensagem sem identificador";
        }
        try {
            UUID.fromString(m.id);
        } catch (IllegalArgumentException e) {
            return "Identificador deve ser um UUID";
        }
        if (m.para == null || m.para.isBlank()) {
            m.para = MensagemChat.SALA_GERAL;
        }
        if (!m.paraSalaGeral()) {
            String destino = Protocolo.validarNick(m.para) == null ? null : canonicoDestino(m.para);
            if (destino == null) {
                return "Destinatário desconhecido";
            }
            m.para = destino;
        }
        m.estilo = m.estilo == null ? "fala" : m.estilo.toLowerCase();
        if (!ESTILOS.contains(m.estilo)) {
            m.estilo = "fala";
        }
        if (m.figurinha != null && !m.figurinha.matches("[a-z0-9-]{1,40}")) {
            m.figurinha = null;
        }
        m.texto = m.texto == null ? "" : m.texto.strip();
        if (m.texto.length() > TAMANHO_MAXIMO_TEXTO) {
            return "Texto acima de " + TAMANHO_MAXIMO_TEXTO + " caracteres";
        }
        if (m.texto.isEmpty() && m.figurinha == null) {
            return "Mensagem vazia";
        }
        m.tipo = m.texto.isEmpty() ? "figurinha" : "texto";
        if (m.enviadoEm <= 0) {
            m.enviadoEm = System.currentTimeMillis();
        }
        return null;
    }

    private static String resumo(MensagemChat m) {
        String conteudo = m.texto == null || m.texto.isEmpty() ? "[figurinha " + m.figurinha + "]" : m.texto;
        if (conteudo.length() > 40) {
            conteudo = conteudo.substring(0, 40) + "…";
        }
        return m.de + " → " + (m.paraSalaGeral() ? "Sala geral" : m.para) + ": \"" + conteudo + "\" (id " + m.id.substring(0, 8) + ")";
    }

    // ----------------------------------------------------------- digitando

    static void digitando(SessaoCliente sessao, String para, boolean ativo) {
        JsonObject pacote = Protocolo.pacote("typing");
        pacote.addProperty("de", sessao.nick());
        pacote.addProperty("para", para);
        pacote.addProperty("ativo", ativo);
        entregarDigitando(pacote);
        Replicacao.encaminharDigitando(pacote);
    }

    static void entregarDigitando(JsonObject pacote) {
        String de = Protocolo.texto(pacote, "de", "");
        String para = Protocolo.texto(pacote, "para", MensagemChat.SALA_GERAL);
        for (SessaoCliente s : SESSOES) {
            boolean interessado = MensagemChat.SALA_GERAL.equals(para) ? !de.equals(s.nick()) : para.equals(s.nick());
            if (interessado) {
                s.enviar(pacote);
            }
        }
    }

    // ----------------------------------------------------------- presença

    /** Usuários online neste middleware (enviado ao par para presença global). */
    static List<Usuario> onlineLocal() {
        Map<String, Usuario> online = new TreeMap<>();
        for (SessaoCliente s : SESSOES) {
            Usuario u = s.usuario();
            if (u != null) {
                Usuario copia = copiaOffline(u);
                copia.online = true;
                copia.cliente = s.cliente();
                online.put(u.nick, copia);
            }
        }
        return new ArrayList<>(online.values());
    }

    static void presencaDoPar(List<Usuario> usuarios) {
        presencaPar = usuarios == null ? List.of() : List.copyOf(usuarios);
        for (Usuario u : presencaPar) {
            CACHE_USUARIOS.putIfAbsent(u.nick, copiaOffline(u));
        }
        difundirPresenca();
    }

    static void presencaMudou() {
        difundirPresenca();
        Replicacao.enviarPresenca(onlineLocal());
    }

    private static void difundirPresenca() {
        JsonObject pacote = Protocolo.pacote("presence");
        pacote.add("usuarios", Protocolo.json(usuarios(null)));
        for (SessaoCliente s : SESSOES) {
            s.enviar(pacote);
        }
    }

    /** Contatos conhecidos (banco + cache) com o estado online combinado deste middleware e do par. */
    static List<Usuario> usuarios(Usuario incluir) {
        Map<String, Usuario> todos = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        try {
            for (Usuario u : Util.banco().usuarios()) {
                CACHE_USUARIOS.put(u.nick, u);
            }
        } catch (SQLException e) {
            // Banco fora: usa o cache em memória para não esvaziar a lista de contatos.
        }
        for (Usuario u : CACHE_USUARIOS.values()) {
            todos.put(u.nick, copiaOffline(u));
        }
        if (incluir != null) {
            todos.put(incluir.nick, copiaOffline(incluir));
        }
        marcarOnline(todos, presencaPar);
        marcarOnline(todos, onlineLocal());
        return new ArrayList<>(todos.values());
    }

    private static void marcarOnline(Map<String, Usuario> todos, Collection<Usuario> online) {
        for (Usuario u : online) {
            Usuario copia = copiaOffline(u);
            copia.online = true;
            copia.cliente = u.cliente;
            todos.put(u.nick, copia);
        }
    }

    private static Usuario copiaOffline(Usuario u) {
        Usuario c = new Usuario(u.nick, u.avatar, u.cor).normalizado();
        c.cliente = u.cliente;
        c.vistoEm = u.vistoEm;
        return c;
    }

    // ----------------------------------------------------------- publicidade

    static void publicidade(JsonObject aviso) {
        publicidadeAtual = aviso;
    }

    static JsonObject publicidadeAtual() {
        return publicidadeAtual;
    }

    static JsonArray jsonUsuarios() {
        return Protocolo.json(usuarios(null)).getAsJsonArray();
    }
}
