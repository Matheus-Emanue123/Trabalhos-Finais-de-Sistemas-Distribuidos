import chat.comum.Configuracao;
import chat.comum.MensagemChat;
import chat.comum.Usuario;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * Repositório persistente no MySQL (substitui o antigo repositorio.txt).
 * Cada middleware aponta para o SEU banco (A → banco A, B → banco B) via db.url.
 *
 * <p>Idempotência: mensagens.id é o UUID gerado pelo cliente e é chave primária;
 * INSERT tratando só o erro 1062 (chave duplicada) faz com que reenvios após failover e replicações repetidas não
 * dupliquem registros. A tabela replicacao_pendente funciona como "outbox": a
 * mensagem e sua pendência são gravadas na mesma transação, então nada que foi
 * confirmado ao usuário deixa de ser replicado quando o par volta.</p>
 */
public final class BancoDados {
    private static final String[] ESQUEMA = {
            """
            CREATE TABLE IF NOT EXISTS usuarios (
                nickname       VARCHAR(24)  NOT NULL PRIMARY KEY,
                avatar         VARCHAR(64)  NOT NULL,
                cor            CHAR(7)      NOT NULL,
                ultimo_cliente VARCHAR(16)  NULL,
                criado_em      BIGINT       NOT NULL,
                visto_em       BIGINT       NOT NULL,
                senha_hash     VARCHAR(160) NULL
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci""",
            """
            CREATE TABLE IF NOT EXISTS mensagens (
                id              CHAR(36)     NOT NULL PRIMARY KEY,
                seq             BIGINT       NOT NULL AUTO_INCREMENT UNIQUE,
                remetente       VARCHAR(24)  NOT NULL,
                destinatario    VARCHAR(24)  NULL,
                tipo            VARCHAR(12)  NOT NULL,
                estilo          VARCHAR(8)   NOT NULL,
                texto           TEXT         NOT NULL,
                figurinha       VARCHAR(64)  NULL,
                cliente         VARCHAR(16)  NOT NULL,
                servidor_origem CHAR(1)      NOT NULL,
                enviado_em      BIGINT       NOT NULL,
                criado_em       BIGINT       NOT NULL,
                gravado_em      TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
                INDEX idx_destinatario_criado (destinatario, criado_em),
                INDEX idx_criado (criado_em),
                CONSTRAINT fk_mensagem_remetente FOREIGN KEY (remetente) REFERENCES usuarios (nickname)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci""",
            """
            CREATE TABLE IF NOT EXISTS replicacao_pendente (
                mensagem_id CHAR(36) NOT NULL PRIMARY KEY,
                criado_em   BIGINT   NOT NULL,
                tentativas  INT      NOT NULL DEFAULT 0,
                CONSTRAINT fk_pendente_mensagem FOREIGN KEY (mensagem_id) REFERENCES mensagens (id) ON DELETE CASCADE
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci""",
            // Sem FK para mensagens: o recibo replicado pode chegar ao par antes da própria mensagem.
            """
            CREATE TABLE IF NOT EXISTS recibos (
                mensagem_id CHAR(36)    NOT NULL,
                nickname    VARCHAR(24) NOT NULL,
                entregue_em BIGINT      NOT NULL,
                lida_em     BIGINT      NULL,
                replicar    TINYINT(1)  NOT NULL DEFAULT 0,
                PRIMARY KEY (mensagem_id, nickname),
                INDEX idx_recibos_replicar (replicar)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci"""
    };

    /**
     * Recibo de um destinatário: quando a mensagem chegou ao aparelho dele (entregue) e quando
     * ele a viu (lida, null se ainda não). Serializado no canal de replicação.
     */
    public record Recibo(String id, String nick, long entregueEm, Long lidaEm) {
    }

    private static final String COLUNAS = "id, remetente, destinatario, tipo, estilo, texto, figurinha, cliente, servidor_origem, enviado_em, criado_em";

    private final String url;
    private final String usuario;
    private final String senha;
    private final ArrayBlockingQueue<Connection> livres = new ArrayBlockingQueue<>(16);
    private volatile boolean falhaSimulada;
    private volatile boolean disponivel;
    private volatile String ultimoErro = "";

    public BancoDados(Configuracao config) {
        this.url = config.texto("db.url", "jdbc:mysql://127.0.0.1:3306/chat_sd");
        this.usuario = config.texto("db.usuario", "chat");
        this.senha = config.texto("db.senha", "chat");
        DriverManager.setLoginTimeout(3);
    }

    /** Cria as tabelas, se necessário. Falha aqui não impede o boot: o painel mostra o erro. */
    public void inicializar() throws SQLException {
        Connection c = obter();
        try (Statement st = c.createStatement()) {
            for (String ddl : ESQUEMA) {
                st.execute(ddl);
            }
            try {
                // Migração de bancos criados antes da autenticação por senha.
                st.execute("ALTER TABLE usuarios ADD COLUMN senha_hash VARCHAR(160) NULL");
            } catch (SQLException jaExiste) {
                if (jaExiste.getErrorCode() != 1060) { // 1060 = coluna duplicada
                    throw jaExiste;
                }
            }
            devolver(c);
        } catch (SQLException e) {
            descartar(c, e);
            throw e;
        }
    }

    public String url() {
        return url.replaceAll("\\?.*$", "");
    }

    public boolean disponivel() {
        return disponivel && !falhaSimulada;
    }

    public String ultimoErro() {
        return ultimoErro;
    }

    public void simularFalha(boolean falhar) {
        falhaSimulada = falhar;
    }

    /**
     * Grava a mensagem (e a pendência de replicação, se pedida) numa única transação.
     * @return true se inseriu; false se o UUID já existia (duplicata ignorada).
     */
    public boolean inserirMensagem(MensagemChat m, Usuario remetente, boolean pendenteReplicacao) throws SQLException {
        Connection c = obter();
        try {
            c.setAutoCommit(false);
            garantirUsuario(c, remetente == null ? new Usuario(m.de, null, null).normalizado() : remetente, m.cliente, m.criadoEm);
            int inseridas;
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO mensagens (" + COLUNAS + ") VALUES (?,?,?,?,?,?,?,?,?,?,?)")) {
                ps.setString(1, m.id);
                ps.setString(2, m.de);
                ps.setString(3, m.paraSalaGeral() ? null : m.para);
                ps.setString(4, m.tipo);
                ps.setString(5, m.estilo);
                ps.setString(6, m.texto == null ? "" : m.texto);
                ps.setString(7, m.figurinha);
                ps.setString(8, m.cliente);
                ps.setString(9, m.servidor);
                ps.setLong(10, m.enviadoEm);
                ps.setLong(11, m.criadoEm);
                inseridas = ps.executeUpdate();
            } catch (java.sql.SQLIntegrityConstraintViolationException e) {
                // Só a duplicata da chave primária é idempotência; outros erros (ex.: FK) sobem.
                // (INSERT IGNORE esconderia todos; ON DUPLICATE KEY conta "found rows" no Connector/J.)
                if (e.getErrorCode() != 1062) {
                    throw e;
                }
                inseridas = 0;
            }
            if (inseridas == 1 && pendenteReplicacao) {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO replicacao_pendente (mensagem_id, criado_em) VALUES (?, ?) ON DUPLICATE KEY UPDATE mensagem_id = mensagem_id")) {
                    ps.setString(1, m.id);
                    ps.setLong(2, System.currentTimeMillis());
                    ps.executeUpdate();
                }
            }
            c.commit();
            c.setAutoCommit(true);
            devolver(c);
            return inseridas == 1;
        } catch (SQLException e) {
            try {
                c.rollback();
            } catch (SQLException ignorado) {
                // A conexão será descartada.
            }
            descartar(c, e);
            throw e;
        }
    }

    private void garantirUsuario(Connection c, Usuario u, String cliente, long agora) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO usuarios (nickname, avatar, cor, ultimo_cliente, criado_em, visto_em) VALUES (?,?,?,?,?,?)
                ON DUPLICATE KEY UPDATE visto_em = GREATEST(visto_em, VALUES(visto_em))""")) {
            ps.setString(1, u.nick);
            ps.setString(2, u.avatar);
            ps.setString(3, u.cor);
            ps.setString(4, cliente);
            ps.setLong(5, agora);
            ps.setLong(6, agora);
            ps.executeUpdate();
        }
    }

    /**
     * Cadastro/atualização do perfil ao entrar (avatar e cor podem mudar a cada login).
     * {@code criadoEm} converge para o menor valor conhecido (A e B trocam o cadastro pela replicação).
     */
    public void salvarUsuario(Usuario u, String cliente, long vistoEm, long criadoEm) throws SQLException {
        executar(c -> {
            try (PreparedStatement ps = c.prepareStatement("""
                    INSERT INTO usuarios (nickname, avatar, cor, ultimo_cliente, criado_em, visto_em) VALUES (?,?,?,?,?,?)
                    ON DUPLICATE KEY UPDATE avatar = VALUES(avatar), cor = VALUES(cor),
                        ultimo_cliente = VALUES(ultimo_cliente), visto_em = GREATEST(visto_em, VALUES(visto_em)),
                        criado_em = LEAST(criado_em, VALUES(criado_em))""")) {
                ps.setString(1, u.nick);
                ps.setString(2, u.avatar);
                ps.setString(3, u.cor);
                ps.setString(4, cliente);
                ps.setLong(5, criadoEm);
                ps.setLong(6, vistoEm);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void marcarVisto(String nick, long quando) throws SQLException {
        executar(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE usuarios SET visto_em = GREATEST(visto_em, ?) WHERE nickname = ?")) {
                ps.setLong(1, quando);
                ps.setString(2, nick);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public List<Usuario> usuarios() throws SQLException {
        return executar(c -> {
            List<Usuario> lista = new ArrayList<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT nickname, avatar, cor, ultimo_cliente, visto_em, criado_em FROM usuarios ORDER BY nickname")) {
                while (rs.next()) {
                    Usuario u = new Usuario(rs.getString(1), rs.getString(2), rs.getString(3));
                    u.cliente = rs.getString(4);
                    u.vistoEm = rs.getLong(5);
                    u.criadoEm = rs.getLong(6);
                    lista.add(u);
                }
            }
            return lista;
        });
    }

    /** Últimas {@code limite} mensagens visíveis para o usuário (sala geral + privadas dele), em ordem cronológica. */
    public List<MensagemChat> historico(String nick, int limite) throws SQLException {
        return executar(c -> {
            List<MensagemChat> lista = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT " + COLUNAS + " FROM mensagens "
                    + "WHERE destinatario IS NULL OR destinatario = ? OR remetente = ? "
                    + "ORDER BY criado_em DESC, id DESC LIMIT ?")) {
                ps.setString(1, nick);
                ps.setString(2, nick);
                ps.setInt(3, limite);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        lista.add(ler(rs));
                    }
                }
            }
            Collections.reverse(lista);
            return lista;
        });
    }

    public MensagemChat buscar(String id) throws SQLException {
        return executar(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT " + COLUNAS + " FROM mensagens WHERE id = ?")) {
                ps.setString(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? ler(rs) : null;
                }
            }
        });
    }

    public boolean pendente(String id) throws SQLException {
        return executar(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM replicacao_pendente WHERE mensagem_id = ?")) {
                ps.setString(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next();
                }
            }
        });
    }

    /** Mensagens ainda não confirmadas pelo middleware par, mais antigas primeiro. */
    public List<MensagemChat> pendentesReplicacao(int limite) throws SQLException {
        return executar(c -> {
            List<MensagemChat> lista = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT m.id, m.remetente, m.destinatario, m.tipo, m.estilo, m.texto, "
                    + "m.figurinha, m.cliente, m.servidor_origem, m.enviado_em, m.criado_em FROM replicacao_pendente p "
                    + "JOIN mensagens m ON m.id = p.mensagem_id ORDER BY m.criado_em, m.id LIMIT ?")) {
                ps.setInt(1, limite);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        lista.add(ler(rs));
                    }
                }
            }
            return lista;
        });
    }

    /** Contabiliza um reenvio da pendência ao par (coluna tentativas). */
    public void contarTentativa(String id) throws SQLException {
        executar(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE replicacao_pendente SET tentativas = tentativas + 1 WHERE mensagem_id = ?")) {
                ps.setString(1, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** Hash da senha do usuário (a busca segue a collation: "ana" encontra "Ana"); null se não houver. */
    public String senhaHash(String nick) throws SQLException {
        return executar(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT senha_hash FROM usuarios WHERE nickname = ?")) {
                ps.setString(1, nick);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getString(1) : null;
                }
            }
        });
    }

    /** Define o hash; com {@code somenteSeVazio} não sobrescreve uma senha já cadastrada (replicação). */
    public void definirSenha(String nick, String hash, boolean somenteSeVazio) throws SQLException {
        executar(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE usuarios SET senha_hash = ? WHERE nickname = ?"
                    + (somenteSeVazio ? " AND senha_hash IS NULL" : ""))) {
                ps.setString(1, hash);
                ps.setString(2, nick);
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** nickname → hash, para sincronizar o par quando o link de replicação (re)abre. */
    public java.util.Map<String, String> senhas() throws SQLException {
        return executar(c -> {
            java.util.Map<String, String> mapa = new java.util.HashMap<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT nickname, senha_hash FROM usuarios WHERE senha_hash IS NOT NULL")) {
                while (rs.next()) {
                    mapa.put(rs.getString(1), rs.getString(2));
                }
            }
            return mapa;
        });
    }

    public void removerPendente(String id) throws SQLException {
        executar(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM replicacao_pendente WHERE mensagem_id = ?")) {
                ps.setString(1, id);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public Usuario usuario(String nick) throws SQLException {
        return executar(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT nickname, avatar, cor, ultimo_cliente, visto_em, criado_em FROM usuarios WHERE nickname = ?")) {
                ps.setString(1, nick);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return null;
                    }
                    Usuario u = new Usuario(rs.getString(1), rs.getString(2), rs.getString(3));
                    u.cliente = rs.getString(4);
                    u.vistoEm = rs.getLong(5);
                    u.criadoEm = rs.getLong(6);
                    return u;
                }
            }
        });
    }

    // ------------------------------------------------------------------ recibos (✓✓ cinza / azul)

    private static String marcadores(int n) {
        return String.join(",", Collections.nCopies(n, "?"));
    }

    /**
     * Das {@code ids}, as mensagens que {@code nick} pode confirmar: visíveis para ele e enviadas por outro.
     * Só vêm id, de, para e criadoEm (o necessário para calcular o estado).
     */
    public List<MensagemChat> confirmaveisPor(String nick, List<String> ids) throws SQLException {
        if (ids.isEmpty()) {
            return List.of();
        }
        return executar(c -> {
            List<MensagemChat> lista = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT id, remetente, destinatario, criado_em FROM mensagens WHERE id IN ("
                    + marcadores(ids.size()) + ") AND remetente <> ? AND (destinatario IS NULL OR destinatario = ?)")) {
                int i = 1;
                for (String id : ids) {
                    ps.setString(i++, id);
                }
                ps.setString(i++, nick);
                ps.setString(i, nick);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        lista.add(resumo(rs));
                    }
                }
            }
            return lista;
        });
    }

    /** id, de, para e criadoEm das mensagens existentes entre {@code ids}. */
    public List<MensagemChat> resumos(java.util.Collection<String> ids) throws SQLException {
        if (ids.isEmpty()) {
            return List.of();
        }
        return executar(c -> {
            List<MensagemChat> lista = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT id, remetente, destinatario, criado_em FROM mensagens WHERE id IN ("
                    + marcadores(ids.size()) + ")")) {
                int i = 1;
                for (String id : ids) {
                    ps.setString(i++, id);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        lista.add(resumo(rs));
                    }
                }
            }
            return lista;
        });
    }

    private static MensagemChat resumo(ResultSet rs) throws SQLException {
        MensagemChat m = new MensagemChat();
        m.id = rs.getString(1);
        m.de = rs.getString(2);
        String destinatario = rs.getString(3);
        m.para = destinatario == null ? MensagemChat.SALA_GERAL : destinatario;
        m.criadoEm = rs.getLong(4);
        return m;
    }

    /**
     * Mescla recibos (o mais antigo de cada data vence; "lida" nunca volta a "não lida").
     * {@code replicar} marca as linhas para o drenador enviar ao par.
     * @return ids cujo estado mudou para algum destinatário (novo "entregue" ou novo "lida").
     */
    public java.util.Set<String> mesclarRecibos(List<Recibo> recibos, boolean replicar) throws SQLException {
        if (recibos.isEmpty()) {
            return java.util.Set.of();
        }
        Connection c = obter();
        try {
            c.setAutoCommit(false);
            java.util.Map<String, Boolean> lidosAntes = new java.util.HashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT mensagem_id, nickname, lida_em IS NOT NULL FROM recibos WHERE (mensagem_id, nickname) IN ("
                    + String.join(",", Collections.nCopies(recibos.size(), "(?,?)")) + ")")) {
                int i = 1;
                for (Recibo r : recibos) {
                    ps.setString(i++, r.id());
                    ps.setString(i++, r.nick());
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        lidosAntes.put(rs.getString(1) + "|" + rs.getString(2).toLowerCase(), rs.getBoolean(3));
                    }
                }
            }
            java.util.Set<String> mudaram = new java.util.LinkedHashSet<>();
            try (PreparedStatement ps = c.prepareStatement("""
                    INSERT INTO recibos (mensagem_id, nickname, entregue_em, lida_em, replicar) VALUES (?,?,?,?,?)
                    ON DUPLICATE KEY UPDATE entregue_em = LEAST(entregue_em, VALUES(entregue_em)),
                        lida_em = COALESCE(LEAST(lida_em, VALUES(lida_em)), lida_em, VALUES(lida_em)),
                        replicar = GREATEST(replicar, VALUES(replicar))""")) {
                for (Recibo r : recibos) {
                    Boolean lidoAntes = lidosAntes.get(r.id() + "|" + r.nick().toLowerCase());
                    boolean muda = lidoAntes == null || (!lidoAntes && r.lidaEm() != null);
                    if (!muda) {
                        continue; // nada novo: não reescreve nem replica de novo
                    }
                    mudaram.add(r.id());
                    ps.setString(1, r.id());
                    ps.setString(2, r.nick());
                    ps.setLong(3, r.entregueEm());
                    if (r.lidaEm() == null) {
                        ps.setNull(4, java.sql.Types.BIGINT);
                    } else {
                        ps.setLong(4, r.lidaEm());
                    }
                    ps.setInt(5, replicar ? 1 : 0);
                    ps.addBatch();
                }
                if (!mudaram.isEmpty()) {
                    ps.executeBatch();
                }
            }
            c.commit();
            c.setAutoCommit(true);
            devolver(c);
            return mudaram;
        } catch (SQLException e) {
            try {
                c.rollback();
            } catch (SQLException ignorado) {
                // A conexão será descartada.
            }
            descartar(c, e);
            throw e;
        }
    }

    /** Recibos ainda não confirmados pelo par. */
    public List<Recibo> recibosPendentes(int limite) throws SQLException {
        return executar(c -> {
            List<Recibo> lista = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT mensagem_id, nickname, entregue_em, lida_em FROM recibos WHERE replicar = 1 LIMIT ?")) {
                ps.setInt(1, limite);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long lida = rs.getLong(4);
                        lista.add(new Recibo(rs.getString(1), rs.getString(2), rs.getLong(3), rs.wasNull() ? null : lida));
                    }
                }
            }
            return lista;
        });
    }

    /** O par gravou estes recibos: limpa a marca, salvo se a linha mudou depois do envio (ex.: virou lida). */
    public void recibosReplicados(List<Recibo> recibos) throws SQLException {
        if (recibos.isEmpty()) {
            return;
        }
        executar(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE recibos SET replicar = 0 WHERE mensagem_id = ? AND nickname = ? "
                    + "AND entregue_em = ? AND lida_em <=> ?")) {
                for (Recibo r : recibos) {
                    ps.setString(1, r.id());
                    ps.setString(2, r.nick());
                    ps.setLong(3, r.entregueEm());
                    if (r.lidaEm() == null) {
                        ps.setNull(4, java.sql.Types.BIGINT);
                    } else {
                        ps.setLong(4, r.lidaEm());
                    }
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return null;
        });
    }

    /**
     * Estado de cada mensagem do ponto de vista do remetente (regra do WhatsApp):
     * <ul>
     *     <li>privada: "entregue" quando o destinatário recebeu; "lida" quando ele abriu a conversa;</li>
     *     <li>sala geral: "entregue"/"lida" só quando TODOS os membros (usuários cadastrados até o
     *     envio, exceto o remetente) entregaram/leram;</li>
     *     <li>caso contrário, "enviada" (✓: gravada no servidor).</li>
     * </ul>
     */
    public java.util.Map<String, String> estados(List<MensagemChat> mensagens) throws SQLException {
        java.util.Map<String, String> estados = new java.util.HashMap<>();
        if (mensagens.isEmpty()) {
            return estados;
        }
        return executar(c -> {
            java.util.Map<String, Long> cadastro = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            boolean temSala = mensagens.stream().anyMatch(MensagemChat::paraSalaGeral);
            if (temSala) {
                try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT nickname, criado_em FROM usuarios")) {
                    while (rs.next()) {
                        cadastro.put(rs.getString(1), rs.getLong(2));
                    }
                }
            }
            // id → (nick → lida?)
            java.util.Map<String, java.util.Map<String, Boolean>> recibos = new java.util.HashMap<>();
            for (int inicio = 0; inicio < mensagens.size(); inicio += 500) {
                List<MensagemChat> lote = mensagens.subList(inicio, Math.min(mensagens.size(), inicio + 500));
                try (PreparedStatement ps = c.prepareStatement("SELECT mensagem_id, nickname, lida_em IS NOT NULL FROM recibos WHERE mensagem_id IN ("
                        + marcadores(lote.size()) + ")")) {
                    int i = 1;
                    for (MensagemChat m : lote) {
                        ps.setString(i++, m.id);
                    }
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            recibos.computeIfAbsent(rs.getString(1), k -> new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER))
                                    .put(rs.getString(2), rs.getBoolean(3));
                        }
                    }
                }
            }
            for (MensagemChat m : mensagens) {
                List<String> membros = new ArrayList<>();
                if (m.paraSalaGeral()) {
                    cadastro.forEach((nick, criado) -> {
                        if (!nick.equalsIgnoreCase(m.de) && criado <= m.criadoEm) {
                            membros.add(nick);
                        }
                    });
                } else {
                    membros.add(m.para);
                }
                java.util.Map<String, Boolean> daMensagem = recibos.getOrDefault(m.id, java.util.Map.of());
                boolean todosEntregues = !membros.isEmpty();
                boolean todosLeram = !membros.isEmpty();
                for (String membro : membros) {
                    Boolean lida = daMensagem.get(membro);
                    todosEntregues &= lida != null;
                    todosLeram &= Boolean.TRUE.equals(lida);
                }
                estados.put(m.id, todosLeram ? MensagemChat.LIDA : todosEntregues ? MensagemChat.ENTREGUE : MensagemChat.ENVIADA);
            }
            return estados;
        });
    }

    /** Contagens para o painel: [mensagens, usuarios, pendentes]. */
    public long[] estatisticas() throws SQLException {
        return executar(c -> {
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT (SELECT COUNT(*) FROM mensagens), (SELECT COUNT(*) FROM usuarios), "
                         + "(SELECT COUNT(*) FROM replicacao_pendente)")) {
                rs.next();
                return new long[]{rs.getLong(1), rs.getLong(2), rs.getLong(3)};
            }
        });
    }

    private static MensagemChat ler(ResultSet rs) throws SQLException {
        MensagemChat m = new MensagemChat();
        m.id = rs.getString(1);
        m.de = rs.getString(2);
        String destinatario = rs.getString(3);
        m.para = destinatario == null ? MensagemChat.SALA_GERAL : destinatario;
        m.tipo = rs.getString(4);
        m.estilo = rs.getString(5);
        m.texto = rs.getString(6);
        m.figurinha = rs.getString(7);
        m.cliente = rs.getString(8);
        m.servidor = rs.getString(9);
        m.enviadoEm = rs.getLong(10);
        m.criadoEm = rs.getLong(11);
        return m;
    }

    @FunctionalInterface
    private interface Operacao<T> {
        T executar(Connection c) throws SQLException;
    }

    private <T> T executar(Operacao<T> operacao) throws SQLException {
        Connection c = obter();
        try {
            T resultado = operacao.executar(c);
            devolver(c);
            return resultado;
        } catch (SQLException e) {
            descartar(c, e);
            throw e;
        }
    }

    /** Pool mínimo: reaproveita conexões válidas e abre novas sob demanda. */
    private Connection obter() throws SQLException {
        if (falhaSimulada) {
            disponivel = false;
            ultimoErro = "Falha de banco simulada pelo operador";
            throw new SQLException(ultimoErro);
        }
        Connection c;
        while ((c = livres.poll()) != null) {
            if (c.isValid(1)) {
                return c;
            }
            fechar(c);
        }
        try {
            c = DriverManager.getConnection(url, usuario, senha);
            disponivel = true;
            return c;
        } catch (SQLException e) {
            disponivel = false;
            ultimoErro = e.getMessage();
            throw e;
        }
    }

    private void devolver(Connection c) {
        disponivel = true;
        if (!livres.offer(c)) {
            fechar(c);
        }
    }

    private void descartar(Connection c, SQLException e) {
        ultimoErro = e.getMessage();
        // Erros de comunicação (SQLState 08xxx) indicam banco fora do ar.
        if (e.getSQLState() != null && e.getSQLState().startsWith("08")) {
            disponivel = false;
        }
        fechar(c);
    }

    private static void fechar(Connection c) {
        try {
            c.close();
        } catch (SQLException ignorado) {
            // Conexão já inválida.
        }
    }
}
