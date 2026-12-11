import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Leaderboard - the best bankroll reached by each player after a settled round
 * (one entry per session). A player appears as soon as one round is settled,
 * even if it was lost. Entries stay in memory after the session expires.
 *
 * The table is shared by all the threads, so all methods are synchronized.
 */
public class Leaderboard {

    /** Entries indexed by session id. */
    private static final Map<String, Entry> entries = new HashMap<>();
    /** Counter giving the order in which the best scores were reached. */
    private static long counter = 0;

    /** One row of the leaderboard. */
    private static class Entry {
        String name;
        long best;
        long order;   // when the best was reached: breaks ties (earlier first)
    }

    /**
     * Records the best bankroll of a player; only a higher value replaces the stored one.
     *
     * @param sessionId id of the player's session
     * @param name      current name of the player (may be empty)
     * @param best      best bankroll reached after a settled round
     */
    public static synchronized void record(String sessionId, String name, long best) {
        Entry e = entries.get(sessionId);
        if (e == null) {
            e = new Entry();
            e.best = best;
            e.order = counter++;
            entries.put(sessionId, e);
        } else if (best > e.best) {
            e.best = best;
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

    /** The table rows (HTML) of all the players, best first. Names are escaped. */
    public static synchronized String rowsHtml() {
        List<Entry> sorted = new ArrayList<>(entries.values());
        sorted.sort(Comparator.comparingLong((Entry e) -> -e.best).thenComparingLong(e -> e.order));

        StringBuilder sb = new StringBuilder();
        int rank = 1;
        for (Entry e : sorted) {
            sb.append("<tr><td>").append(rank).append("</td>");
            if (e.name == null || e.name.isEmpty()) {
                sb.append("<td class=\"anonymous\">Anonymous</td>");
            } else {
                sb.append("<td>").append(Pages.escape(e.name)).append("</td>");
            }
            sb.append("<td>").append(e.best).append("</td></tr>\n");
            rank++;
        }
        if (sorted.isEmpty()) {
            sb.append("<tr><td colspan=\"3\">No round played yet.</td></tr>\n");
        }
        return sb.toString();
    }
}
