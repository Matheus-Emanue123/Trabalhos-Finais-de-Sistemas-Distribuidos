package br.ufci.memoria.common;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

/**
 * Interface remota de CALLBACK.
 * <p>
 * Implementada pelo cliente (gateway) e exportada como objeto remoto. O servidor
 * guarda o stub recebido em {@link MemoryGameService#register} e o invoca para
 * "empurrar" as atualizações em tempo real (servidor -> cliente), sem polling.
 */
public interface GameListener extends Remote {

    /** Lista de salas mudou (alguém criou/entrou/saiu). */
    void onLobby(List<RoomInfo> rooms) throws RemoteException;

    /** Estado da sala/partida mudou (carta virada, acerto, erro, troca de turno, fim). */
    void onState(GameState state) throws RemoteException;

    /** Aviso textual (ex.: "Fulano saiu da sala"). level = info | warn | error. */
    void onNotice(String level, String message) throws RemoteException;

    /** Heartbeat usado pelo servidor para detectar clientes que caíram. */
    void ping() throws RemoteException;
}
