package br.ufci.memoria.server;

import br.ufci.memoria.common.GameListener;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Jogador conectado ao servidor, com o stub do seu callback RMI. */
class ServerPlayer {
    final String id;
    final String name;
    final GameListener listener;
    /**
     * Fila de callbacks deste jogador.
     * <p>
     * THREADS: uma Virtual Thread dedicada por jogador (single-thread executor com fábrica virtual).
     *  - Os callbacks precisam chegar EM ORDEM (um "onState" antigo não pode passar na frente de
     *    um novo), por isso cada jogador tem exatamente uma thread consumindo a sua fila.
     *  - Cada callback é uma chamada RMI que passa quase todo o tempo esperando a rede; virtual
     *    threads custam poucos KB, então um cliente lento ou caído não trava os outros e não
     *    gasta uma thread do sistema operacional parada.
     */
    final ExecutorService outbox;
    String roomId;
    int score;
    int misses;
    int color;
    volatile boolean alive = true;

    ServerPlayer(String id, String name, GameListener listener) {
        this.id = id;
        this.name = name;
        this.listener = listener;
        this.outbox = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("callback-" + name).factory());
    }
}
