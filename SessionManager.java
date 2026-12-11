import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * SessionManager - the table of all active sessions, shared by every thread
 * of the pools. All access goes through one synchronized method, so a session
 * can never be created twice for the same request.
 *
 * The table is a LinkedHashMap, which keeps the sessions in creation order.
 * Since every session lives exactly TIMEOUT_DURATION after its creation, the
 * expired ones are always at the beginning: purging stops at the first valid
 * session instead of scanning the whole table at each creation. The number of
 * sessions is also bounded, so a client creating sessions in a loop (requests
 * without cookie) cannot exhaust the memory of the server.
 */
public class SessionManager {

    /** Maximum number of sessions kept at the same time; beyond it, the oldest is dropped. */
    static final int MAX_SESSIONS = 50000;

    /** Active sessions, indexed by their id, in creation order. */
    private final Map<String, Session> sessions;

    /** Creates an empty table of sessions. */
    SessionManager() {
        sessions = new LinkedHashMap<String, Session>();
    }

    /**
     * Finds the session of a client, or creates one if the client has none, if
     * its id is unknown or if its session has expired.
     *
     * @param id  value of the SESSID cookie (null if the client sent none)
     * @param now current time in milliseconds
     * @return the existing session, or a new one with a new random id
     */
    public synchronized Session getOrCreate(String id, long now) {
        if (id != null) {
            Session existing = sessions.get(id);
            if (existing != null && !existing.isExpired(now)) {
                return existing;
            }
        }

        // remove the expired sessions, which are the oldest ones
        Iterator<Session> it = sessions.values().iterator();
        while (it.hasNext()) {
            Session oldest = it.next();
            if (!oldest.isExpired(now)) {
                break;
            }
            it.remove();
        }

        // table full (many sessions created in less than 10 minutes): drop the oldest one
        if (sessions.size() >= MAX_SESSIONS) {
            it = sessions.values().iterator();
            it.next();
            it.remove();
        }

        String newId = UUID.randomUUID().toString(); // 122 random bits (SecureRandom)
        Session newSession = new Session(newId, now);
        sessions.put(newId, newSession);

        return newSession;
    }

    /** @return the number of sessions in the table (used by the tests) */
    public synchronized int size() {
        return sessions.size();
    }
}
