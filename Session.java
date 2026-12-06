import java.util.Date;

public class Session {

    private final long TIMEOUT_DURATION = 10 * 60 * 1000; //min * s/min * ms/s

    private final String id;
    private final long timestamp;
    private String name;

    Session() {

        this.timestamp = new Date().getTime();
        

    }

    public boolean isExpired(long now) {
        return now < timestamp + TIMEOUT_DURATION;
    }

    public boolean isExpired() {
        return isExpired(new Date().getTime());
    }

    public void setName(String n) {
        this.name = n;
        return;
    }

    public String getName() {
        return this.name;
    }
}
