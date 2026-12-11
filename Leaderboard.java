import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
 
/**
 * Leaderboard - the best bankroll reached after a settled round, for each name
 * used by each player (one entry per session and name). A player appears as
 * soon as one round is settled, even if it was lost. When a player changes his
 * name, the scores of the previous name stay on the leaderboard and the new
 * name starts its own entry; only scores made without a name (Anonymous) are
 * given to the first name chosen. Entries stay in memory after the session expires.
 *
 * The table is shared by all the threads, so all methods are synchronized.
 */
public class Leaderboard {
 
    /** Entries indexed by key(session id, name). */
    private static final Map<String, Entry> entries = new HashMap<>();
    /** Counter giving the order in which the best scores were reached. */
    private static long counter = 0;
 
    /** One row of the leaderboard. */
    private static class Entry {
        String name;
        long best;
        long order;   // when the best was reached: breaks ties (earlier first)
    }
 
    /** Key of an entry. Names never contain control characters, so '\n' separates safely. */
    private static String key(String sessionId, String name) {
        return sessionId + "\n" + name;
    }
 
    /**
     * Records a score of a player under his current name; only a higher value
     * replaces the stored one.
     *
     * @param sessionId id of the player's session
     * @param name      current name of the player (empty: Anonymous)
     * @param bankroll  bankroll after a settled round
     */
    public static synchronized void record(String sessionId, String name, long bankroll) {
        Entry e = entries.get(key(sessionId, name));
        if (e == null) {
            e = new Entry();
            e.name = name;
            e.best = bankroll;
            e.order = counter++;
            entries.put(key(sessionId, name), e);
        } else if (bankroll > e.best) {
            e.best = bankroll;
            e.order = counter++;
        }
    }
 
    /**
     * Called when a player changes his name. The entries of his previous names
     * are kept; only his anonymous entry, if any, takes the new name (merged
     * with the entry of that name if it already exists).
     *
     * @param sessionId id of the player's session
     * @param oldName   name before the change (empty: Anonymous)
     * @param newName   new name
     */
    public static synchronized void rename(String sessionId, String oldName, String newName) {
        if (!oldName.isEmpty()) {
            return;
        }
        Entry anonymous = entries.remove(key(sessionId, ""));
        if (anonymous == null) {
            return;
        }
        Entry existing = entries.get(key(sessionId, newName));
        if (existing == null || anonymous.best > existing.best) {
            anonymous.name = newName;
            entries.put(key(sessionId, newName), anonymous);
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
 