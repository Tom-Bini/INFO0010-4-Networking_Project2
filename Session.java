/**
 * Session - what the server remembers about one player between two HTTP
 * requests: the game state and the player name. A session is identified by a
 * random id sent to the browser in the SESSID cookie, and is valid for 10
 * minutes after its creation (the Max-Age of the cookie).
 *
 * A session can be used by several threads at once (e.g. the page and the
 * WebSocket of the same player), so its mutable fields are only accessed
 * through synchronized methods.
 */
public class Session {

    /** Lifetime of a session (10 minutes after its creation, as the cookie's Max-Age). */
    static final long TIMEOUT_DURATION = 10 * 60 * 1000; // min * s/min * ms/s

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
     * @param now       creation time in milliseconds
     */
    Session(String sessionId, long now) {
        this.timestamp = now;
        this.id = sessionId;
        this.game = new GameSession();
        this.name = "";
    }

    /**
     * @param now current time in milliseconds (a parameter, so that expiration can be tested)
     * @return true if the session is older than TIMEOUT_DURATION
     */
    public boolean isExpired(long now) {
        return remainingTime(now) <= 0;
    }

    /**
     * @param now current time in milliseconds
     * @return milliseconds left before the session expires (0 or less if expired)
     */
    public long remainingTime(long now) {
        return timestamp + TIMEOUT_DURATION - now;
    }

    /** Sets the player name. */
    public synchronized void setName(String n) {
        this.name = n;
    }

    /** @return the player name (empty string if none was set) */
    public synchronized String getName() {
        return this.name;
    }

    /** @return the session id (immutable) */
    public String getId() {
        return this.id;
    }

    /** @return the current game of this player */
    public synchronized GameSession getGame() {
        return this.game;
    }

    /**
     * Replaces a finished game by a new one (new deck, bankroll back to 100).
     * Nothing is done if the game was already replaced by another thread (two
     * tabs of the same player ending the same game), so it is replaced only once.
     *
     * @param finished the game that has just ended
     */
    public synchronized void replaceGame(GameSession finished) {
        if (this.game == finished) {
            this.game = new GameSession();
        }
    }
}
