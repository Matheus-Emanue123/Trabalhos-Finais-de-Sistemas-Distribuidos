import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Linha do tempo de eventos do middleware, impressa no console e exibida no painel:
 * conexões, mensagens gravadas, replicação, failover e publicidade. Útil para a videoaula.
 */
public final class Eventos {
    private static final int MAXIMO = 300;
    private static final ArrayDeque<String> RECENTES = new ArrayDeque<>();
    private static final List<Consumer<String>> OUVINTES = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm:ss");

    private Eventos() {
    }

    public static void registrar(String evento) {
        String linha = LocalTime.now().format(HORA) + " [" + Util.nome() + "] " + evento;
        synchronized (RECENTES) {
            RECENTES.addLast(linha);
            if (RECENTES.size() > MAXIMO) {
                RECENTES.removeFirst();
            }
        }
        System.out.println(linha);
        for (Consumer<String> ouvinte : OUVINTES) {
            ouvinte.accept(linha);
        }
    }

    public static List<String> recentes() {
        synchronized (RECENTES) {
            return new ArrayList<>(RECENTES);
        }
    }

    public static void ouvir(Consumer<String> ouvinte) {
        OUVINTES.add(ouvinte);
    }
}
