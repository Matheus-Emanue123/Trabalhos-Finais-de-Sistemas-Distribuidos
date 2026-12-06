package br.ufci.memoria.common;

import java.io.Serializable;
import java.util.List;

/**
 * Fotografia (snapshot) do estado oficial de uma sala, gerada pelo servidor e
 * enviada aos clientes por callback RMI.
 * <p>
 * Segurança do jogo: {@link #values} só contém o número do par das cartas que
 * estão viradas ou já encontradas. Cartas ocultas vão como -1, então nenhum
 * cliente consegue "espiar" a matriz sorteada.
 */
public class GameState implements Serializable {
    private static final long serialVersionUID = 1L;

    public static final String WAITING = "WAITING";
    public static final String PLAYING = "PLAYING";
    public static final String FINISHED = "FINISHED";

    public String roomId;
    public String theme;
    public String status;
    public String hostId;
    public int pairs;
    public int maxPlayers;
    public int rows;
    public int cols;
    /** Número do par (índice da imagem no deck) ou -1 se oculta. */
    public int[][] values;
    /** Índice do jogador que encontrou o par, ou -1. */
    public int[][] owner;
    public List<PlayerView> players;
    public int currentPlayer;
    public int moves;
    public int pairsFound;
    /** flip | match | miss | hide | start | finish | join | leave | none */
    public String lastEvent;
    public String lastActor;
    public List<String> winners;
    public long version;

    public static class PlayerView implements Serializable {
        private static final long serialVersionUID = 1L;
        public String id;
        public String name;
        public int score;
        public int misses;
        public int color;

        public PlayerView(String id, String name, int score, int misses, int color) {
            this.id = id;
            this.name = name;
            this.score = score;
            this.misses = misses;
            this.color = color;
        }
    }
}
