package br.ufci.memoria.common;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

/**
 * Interface remota do middleware (servidor do jogo).
 * <p>
 * Registrada no RMI Registry com o nome {@link #BINDING_NAME}. Todos os clientes
 * (gateways web) obtêm um stub desta interface via {@code Naming/Registry.lookup}
 * e invocam os métodos abaixo como se fossem locais. O estado oficial da partida
 * (matriz de pares, acertos, erros, turnos) fica SOMENTE no servidor.
 */
public interface MemoryGameService extends Remote {

    String BINDING_NAME = "MemoryGameService";

    /** Registra um jogador e o objeto remoto de callback que receberá as atualizações. Retorna o id do jogador. */
    String register(String playerName, GameListener listener) throws RemoteException;

    /** Remove o jogador (sai da sala, se estiver em uma). */
    void unregister(String playerId) throws RemoteException;

    /** Lista as salas existentes no servidor. */
    List<RoomInfo> listRooms() throws RemoteException;

    /** Cria uma sala com o tema (zodiac/pokemon), quantidade de pares e limite de jogadores (2 ou 3). */
    String createRoom(String playerId, String theme, int pairs, int maxPlayers) throws RemoteException, GameException;

    void joinRoom(String playerId, String roomId) throws RemoteException, GameException;

    void leaveRoom(String playerId) throws RemoteException;

    /** Somente o anfitrião: sorteia a matriz e inicia a partida. */
    void startGame(String playerId) throws RemoteException, GameException;

    /** Vira a carta na posição (linha, coluna) da matriz. Só é aceito na vez do jogador. */
    void flipCard(String playerId, int row, int col) throws RemoteException, GameException;

    /** Somente o anfitrião: nova partida com a mesma sala. */
    void restart(String playerId) throws RemoteException, GameException;

    /** Estado atual da sala do jogador (ou null se não estiver em sala). */
    GameState getState(String playerId) throws RemoteException;
}
