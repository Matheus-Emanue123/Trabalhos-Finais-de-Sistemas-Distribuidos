package chat.comum;

import com.google.gson.JsonObject;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Conexão persistente de um cliente com o middleware, com failover automático.
 *
 * <p>O cliente conhece a lista ordenada de middlewares (principal A primeiro, reserva B
 * depois). A cada (re)conexão percorre a lista a partir do principal: se A não aceitar
 * a conexão inicial, conecta em B; se a conexão cair durante a execução (EOF, erro de
 * socket ou ausência de "pong" por 15 s), reinicia a busca sem intervenção do usuário.</p>
 *
 * <p>Mensagens enviadas ficam em {@code pendentes} até o "ack" do middleware (que só
 * chega depois do INSERT no banco). Confirmadas mas ainda não replicadas no banco do par
 * (ack com {@code replicado=false}) passam para {@code naoReplicadas} até chegar
 * {@code replicated}. Após reconectar, as duas filas são reenviadas com o mesmo UUID; o
 * banco descarta duplicatas pela chave primária. Assim, uma mensagem confirmada que só
 * existia no banco de A quando A caiu é regravada em B pelo próprio cliente.</p>
 *
 * <p>Erros definitivos (validação, senha incorreta) não são repetidos: o ack traz
 * {@code definitivo=true}; um {@code error} com código de autenticação encerra a conexão.</p>
 */
public final class ConexaoChat implements Closeable {
    public enum Estado { CONECTANDO, CONECTADO, DESCONECTADO, ENCERRADO }

    public interface Ouvinte {
        /** Pacote recebido do middleware (welcome, message, ack, presence...). */
        void aoReceber(JsonObject pacote);

        /** Mudança de estado: servidor é "A"/"B" quando conectado; endereco é host:porta. */
        void aoMudarEstado(Estado estado, String servidor, String endereco, String detalhe);
    }

    @FunctionalInterface
    public interface MudancaEstado {
        void aoMudarEstado(Estado estado, String servidor, String endereco, String detalhe);
    }

    /** Atalho para criar a conexão com duas lambdas (pacotes e estado). */
    public ConexaoChat(List<String> enderecos, Cripto cripto, Supplier<JsonObject> hello,
                       java.util.function.Consumer<JsonObject> aoReceber, MudancaEstado aoMudar) {
        this(enderecos, cripto, hello, new Ouvinte() {
            @Override
            public void aoReceber(JsonObject pacote) {
                aoReceber.accept(pacote);
            }

            @Override
            public void aoMudarEstado(Estado estado, String servidor, String endereco, String detalhe) {
                aoMudar.aoMudarEstado(estado, servidor, endereco, detalhe);
            }
        });
    }

    private static final int TIMEOUT_CONEXAO_MS = 2500;
    private static final int TIMEOUT_LEITURA_MS = 15000;
    private static final int INTERVALO_PING_MS = 5000;

    private final List<String> enderecos;
    private final Cripto cripto;
    private final Supplier<JsonObject> hello;
    private final Ouvinte ouvinte;
    private static final int MAXIMO_NAO_REPLICADAS = 5000;
    private static final java.util.Set<String> ERROS_FATAIS = java.util.Set.of("senha-incorreta", "senha-curta", "nick-invalido", "muitas-tentativas");

    private final Map<String, JsonObject> pendentes = new LinkedHashMap<>();
    private final java.util.Set<String> replicadasAntes = new java.util.HashSet<>();
    /** Gravadas só no banco do middleware conectado: reenviadas no failover até virar ✓✓. */
    private final Map<String, JsonObject> naoReplicadas = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, JsonObject> mais) {
            return size() > MAXIMO_NAO_REPLICADAS;
        }
    };
    private volatile CanalSeguro atual;
    private volatile String servidorAtual;
    private volatile boolean fechado;
    private Thread laco;
    private Thread batimento;

    public ConexaoChat(List<String> enderecos, Cripto cripto, Supplier<JsonObject> hello, Ouvinte ouvinte) {
        if (enderecos.isEmpty()) {
            throw new IllegalArgumentException("Nenhum middleware configurado");
        }
        this.enderecos = List.copyOf(enderecos);
        this.cripto = cripto;
        this.hello = hello;
        this.ouvinte = ouvinte;
    }

    public synchronized void iniciar() {
        if (laco != null) {
            return;
        }
        // Virtual Threads: a leitura passa quase todo o tempo bloqueada no socket.
        laco = Thread.ofVirtual().name("conexao-middleware").start(this::executar);
        batimento = Thread.ofVirtual().name("ping-middleware").start(this::pingar);
    }

    public boolean conectado() {
        return atual != null;
    }

    public String servidorAtual() {
        return servidorAtual;
    }

    public List<String> enderecos() {
        return enderecos;
    }

    /** Envia um pacote qualquer; retorna false se não houver conexão no momento. */
    public boolean enviar(JsonObject pacote) {
        CanalSeguro canal = atual;
        if (canal == null) {
            return false;
        }
        try {
            canal.enviar(pacote);
            return true;
        } catch (IOException e) {
            canal.close(); // O laço de leitura detecta e inicia o failover.
            return false;
        }
    }

    /** Envia uma mensagem garantindo reenvio até o ack (entrega pelo menos uma vez + dedup no banco). */
    public void enviarMensagem(MensagemChat mensagem) {
        JsonObject pacote = Protocolo.pacote("send");
        pacote.add("msg", Protocolo.json(mensagem));
        synchronized (pendentes) {
            pendentes.put(mensagem.id, pacote);
        }
        enviar(pacote);
    }

    /** Recibos ainda não enviados (sem conexão): id → "entregue"/"lida"; saem logo após o próximo welcome. */
    private final Map<String, String> recibosPendentes = new LinkedHashMap<>();
    private static final int LOTE_RECIBOS = 500;

    /**
     * Recibo do destinatário ("entregue" ou "lida") para mensagens de outros usuários.
     * Sem conexão, fica guardado e é enviado ao reconectar (o middleware ignora repetições).
     */
    public void enviarRecibos(java.util.Collection<String> ids, String estado) {
        if (ids.isEmpty() || !(MensagemChat.ENTREGUE.equals(estado) || MensagemChat.LIDA.equals(estado))) {
            return;
        }
        List<String> lista = new ArrayList<>(ids);
        for (int i = 0; i < lista.size(); i += LOTE_RECIBOS) {
            List<String> lote = lista.subList(i, Math.min(lista.size(), i + LOTE_RECIBOS));
            if (!enviar(pacoteRecibo(lote, estado))) {
                synchronized (recibosPendentes) {
                    for (String id : lote) {
                        if (MensagemChat.ordemEstado(estado) > MensagemChat.ordemEstado(recibosPendentes.get(id))) {
                            recibosPendentes.put(id, estado);
                        }
                    }
                }
            }
        }
    }

    private static JsonObject pacoteRecibo(List<String> ids, String estado) {
        JsonObject p = Protocolo.pacote("receipt");
        com.google.gson.JsonArray array = new com.google.gson.JsonArray();
        ids.forEach(array::add);
        p.add("ids", array);
        p.addProperty("estado", estado);
        return p;
    }

    public int quantidadePendentes() {
        synchronized (pendentes) {
            return pendentes.size();
        }
    }

    private void executar() {
        while (!fechado) {
            for (String endereco : enderecos) {
                if (fechado) {
                    break;
                }
                boolean estavaConectado = conectarEAtender(endereco);
                if (estavaConectado) {
                    // Após uma queda, recomeça pelo principal (primeiro da lista).
                    break;
                }
            }
            if (!fechado) {
                dormir(1500);
            }
        }
        ouvinte.aoMudarEstado(Estado.ENCERRADO, null, null, "Conexão encerrada pelo usuário");
    }

    private boolean conectarEAtender(String endereco) {
        ouvinte.aoMudarEstado(Estado.CONECTANDO, null, endereco, "Tentando " + endereco);
        boolean conectou = false;
        Socket socket = new Socket();
        try {
            socket.connect(endereco(endereco), TIMEOUT_CONEXAO_MS);
            socket.setSoTimeout(TIMEOUT_LEITURA_MS);
            CanalSeguro canal = new CanalSeguro(socket, cripto, Cripto.CANAL_CHAT, false);
            canal.enviar(hello.get());
            JsonObject boasVindas = canal.receber();
            if ("error".equals(Protocolo.op(boasVindas)) && ERROS_FATAIS.contains(Protocolo.texto(boasVindas, "codigo", ""))) {
                // Credenciais recusadas: tentar o reserva ou repetir não adianta.
                fechado = true;
                ouvinte.aoReceber(boasVindas);
                return false;
            }
            if (!"welcome".equals(Protocolo.op(boasVindas))) {
                throw new IOException("Resposta inesperada ao hello: " + Protocolo.texto(boasVindas, "texto", Protocolo.op(boasVindas)));
            }
            servidorAtual = Protocolo.texto(boasVindas, "servidor", "?");
            atual = canal;
            conectou = true;
            ouvinte.aoMudarEstado(Estado.CONECTADO, servidorAtual, endereco,
                    "Conectado ao middleware " + servidorAtual + " (" + endereco + ")");
            ouvinte.aoReceber(boasVindas);
            reenviarPendentes(canal);
            while (!fechado) {
                JsonObject pacote = canal.receber();
                registrarConfirmacao(pacote);
                ouvinte.aoReceber(pacote);
            }
        } catch (IOException | RuntimeException e) {
            if (!fechado && conectou) {
                ouvinte.aoMudarEstado(Estado.DESCONECTADO, servidorAtual, endereco,
                        "Conexão com o middleware " + servidorAtual + " perdida: " + e.getMessage());
            }
        } finally {
            atual = null;
            try {
                socket.close();
            } catch (IOException ignorado) {
                // Já encerrado.
            }
        }
        return conectou;
    }

    private void registrarConfirmacao(JsonObject pacote) {
        String op = Protocolo.op(pacote);
        String id = Protocolo.texto(pacote, "id", "");
        synchronized (pendentes) {
            if ("ack".equals(op)) {
                boolean ok = Protocolo.logico(pacote, "ok", false);
                if (ok || Protocolo.logico(pacote, "definitivo", false)) {
                    JsonObject enviado = pendentes.remove(id);
                    if (ok && !Protocolo.logico(pacote, "replicado", false) && enviado != null && !replicadasAntes.remove(id)) {
                        naoReplicadas.put(id, enviado);
                    } else {
                        naoReplicadas.remove(id);
                    }
                }
            } else if ("replicated".equals(op)) {
                if (naoReplicadas.remove(id) == null && pendentes.containsKey(id)) {
                    replicadasAntes.add(id); // "replicated" chegou antes do ack
                }
            }
        }
    }

    public int quantidadeNaoReplicadas() {
        synchronized (pendentes) {
            return naoReplicadas.size();
        }
    }

    private void reenviarPendentes(CanalSeguro canal) throws IOException {
        List<JsonObject> copia;
        synchronized (pendentes) {
            // Primeiro as não replicadas (mais antigas), depois as ainda sem ack.
            copia = new ArrayList<>(naoReplicadas.values());
            copia.addAll(pendentes.values());
        }
        for (JsonObject pacote : copia) {
            canal.enviar(pacote);
        }
        Map<String, List<String>> recibos = new java.util.HashMap<>();
        synchronized (recibosPendentes) {
            recibosPendentes.forEach((id, estado) -> recibos.computeIfAbsent(estado, k -> new ArrayList<>()).add(id));
            recibosPendentes.clear();
        }
        for (Map.Entry<String, List<String>> e : recibos.entrySet()) {
            List<String> ids = e.getValue();
            for (int i = 0; i < ids.size(); i += LOTE_RECIBOS) {
                canal.enviar(pacoteRecibo(ids.subList(i, Math.min(ids.size(), i + LOTE_RECIBOS)), e.getKey()));
            }
        }
    }

    private void pingar() {
        while (!fechado) {
            dormir(INTERVALO_PING_MS);
            CanalSeguro canal = atual;
            if (canal != null) {
                enviar(Protocolo.pacote("ping"));
            }
        }
    }

    private static InetSocketAddress endereco(String hostPorta) {
        int separador = hostPorta.lastIndexOf(':');
        if (separador < 0) {
            throw new IllegalArgumentException("Endereço sem porta: " + hostPorta);
        }
        return new InetSocketAddress(hostPorta.substring(0, separador), Integer.parseInt(hostPorta.substring(separador + 1)));
    }

    private static void dormir(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        fechado = true;
        CanalSeguro canal = atual;
        if (canal != null) {
            canal.close();
        }
        if (laco != null) {
            laco.interrupt();
        }
        if (batimento != null) {
            batimento.interrupt();
        }
    }
}
