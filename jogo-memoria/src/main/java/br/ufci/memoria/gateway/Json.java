package br.ufci.memoria.gateway;

import br.ufci.memoria.common.GameState;
import br.ufci.memoria.common.RoomInfo;

import java.util.List;

/** Serialização JSON mínima (sem bibliotecas externas) dos objetos enviados ao navegador. */
final class Json {
    private Json() {}

    static String str(String s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20 || c == '<' || c == '>') b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    static String strList(List<String> list) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; list != null && i < list.size(); i++) {
            if (i > 0) b.append(',');
            b.append(str(list.get(i)));
        }
        return b.append(']').toString();
    }

    static String matrix(int[][] m) {
        if (m == null) return "null";
        StringBuilder b = new StringBuilder("[");
        for (int r = 0; r < m.length; r++) {
            if (r > 0) b.append(',');
            b.append('[');
            for (int c = 0; c < m[r].length; c++) {
                if (c > 0) b.append(',');
                b.append(m[r][c]);
            }
            b.append(']');
        }
        return b.append(']').toString();
    }

    static String rooms(List<RoomInfo> rooms) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; rooms != null && i < rooms.size(); i++) {
            RoomInfo r = rooms.get(i);
            if (i > 0) b.append(',');
            b.append("{\"id\":").append(str(r.id))
             .append(",\"host\":").append(str(r.hostName))
             .append(",\"theme\":").append(str(r.theme))
             .append(",\"pairs\":").append(r.pairs)
             .append(",\"maxPlayers\":").append(r.maxPlayers)
             .append(",\"players\":").append(strList(r.playerNames))
             .append(",\"status\":").append(str(r.status))
             .append('}');
        }
        return b.append(']').toString();
    }

    static String state(GameState s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder("{");
        b.append("\"roomId\":").append(str(s.roomId))
         .append(",\"theme\":").append(str(s.theme))
         .append(",\"status\":").append(str(s.status))
         .append(",\"hostId\":").append(str(s.hostId))
         .append(",\"pairs\":").append(s.pairs)
         .append(",\"maxPlayers\":").append(s.maxPlayers)
         .append(",\"rows\":").append(s.rows)
         .append(",\"cols\":").append(s.cols)
         .append(",\"values\":").append(matrix(s.values))
         .append(",\"owner\":").append(matrix(s.owner))
         .append(",\"currentPlayer\":").append(s.currentPlayer)
         .append(",\"moves\":").append(s.moves)
         .append(",\"pairsFound\":").append(s.pairsFound)
         .append(",\"lastEvent\":").append(str(s.lastEvent))
         .append(",\"lastActor\":").append(str(s.lastActor))
         .append(",\"winners\":").append(strList(s.winners))
         .append(",\"version\":").append(s.version)
         .append(",\"players\":[");
        for (int i = 0; s.players != null && i < s.players.size(); i++) {
            GameState.PlayerView p = s.players.get(i);
            if (i > 0) b.append(',');
            b.append("{\"id\":").append(str(p.id))
             .append(",\"name\":").append(str(p.name))
             .append(",\"score\":").append(p.score)
             .append(",\"misses\":").append(p.misses)
             .append(",\"color\":").append(p.color)
             .append('}');
        }
        return b.append("]}").toString();
    }
}
