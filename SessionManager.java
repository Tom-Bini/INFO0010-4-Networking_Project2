import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * SessionManager - the table of all active sessions, shared by every thread
 * of the pool. All access goes through one synchronized method, so a session
 * can never be created twice for the same request.
 */
public class SessionManager {
    /** Active sessions, indexed by their id. */
    private final Map<String, Session> session;

    /** Creates an empty table of sessions. */
    SessionManager() {
        session = new HashMap<String, Session>();
    }
    
    /**
     * Finds the session of a client, or creates one if the client has none, if
     * its id is unknown or if its session has expired. Expired sessions are
     * removed from the table at the same time.
     *
     * @param id  value of the SESSID cookie (null if the client sent none)
     * @param now current time in milliseconds
     * @return the existing session, or a new one with a new random id
     */
    synchronized public Session getOrCreate(String id, long now) {
        if (id != null) {
            if (session.containsKey(id)) {
                if (!session.get(id).isExpired(now)) {

                    return session.get(id);

                } else {

                    session.remove(id);

                }
            }
        }

        // Purge all expired sessions
        session.entrySet().removeIf(entry -> entry.getValue().isExpired(now));

        String newId = UUID.randomUUID().toString();
        Session newSession = new Session(newId, now);
        session.put(newId, newSession);
        
        return newSession;
    }
}
