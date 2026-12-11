import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
 
/**
 * Leaderboard - the best bankroll reached by each player (one entry per session).
 * Entries are kept in memory even after the session cookie expires. All methods
 * are synchronized: connections are handled by several threads.
 */
public class Leaderboard {
 
    /** Bankroll of a new game (a player enters the leaderboard once it changes). */
    private static final int STARTING_BANKROLL = 100;

    /** Number of rows shown on the page. */
    private static final int MAX_ROWS = 10;
 
    private static final Map<String, Entry> entries = new HashMap<>();
    private static long counter = 0;
 
    private static class Entry {
        String name;
        int best;
        long order;   // when the best was reached: breaks ties (earlier first)
    }
 
    /**
     * Records the current bankroll of a player; the best one is kept.
     *
     * @param sessionId id of the player's session
     * @param name      current name of the player (may be empty)
     * @param bankroll  current bankroll
     */
    public static synchronized void record(String sessionId, String name, int bankroll) {
        Entry e = entries.get(sessionId);
        if (e == null) {
            if (bankroll == STARTING_BANKROLL) {
                return;   // the player has not played yet: not on the leaderboard
            }
            e = new Entry();
            e.best = Math.max(bankroll, STARTING_BANKROLL);
            e.order = counter++;
            entries.put(sessionId, e);
        } else if (bankroll > e.best) {
            e.best = bankroll;
            e.order = counter++;
        }
        e.name = name;
    }
 
    /** Updates the name of a player who is already on the leaderboard. */
    public static synchronized void rename(String sessionId, String name) {
        Entry e = entries.get(sessionId);
        if (e != null) {
            e.name = name;
        }
    }
 
    /** The table rows (HTML) of the best players, best first. Names are escaped. */
    public static synchronized String rowsHtml() {
        List<Entry> sorted = new ArrayList<>(entries.values());
        sorted.sort(Comparator.comparingInt((Entry e) -> -e.best).thenComparingLong(e -> e.order));
 
        StringBuilder sb = new StringBuilder();
        int rank = 1;
        for (Entry e : sorted) {
            if (rank > MAX_ROWS) { break; }
            sb.append("<tr><td>").append(rank).append("</td>");
            if (e.name == null || e.name.isEmpty()) {
                sb.append("<td class=\"anonymous\">Anonymous</td>");
            } else {
                sb.append("<td>").append(Pages.escape(e.name)).append("</td>");
            }
            sb.append("<td>").append(e.best).append("</td></tr>\n");
            rank++;
        }
        return sb.toString();
    }
}
 