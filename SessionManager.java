import java.sql.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class SessionManager {
    private Map<String, Session> s;

    SessionManager() {
        s = new HashMap<String, Session>();

    }
    
    synchronized private Session getOrCreate(String id, long now) {
        if (id != null && s.containsKey(id) && s.get(id).isExpired(new Date().getTime())) {

        }

        if (id != null) {
            if (s.containsKey(id)) {
                if (!s.get(id).isExpired()) {

                    return s.get(id);

                } else {

                    s.remove(id);

                }
            }
        }

        // Purge all expired sessions
        for (Map.Entry<String, Session> entry: s.entrySet()) {
            if (entry.getValue().isExpired()) {
                s.remove(entry.getKey());
            }
        }

        String newId = UUID.randomUUID().toString();
        Session newSession = new Session();
        s.put(newId, newSession);
        
        return newSession;
    }
}
