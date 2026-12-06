import chat.comum.CanalSeguro;
import chat.comum.Cripto;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * Serviço TCP de atendimento de UM tipo de cliente (desktop, web ou terceiros/Python).
 * Os três usam o mesmo protocolo JSON + AES-GCM, mas cada um tem porta, listener e
 * executor próprios: desligar o serviço web não derruba desktop nem terceiros.
 * Virtual Threads: cada conexão passa a maior parte do tempo bloqueada em leitura.
 */
public final class ServicoChat {
    private final String nome;
    private final int porta;
    private ServerSocket servidor;
    private ExecutorService tarefas;
    private final Set<SessaoCliente> sessoes = ConcurrentHashMap.newKeySet();

    public ServicoChat(String nome, int porta) {
        this.nome = nome;
        this.porta = porta;
    }

    public String nome() {
        return nome;
    }

    public int porta() {
        return porta;
    }

    public int quantidadeSessoes() {
        return sessoes.size();
    }

    public synchronized void iniciar() throws IOException {
        if (servidor != null && !servidor.isClosed()) {
            return;
        }
        ServerSocket novo = new ServerSocket();
        try {
            novo.setReuseAddress(true);
            novo.bind(new InetSocketAddress(Util.enderecoBind(), porta));
        } catch (IOException e) {
            novo.close();
            throw e;
        }
        servidor = novo;
        tarefas = Executors.newVirtualThreadPerTaskExecutor();
        ExecutorService executor = tarefas;
        executor.submit(() -> aceitar(novo, executor));
        Eventos.registrar("Serviço " + nome + " ouvindo na porta " + porta);
    }

    private void aceitar(ServerSocket listener, ExecutorService executor) {
        while (!listener.isClosed()) {
            try {
                Socket socket = listener.accept();
                try {
                    executor.submit(() -> atender(socket));
                } catch (RejectedExecutionException e) {
                    socket.close();
                }
            } catch (IOException e) {
                if (!listener.isClosed()) {
                    RegistroErros.servidor(nome, null, null, "ServicoChat:aceitar", e);
                }
            }
        }
    }

    private void atender(Socket socket) {
        SessaoCliente sessao = null;
        try {
            socket.setSoTimeout(10000); // handshake; a sessão ajusta depois
            sessao = new SessaoCliente(nome, new CanalSeguro(socket, Cripto.global(), Cripto.CANAL_CHAT, true));
            sessoes.add(sessao);
            sessao.atender();
        } catch (SecurityException e) {
            // Handshake com chave errada, adulterado ou repetido (replay): conexão recusada.
            RegistroErros.servidor(nome, socket.toString(), socket.getInetAddress().getHostAddress(), "ServicoChat:handshake", e);
            Eventos.registrar("Handshake rejeitado de " + socket.getInetAddress().getHostAddress() + ": " + e.getMessage());
        } catch (IOException | RuntimeException e) {
            // RuntimeException também: no executor, uma exceção não tratada seria engolida pelo Future.
            RegistroErros.servidor(nome, socket.toString(), socket.getInetAddress().getHostAddress(), "ServicoChat:atender", e);
            if (e instanceof RuntimeException) {
                Eventos.registrar("Erro inesperado na sessão " + socket.getRemoteSocketAddress() + ": " + e);
            }
        } finally {
            if (sessao != null) {
                sessoes.remove(sessao);
            }
            try {
                socket.close();
            } catch (IOException ignorado) {
                // Já fechado.
            }
        }
    }

    public synchronized void parar() {
        try {
            if (servidor != null) {
                servidor.close();
            }
        } catch (IOException e) {
            RegistroErros.servidor(nome, null, null, "ServicoChat:parar", e);
        }
        if (tarefas != null) {
            tarefas.shutdownNow();
        }
        for (SessaoCliente sessao : sessoes) {
            sessao.fechar();
        }
        if (tarefas != null) {
            try {
                if (!tarefas.awaitTermination(5, TimeUnit.SECONDS)) {
                    RegistroErros.servidor(nome, null, null, "ServicoChat:parar", "Atendimentos não terminaram em 5 s");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        servidor = null;
        tarefas = null;
        Eventos.registrar("Serviço " + nome + " parado");
    }

    public synchronized boolean ativo() {
        return servidor != null && !servidor.isClosed();
    }
}
