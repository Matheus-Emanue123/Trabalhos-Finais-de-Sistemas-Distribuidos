package br.ufci.memoria.common;

/** Violação de regra do jogo (não é vez do jogador, sala cheia etc.). Serializada pelo RMI até o cliente. */
public class GameException extends Exception {
    private static final long serialVersionUID = 1L;

    public GameException(String message) {
        super(message);
    }
}
