package br.ufci.memoria.server;

import br.ufci.memoria.common.GameException;
import br.ufci.memoria.common.GameState;
import br.ufci.memoria.common.RoomInfo;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Sala de jogo: guarda a MATRIZ DE PARES sorteada e todo o estado oficial da partida.
 * Não é thread-safe por si só: o {@link MemoryGameServer} serializa o acesso.
 */
class Room {

    static final int DECK_ZODIAC = 12;   // 12 signos
    static final int DECK_POKEMON = 20;   // 20 Pokémon (sempre todos: 40 cartas)

    private static final SecureRandom RANDOM = new SecureRandom();

    final String id;
    final String theme;
    final int pairs;
    final int maxPlayers;
    final List<ServerPlayer> players = new ArrayList<>();
    String hostId;

    String status = GameState.WAITING;
    int rows;
    int cols;
    /** Matriz sorteada: cada célula contém o número do par (= índice da imagem no deck). */
    int[][] matrix;
    boolean[][] matched;
    int[][] owner;
    /** Cartas viradas na jogada atual (no máximo 2). Cada item é {linha, coluna}. */
    final List<int[]> faceUp = new ArrayList<>();
    /** true enquanto um par errado está sendo exibido antes de desvirar. */
    boolean resolving;
    int current;
    int moves;
    int pairsFound;
    String lastEvent = "none";
    String lastActor = "";
    List<String> winners = new ArrayList<>();
    long version;

    Room(String id, String theme, int pairs, int maxPlayers, ServerPlayer host) throws GameException {
        int deck = deckSize(theme);
        if (theme.equals("pokemon") && pairs != deck) throw new GameException("O tema Pokémon usa sempre os " + deck + " pares.");
        if (pairs < 4 || pairs > deck) throw new GameException("Quantidade de pares inválida para o tema (4 a " + deck + ").");
        if (maxPlayers < 2 || maxPlayers > 3) throw new GameException("A sala deve ter 2 ou 3 jogadores.");
        this.id = id;
        this.theme = theme;
        this.pairs = pairs;
        this.maxPlayers = maxPlayers;
        this.hostId = host.id;
    }

    static int deckSize(String theme) throws GameException {
        switch (theme) {
            case "zodiac": return DECK_ZODIAC;
            case "pokemon": return DECK_POKEMON;
            default: throw new GameException("Tema desconhecido: " + theme);
        }
    }

    // ------------------------------------------------------------------ matriz

    /** Sorteia uma matriz com pares de números aleatórios (Fisher-Yates com SecureRandom). */
    void dealNewBoard() throws GameException {
        int n = pairs * 2;
        int[] dims = layout(n);
        rows = dims[0];
        cols = dims[1];

        // escolhe aleatoriamente QUAIS imagens do deck entram nesta partida
        List<Integer> deck = new ArrayList<>();
        for (int i = 0; i < deckSize(theme); i++) deck.add(i);
        Collections.shuffle(deck, RANDOM);

        List<Integer> cards = new ArrayList<>();
        for (int p = 0; p < pairs; p++) {
            cards.add(deck.get(p));
            cards.add(deck.get(p)); // o par
        }
        Collections.shuffle(cards, RANDOM);

        matrix = new int[rows][cols];
        matched = new boolean[rows][cols];
        owner = new int[rows][cols];
        for (int i = 0; i < n; i++) {
            matrix[i / cols][i % cols] = cards.get(i);
            owner[i / cols][i % cols] = -1;
        }
        br.ufci.memoria.Logs.servidor("[sala " + id + "] matriz sorteada (" + rows + "x" + cols + "):\n" + matrixText());
    }

    /** Matriz oficial em texto (log e painel do servidor). Pares já encontrados aparecem com *. */
    String matrixText() {
        if (matrix == null) return "(partida ainda não iniciada)";
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < matrix.length; r++) {
            sb.append("   ");
            for (int c = 0; c < matrix[r].length; c++)
                sb.append(String.format("%4s", matrix[r][c] + (matched != null && matched[r][c] ? "*" : "")));
            if (r < matrix.length - 1) sb.append('\n');
        }
        return sb.toString();
    }

    /** Escolhe linhas x colunas "largas" para caber bem na tela. */
    static int[] layout(int n) {
        int bestCols = n, bestRows = 1;
        double bestScore = Double.MAX_VALUE;
        for (int c = 2; c <= n; c++) {
            if (n % c != 0) continue;
            int r = n / c;
            double ratio = (double) c / r;
            double score = Math.abs(ratio - 1.6);
            if (score < bestScore) { bestScore = score; bestCols = c; bestRows = r; }
        }
        return new int[]{bestRows, bestCols};
    }

    // ------------------------------------------------------------------ regras

    void start(String requesterId) throws GameException {
        if (!requesterId.equals(hostId)) throw new GameException("Somente o anfitrião pode iniciar a partida.");
        if (players.size() < 2) throw new GameException("São necessários pelo menos 2 jogadores.");
        if (GameState.PLAYING.equals(status)) throw new GameException("A partida já está em andamento.");
        for (ServerPlayer p : players) { p.score = 0; p.misses = 0; }
        dealNewBoard();
        faceUp.clear();
        resolving = false;
        current = RANDOM.nextInt(players.size()); // sorteia quem começa
        moves = 0;
        pairsFound = 0;
        winners = new ArrayList<>();
        status = GameState.PLAYING;
        event("start", players.get(current).name);
    }

    /**
     * Processa a jogada. Retorna true se a jogada gerou um ERRO (par diferente),
     * para o servidor agendar o "desvirar" das cartas.
     */
    boolean flip(String playerId, int r, int c) throws GameException {
        if (!GameState.PLAYING.equals(status)) throw new GameException("A partida não está em andamento.");
        ServerPlayer p = players.get(current);
        if (!p.id.equals(playerId)) throw new GameException("Aguarde a sua vez — agora é a vez de " + p.name + ".");
        if (resolving) throw new GameException("Aguarde as cartas serem desviradas.");
        if (r < 0 || r >= rows || c < 0 || c >= cols) throw new GameException("Posição inválida.");
        if (matched[r][c]) throw new GameException("Esse par já foi encontrado.");
        for (int[] f : faceUp) if (f[0] == r && f[1] == c) throw new GameException("Essa carta já está virada.");

        faceUp.add(new int[]{r, c});
        if (faceUp.size() == 1) {
            event("flip", p.name);
            return false;
        }

        moves++;
        int[] a = faceUp.get(0), b = faceUp.get(1);
        if (matrix[a[0]][a[1]] == matrix[b[0]][b[1]]) {
            // ACERTO: o par fica revelado e o jogador continua com a vez
            matched[a[0]][a[1]] = matched[b[0]][b[1]] = true;
            owner[a[0]][a[1]] = owner[b[0]][b[1]] = current;
            p.score++;
            pairsFound++;
            faceUp.clear();
            if (pairsFound == pairs) finish();
            else event("match", p.name);
            return false;
        }
        // ERRO: as cartas ficam visíveis por um instante, depois a vez passa
        p.misses++;
        resolving = true;
        event("miss", p.name);
        return true;
    }

    /** Chamado pelo agendador após o tempo de exibição do erro. */
    void hideAndPassTurn() {
        if (!resolving) return;
        faceUp.clear();
        resolving = false;
        if (!players.isEmpty()) current = (current + 1) % players.size();
        event("hide", players.isEmpty() ? "" : players.get(current).name);
    }

    private void finish() {
        status = GameState.FINISHED;
        int best = players.stream().mapToInt(x -> x.score).max().orElse(0);
        winners = new ArrayList<>();
        for (ServerPlayer x : players) if (x.score == best) winners.add(x.name);
        event("finish", String.join(", ", winners));
    }

    void addPlayer(ServerPlayer p) throws GameException {
        if (players.contains(p)) return;
        if (players.size() >= maxPlayers) throw new GameException("A sala está cheia.");
        if (GameState.PLAYING.equals(status)) throw new GameException("A partida já começou.");
        p.color = nextColor();
        players.add(p);
        event("join", p.name);
    }

    private int nextColor() {
        for (int c = 0; c < 3; c++) {
            final int cc = c;
            if (players.stream().noneMatch(x -> x.color == cc)) return c;
        }
        return 0;
    }

    void removePlayer(ServerPlayer p) {
        int idx = players.indexOf(p);
        if (idx < 0) return;
        players.remove(idx);
        if (p.id.equals(hostId) && !players.isEmpty()) hostId = players.get(0).id;
        if (GameState.PLAYING.equals(status)) {
            // reindexa os donos dos pares encontrados
            for (int r = 0; r < rows; r++)
                for (int c = 0; c < cols; c++) {
                    if (owner[r][c] == idx) owner[r][c] = -1;
                    else if (owner[r][c] > idx) owner[r][c]--;
                }
            if (idx == current) {
                faceUp.clear();
                resolving = false;
                if (!players.isEmpty()) current = current % players.size();
            } else if (idx < current) {
                current--;
            }
            if (players.size() < 2) {
                finish();
                return;
            }
        }
        event("leave", p.name);
    }

    private void event(String type, String actor) {
        lastEvent = type;
        lastActor = actor;
        version++;
    }

    // ------------------------------------------------------------------ views

    RoomInfo info() {
        List<String> names = new ArrayList<>();
        String hostName = "";
        for (ServerPlayer p : players) {
            names.add(p.name);
            if (p.id.equals(hostId)) hostName = p.name;
        }
        return new RoomInfo(id, hostName, theme, pairs, maxPlayers, names, status);
    }

    GameState snapshot() {
        GameState s = new GameState();
        s.roomId = id;
        s.theme = theme;
        s.status = status;
        s.hostId = hostId;
        s.pairs = pairs;
        s.maxPlayers = maxPlayers;
        s.rows = rows;
        s.cols = cols;
        s.currentPlayer = current;
        s.moves = moves;
        s.pairsFound = pairsFound;
        s.lastEvent = lastEvent;
        s.lastActor = lastActor;
        s.winners = new ArrayList<>(winners);
        s.version = version;
        s.players = new ArrayList<>();
        for (ServerPlayer p : players)
            s.players.add(new GameState.PlayerView(p.id, p.name, p.score, p.misses, p.color));
        if (matrix != null) {
            s.values = new int[rows][cols];
            s.owner = new int[rows][cols];
            for (int r = 0; r < rows; r++)
                for (int c = 0; c < cols; c++) {
                    boolean visible = matched[r][c] || GameState.FINISHED.equals(status);
                    s.values[r][c] = visible ? matrix[r][c] : -1;
                    s.owner[r][c] = owner[r][c];
                }
            for (int[] f : faceUp) s.values[f[0]][f[1]] = matrix[f[0]][f[1]];
        }
        return s;
    }
}
