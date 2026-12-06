package br.ufci.memoria;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Logs do jogo em arquivo texto, na pasta {@code logs/} ao lado do JAR:
 * <pre>
 *   logs/servidor.log   eventos do middleware RMI (salas, matriz sorteada, jogadas, quedas)
 *   logs/gateway.log    eventos do gateway web (sessões, conexão com o servidor RMI)
 *   logs/erros.log      exceções de qualquer parte, com a pilha completa
 * </pre>
 * Cada linha também vai para o console e para quem estiver ouvindo (o painel Swing do servidor).
 * <p>
 * CONCORRÊNCIA: várias threads escrevem ao mesmo tempo (uma por chamada RMI, uma por callback,
 * uma por requisição HTTP). Um {@link ReentrantLock} por arquivo garante que as linhas não se
 * misturem. Usamos ReentrantLock em vez de {@code synchronized} porque, no Java 21, uma virtual
 * thread que faz I/O dentro de {@code synchronized} fica presa (pinned) à thread do sistema
 * operacional, perdendo a vantagem das virtual threads.
 */
public final class Logs {

    private static final Path PASTA = Path.of("logs");
    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();
    private static final List<Consumer<String>> ouvintes = new CopyOnWriteArrayList<>();

    private Logs() { }

    public static void servidor(String msg) { escrever("servidor", "[servidor] " + msg); }

    public static void gateway(String msg) { escrever("gateway", "[gateway] " + msg); }

    public static void erro(String origem, String msg, Throwable e) {
        StringWriter pilha = new StringWriter();
        if (e != null) e.printStackTrace(new PrintWriter(pilha));
        escrever("erros", "[" + origem + "] ERRO " + msg + (e == null ? "" : " (" + e + ")\n" + pilha));
    }

    /** O painel do servidor se inscreve aqui para mostrar o log na tela. */
    public static void ouvir(Consumer<String> ouvinte) { ouvintes.add(ouvinte); }

    private static void escrever(String arquivo, String linha) {
        String texto = LocalDateTime.now().format(HORA) + "  " + linha;
        System.out.println(texto);
        for (Consumer<String> o : ouvintes) {
            try { o.accept(texto); } catch (Exception ignored) { }
        }
        ReentrantLock lock = locks.computeIfAbsent(arquivo, k -> new ReentrantLock());
        lock.lock();
        try {
            Files.createDirectories(PASTA);
            Files.writeString(PASTA.resolve(arquivo + ".log"), texto + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("Não foi possível gravar logs/" + arquivo + ".log: " + e.getMessage());
        } finally {
            lock.unlock();
        }
    }
}
