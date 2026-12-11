import java.util.Date;

/**
 * Session - what the server remembers about one player between two HTTP
 * requests: the game state and the player name. A session is identified by a
 * random id sent to the browser in the SESSID cookie, and is valid for 10 minutes.
 */
public class Session {

    /** Lifetime of a session (10 minutes after its creation, as the cookie's Max-Age). */
    static final long TIMEOUT_DURATION = 10 * 60 * 1000; //min * s/min * ms/s

    /** Random identifier sent to the client in the SESSID cookie. */
    private final String id;
    /** Creation time in milliseconds, used to detect expiration. */
    private final long timestamp;
    /** Blackjack game of this player, kept on the server across requests. */
    private GameSession game;
    /** Player name set with the POST form (empty until the player sets one). */
    private String name;

    /**
     * Creates a session with a new game (shuffled deck, bankroll of 100) and no name.
     *
     * @param sessionId random identifier of the session
     */
    Session(String sessionId) {

        this.timestamp = new Date().getTime();
        this.id = sessionId;
        this.game = new GameSession();
        this.name = "";

    }

    /**
     * @param now current time in milliseconds (a parameter, so that expiration can be tested)
     * @return true if the session is older than TIMEOUT_DURATION
     */
    public boolean isExpired(long now) {
        return now > timestamp + TIMEOUT_DURATION;
    }

    /** Sets the player name. Synchronized: sessions are shared between threads. */
    synchronized public void setName(String n) {
        this.name = n;
    }

    /** @return the player name (empty string if none was set) */
    synchronized public String getName() {
        return this.name;
    }

    /** @return the session id */
    public String getId() {
        return this.id;
    }

    /** @return the game of this player */
    public GameSession getGame() {
        return this.game;
    }

    /** Replaces the (finished) game by a new one: new deck, bankroll back to 100. */
    public void newGame() {
        this.game = new GameSession();
    }
}
