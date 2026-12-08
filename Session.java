import java.util.Date;

public class Session {

    static final long TIMEOUT_DURATION = 10 * 60 * 1000; //min * s/min * ms/s

    private final String id;
    private final long timestamp;
    private GameSession game;
    private String name;

    Session(String sessionId) {

        this.timestamp = new Date().getTime();
        this.id = sessionId;
        this.game = new GameSession();
        this.name = "";

    }

    public boolean isExpired(long now) {
        return now > timestamp + TIMEOUT_DURATION;
    }

    synchronized public void setName(String n) {
        this.name = n;
    }

    synchronized public String getName() {
        return this.name;
    }

    public String getId() {
        return this.id;
    }

    public GameSession getGame() {
        return this.game;
    }

    public void newGame() {
        this.game = new GameSession();
    }
}
