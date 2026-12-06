import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class SessionManager {
    private static Map<String, Session> session;

    SessionManager() {
        session = new HashMap<String, Session>();
    }
    
    synchronized private Session getOrCreate(String id, long now) {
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
        Session newSession = new Session(newId);
        session.put(newId, newSession);
        
        return newSession;
    }
}
