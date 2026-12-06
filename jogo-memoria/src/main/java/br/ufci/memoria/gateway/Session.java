package br.ufci.memoria.gateway;

import br.ufci.memoria.common.GameListener;
import br.ufci.memoria.common.GameState;
import br.ufci.memoria.common.RoomInfo;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.rmi.RemoteException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Uma aba do navegador conectada ao gateway.
 * <p>
 * Implementa {@link GameListener}: é o OBJETO REMOTO DE CALLBACK exportado pelo
 * gateway. Quando o servidor RMI chama {@code onState(...)}, convertemos o objeto
 * para JSON e o empurramos ao navegador por Server-Sent Events (SSE).
 */
class Session implements GameListener {

    final String sid;
    final String name;
    volatile String playerId;
    volatile String lastLobby = "[]";
    volatile String lastState = "null";
    volatile long lastSeen = System.currentTimeMillis();
    final List<Stream> streams = new CopyOnWriteArrayList<>();

    /**
     * Canal SSE de uma aba. O callback RMI (virtual thread da fila do jogador) e o keep-alive
     * (virtual thread da requisição HTTP) escrevem no mesmo stream: o ReentrantLock impede que
     * dois eventos se misturem, sem prender a virtual thread como faria um synchronized com I/O.
     */
    static final class Stream {
        private final OutputStream out;
        private final ReentrantLock lock = new ReentrantLock();

        Stream(OutputStream out) { this.out = out; }

        void write(byte[] data) throws IOException {
            lock.lock();
            try {
                out.write(data);
                out.flush();
            } finally {
                lock.unlock();
            }
        }

        void close() {
            try { out.close(); } catch (IOException ignored) { }
        }
    }

    Session(String sid, String name) {
        this.sid = sid;
        this.name = name;
    }

    // ------------------------------------------------ callbacks RMI (servidor -> gateway)

    @Override
    public void onLobby(List<RoomInfo> rooms) throws RemoteException {
        lastLobby = Json.rooms(rooms);
        push("lobby", lastLobby);
    }

    @Override
    public void onState(GameState state) throws RemoteException {
        lastState = Json.state(state);
        push("state", lastState);
    }

    @Override
    public void onNotice(String level, String message) throws RemoteException {
        push("notice", "{\"level\":" + Json.str(level) + ",\"message\":" + Json.str(message) + "}");
    }

    @Override
    public void ping() {
        // nada: se esta chamada chega, o servidor sabe que estamos vivos
    }

    // ------------------------------------------------ SSE (gateway -> navegador)

    void push(String event, String json) {
        byte[] data = ("event: " + event + "\ndata: " + json + "\n\n").getBytes(StandardCharsets.UTF_8);
        for (Stream out : streams) {
            try {
                out.write(data);
            } catch (IOException e) {
                streams.remove(out);
                out.close();
            }
        }
    }
}
