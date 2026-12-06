package br.ufci.memoria.server;

import br.ufci.memoria.common.GameException;
import br.ufci.memoria.common.GameListener;
import br.ufci.memoria.common.GameState;
import br.ufci.memoria.common.MemoryGameService;
import br.ufci.memoria.common.RoomInfo;

import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import br.ufci.memoria.Logs;

/**
 * MIDDLEWARE do jogo da memória: objeto remoto exportado via Java RMI.
 * <p>
 * Controla salas, a matriz sorteada, turnos, acertos/erros e o resultado, e
 * distribui as atualizações a todos os jogadores por callbacks RMI.
 * <p>
 * CONCORRÊNCIA: cada chamada RMI chega numa thread diferente (o RMI cria/reaproveita uma thread
 * por conexão), e o temporizador que desvira um par errado roda em outra. Todo acesso ao estado
 * oficial (salas, matriz, turno, placar) passa pelo {@link #lock}: um {@link ReentrantLock} em vez
 * de {@code synchronized} para não prender virtual threads (pinning) e para deixar explícito,
 * em cada método, onde começa e termina a região crítica. Ele é reentrante porque um método
 * protegido chama outros (ex.: createRoom -> leaveRoom -> broadcastLobby -> listRooms).
 * Os callbacks NÃO são feitos dentro do lock: só são enfileirados na fila de cada jogador.
 */
public class MemoryGameServer implements MemoryGameService {

    /** Tempo em que um par errado fica visível para todos antes de desvirar. */
    private static final long MISS_DELAY_MS = 1400;

    private final Map<String, ServerPlayer> players = new ConcurrentHashMap<>();
    private final Map<String, Room> rooms = new LinkedHashMap<>();
    /** Protege todo o estado oficial do jogo (ver javadoc da classe). */
    private final ReentrantLock lock = new ReentrantLock();

    /**
     * THREADS: Platform Threads, pool agendado de 2 (daemon).
     *  - Só faz duas tarefas curtas e periódicas: desvirar um par errado após 1,4 s e o heartbeat
     *    a cada 5 s. Um pool agendado pequeno é o recurso certo para "rodar daqui a X ms";
     *    o trabalho pesado (chamar o cliente) é repassado às virtual threads de cada jogador.
     */
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "game-scheduler");
        t.setDaemon(true);
        return t;
    });
    private Registry registry;
    private int registryPort;

    // ================================================================ bootstrap

    /** Exporta o objeto remoto e o registra no RMI Registry. */
    public static MemoryGameServer start(int registryPort, int objectPort) throws Exception {
        MemoryGameServer server = new MemoryGameServer();
        MemoryGameService stub = (MemoryGameService) UnicastRemoteObject.exportObject(server, objectPort);
        Registry registry;
        try {
            registry = LocateRegistry.createRegistry(registryPort);
        } catch (RemoteException e) {
            registry = LocateRegistry.getRegistry(registryPort);
        }
        registry.rebind(BINDING_NAME, stub);
        server.registry = registry;
        server.registryPort = registryPort;
        server.scheduler.scheduleAtFixedRate(server::heartbeat, 5, 5, TimeUnit.SECONDS);
        log("'" + BINDING_NAME + "' registrado no RMI Registry (porta " + registryPort
                + ", objeto na porta " + objectPort + ", host " + System.getProperty("java.rmi.server.hostname") + ")");
        return server;
    }

    /** Desliga o serviço: avisa os jogadores, tira o nome do Registry e desexporta o objeto remoto. */
    public void stop() {
        lock.lock();
        try {
            for (ServerPlayer p : players.values()) {
                send(p, l -> l.onNotice("warn", "O servidor foi desligado."));
                p.outbox.shutdown();
            }
            players.clear();
            rooms.clear();
        } finally {
            lock.unlock();
        }
        scheduler.shutdownNow();
        try { registry.unbind(BINDING_NAME); } catch (Exception ignored) { }
        try { UnicastRemoteObject.unexportObject(this, true); } catch (Exception ignored) { }
        try { UnicastRemoteObject.unexportObject(registry, true); } catch (Exception ignored) { }
        log("serviço desligado (porta " + registryPort + " liberada)");
    }

    /** Resumo das salas para o painel: id, tema, jogadores, status, pares, matriz. */
    public List<String[]> roomsSummary() {
        lock.lock();
        try {
            List<String[]> out = new ArrayList<>();
            for (Room r : rooms.values()) {
                StringBuilder names = new StringBuilder();
                for (ServerPlayer p : r.players) {
                    if (names.length() > 0) names.append(", ");
                    names.append(p.name).append(" (").append(p.score).append(")");
                }
                out.add(new String[]{r.id, r.theme, names.toString(), r.status, r.pairsFound + "/" + r.pairs, r.matrixText()});
            }
            return out;
        } finally {
            lock.unlock();
        }
    }

    public int playerCount() { return players.size(); }

    // ================================================================ API remota

    @Override
    public String register(String playerName, GameListener listener) {
        String name = sanitize(playerName);
        String id = UUID.randomUUID().toString();
        ServerPlayer p = new ServerPlayer(id, name, listener);
        players.put(id, p);
        log("jogador conectado: " + name + " (" + id.substring(0, 8) + ")");
        List<RoomInfo> list = listRooms();
        send(p, l -> l.onLobby(list));
        return id;
    }

    @Override
    public void unregister(String playerId) {
        lock.lock();
        try {
            ServerPlayer p = players.remove(playerId);
            if (p == null) return;
            p.alive = false;
            leaveRoom(p);
            p.outbox.shutdown();
            log("jogador desconectado: " + p.name);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public List<RoomInfo> listRooms() {
        lock.lock();
        try {
            List<RoomInfo> list = new ArrayList<>();
            for (Room r : rooms.values()) list.add(r.info());
            return list;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public String createRoom(String playerId, String theme, int pairs, int maxPlayers) throws GameException {
        lock.lock();
        try {
            ServerPlayer p = player(playerId);
            if (p.roomId != null) leaveRoom(p);
            String id = newRoomId();
            Room room = new Room(id, theme, pairs, maxPlayers, p);
            room.addPlayer(p);
            rooms.put(id, room);
            p.roomId = id;
            log(p.name + " criou a sala " + id + " (" + theme + ", " + pairs + " pares, até " + maxPlayers + " jogadores)");
            broadcastRoom(room);
            broadcastLobby();
            return id;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void joinRoom(String playerId, String roomId) throws GameException {
        lock.lock();
        try {
            ServerPlayer p = player(playerId);
            Room room = rooms.get(roomId);
            if (room == null) throw new GameException("Sala não encontrada.");
            if (roomId.equals(p.roomId)) { broadcastRoom(room); return; }
            if (p.roomId != null) leaveRoom(p);
            room.addPlayer(p);
            p.roomId = roomId;
            log(p.name + " entrou na sala " + roomId);
            notice(room, p, "info", p.name + " entrou na sala.");
            broadcastRoom(room);
            broadcastLobby();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void leaveRoom(String playerId) {
        lock.lock();
        try {
            ServerPlayer p = players.get(playerId);
            if (p != null) leaveRoom(p);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void startGame(String playerId) throws GameException {
        lock.lock();
        try {
            Room room = roomOf(player(playerId));
            room.start(playerId);
            log("partida iniciada na sala " + room.id);
            broadcastRoom(room);
            broadcastLobby();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void flipCard(String playerId, int row, int col) throws GameException {
        lock.lock();
        try {
            ServerPlayer p = player(playerId);
            Room room = roomOf(p);
            boolean miss = room.flip(playerId, row, col);
            log("[sala " + room.id + "] " + p.name + " virou (" + row + "," + col + ") -> " + room.lastEvent);
            broadcastRoom(room);
            if (miss) {
                final long v = room.version;
                scheduler.schedule(() -> {
                    lock.lock();
                    try {
                        if (rooms.get(room.id) == room && room.version == v) {
                            room.hideAndPassTurn();
                            broadcastRoom(room);
                        }
                    } finally {
                        lock.unlock();
                    }
                }, MISS_DELAY_MS, TimeUnit.MILLISECONDS);
            }
            if (GameState.FINISHED.equals(room.status)) {
                log("[sala " + room.id + "] fim de jogo. Vencedor(es): " + room.winners);
                broadcastLobby();
            }
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void restart(String playerId) throws GameException {
        lock.lock();
        try {
            Room room = roomOf(player(playerId));
            if (!playerId.equals(room.hostId)) throw new GameException("Somente o anfitrião pode reiniciar a partida.");
            room.status = GameState.WAITING;
            room.start(playerId);
            log("nova partida na sala " + room.id);
            broadcastRoom(room);
            broadcastLobby();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public GameState getState(String playerId) {
        lock.lock();
        try {
            ServerPlayer p = players.get(playerId);
            if (p == null || p.roomId == null) return null;
            Room r = rooms.get(p.roomId);
            return r == null ? null : r.snapshot();
        } finally {
            lock.unlock();
        }
    }

    // ================================================================ interno

    private void leaveRoom(ServerPlayer p) {
        lock.lock();
        try {
            if (p.roomId == null) return;
            Room room = rooms.get(p.roomId);
            p.roomId = null;
            if (room == null) return;
            room.removePlayer(p);
            log(p.name + " saiu da sala " + room.id);
            if (room.players.isEmpty()) {
                rooms.remove(room.id);
                log("sala " + room.id + " encerrada (vazia)");
            } else {
                notice(room, null, "warn", p.name + " saiu da sala.");
                broadcastRoom(room);
            }
            if (p.alive) send(p, l -> l.onState(null));
            broadcastLobby();
        } finally {
            lock.unlock();
        }
    }

    /** Envia o snapshot da sala para todos os jogadores dela (callback RMI). */
    private void broadcastRoom(Room room) {
        GameState s = room.snapshot();
        for (ServerPlayer p : room.players) send(p, l -> l.onState(s));
    }

    private void broadcastLobby() {
        List<RoomInfo> list = listRooms();
        for (ServerPlayer p : players.values()) send(p, l -> l.onLobby(list));
    }

    private void notice(Room room, ServerPlayer except, String level, String msg) {
        for (ServerPlayer p : room.players) if (p != except) send(p, l -> l.onNotice(level, msg));
    }

    private interface Callback {
        void call(GameListener l) throws RemoteException;
    }

    /** Invoca o callback no cliente de forma assíncrona; se o cliente caiu, ele é removido. */
    private void send(ServerPlayer p, Callback cb) {
        if (!p.alive || p.outbox.isShutdown()) return;
        try {
            p.outbox.submit(() -> {
                try {
                    cb.call(p.listener);
                } catch (RemoteException e) {
                    dropDeadPlayer(p, e);
                }
            });
        } catch (Exception ignored) {
            // fila já encerrada
        }
    }

    private void dropDeadPlayer(ServerPlayer p, Exception e) {
        if (!p.alive) return;
        p.alive = false;
        log("callback falhou para " + p.name + " (" + e.getClass().getSimpleName() + "), removendo jogador");
        scheduler.execute(() -> unregister(p.id));
    }

    /** Detecta clientes que caíram sem avisar (fechou o gateway, perdeu a rede...). */
    private void heartbeat() {
        for (ServerPlayer p : players.values()) send(p, GameListener::ping);
    }

    private ServerPlayer player(String id) throws GameException {
        ServerPlayer p = players.get(id);
        if (p == null) throw new GameException("Jogador não registrado. Recarregue a página.");
        return p;
    }

    private Room roomOf(ServerPlayer p) throws GameException {
        Room r = p.roomId == null ? null : rooms.get(p.roomId);
        if (r == null) throw new GameException("Você não está em uma sala.");
        return r;
    }

    private String newRoomId() {
        String id;
        do {
            id = UUID.randomUUID().toString().substring(0, 4).toUpperCase();
        } while (rooms.containsKey(id));
        return id;
    }

    private static String sanitize(String name) {
        if (name == null) return "Jogador";
        String n = name.replaceAll("[\\p{Cntrl}<>]", "").trim();
        if (n.isEmpty()) n = "Jogador";
        return n.length() > 18 ? n.substring(0, 18) : n;
    }

    private static void log(String msg) {
        Logs.servidor(msg);
    }
}
