package br.ufci.memoria.common;

import java.io.Serializable;
import java.util.List;

/** Resumo de uma sala, enviado por valor (serializado) nas chamadas RMI. */
public class RoomInfo implements Serializable {
    private static final long serialVersionUID = 1L;

    public final String id;
    public final String hostName;
    public final String theme;
    public final int pairs;
    public final int maxPlayers;
    public final List<String> playerNames;
    public final String status;

    public RoomInfo(String id, String hostName, String theme, int pairs, int maxPlayers,
                    List<String> playerNames, String status) {
        this.id = id;
        this.hostName = hostName;
        this.theme = theme;
        this.pairs = pairs;
        this.maxPlayers = maxPlayers;
        this.playerNames = playerNames;
        this.status = status;
    }
}
