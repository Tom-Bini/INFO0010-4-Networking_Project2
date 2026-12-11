import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Pages - the content served by the server: the play.html and leaderboard.html
 * templates, style.css and the Base64 logo (read once from disk, then kept in
 * memory), and the card images read from the cards folder on each request.
 * Files are only read, relative to the directory the server is started from.
 */
public class Pages {

    /** play.html template, read once on first use. */
    private static String template = null;
    /** leaderboard.html template, read once on first use. */
    private static String leaderboardTemplate = null;
    /** logo.png encoded in Base64, inserted in the pages as a data: URI. */
    private static String logoBase64 = null;

    /**
     * Builds play.html for one player: %%LOGO%% is replaced by the Base64 logo
     * and %%NAME%% by the HTML-escaped player name.
     *
     * @param playerName name stored in the session (may be empty)
     * @return the page, to be sent as UTF-8
     */
    public static String playPage(String playerName) {
        load();
        return template
                .replace("%%LOGO%%", logoBase64)
                .replace("%%NAME%%", escape(playerName));
    }

    /**
     * Builds leaderboard.html: %%LOGO%% is replaced by the Base64 logo and
     * %%ROWS%% by the table rows (already HTML-escaped by Leaderboard).
     */
    public static String leaderboardPage(String rowsHtml) {
        load();
        return leaderboardTemplate
                .replace("%%LOGO%%", logoBase64)
                .replace("%%ROWS%%", rowsHtml);
    }

    /** Stylesheet style.css, read once on first use (null if the file is missing). */
    private static byte[] stylesheet = null;
    private static boolean stylesheetLoaded = false;

    /** Returns the bytes of style.css, or null if the file cannot be read. */
    public static synchronized byte[] stylesheet() {
        if (!stylesheetLoaded) {
            stylesheet = readFile(new File("style.css"));
            stylesheetLoaded = true;
        }
        return stylesheet;
    }

    /** Reads play.html and logo.png the first time they are needed. */
    private static synchronized void load() {
        if (template == null) {
            byte[] html = readFile(new File("play.html"));
            template = (html == null)
                    ? "<!DOCTYPE html><html><body><p>play.html not found on the server.</p></body></html>"
                    : new String(html, StandardCharsets.UTF_8);
            byte[] board = readFile(new File("leaderboard.html"));
            leaderboardTemplate = (board == null)
                    ? "<!DOCTYPE html><html><body><p>leaderboard.html not found on the server.</p></body></html>"
                    : new String(board, StandardCharsets.UTF_8);
            byte[] logo = readFile(new File("logo.png"));
            logoBase64 = (logo == null) ? "" : Base64.getEncoder().encodeToString(logo);
        }
    }

    /** Escapes the characters that have a meaning in HTML text and attributes. */
    static String escape(String s) {
        if (s == null) { return ""; }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * Returns the bytes of a card image for a URL such as "/AS.png" or "/Back.png",
     * or null if the URL is not exactly one of the 53 provided cards. Only names
     * matching the pattern are accepted, so no other file can ever be read.
     */
    public static byte[] cardImage(String url) {
        if (!isCardUrl(url)) {
            return null;
        }
        return readFile(new File("cards" + url));
    }

    /** @return true if the URL names one of the 53 card images ("/AS.png" ... "/Back.png") */
    public static boolean isCardUrl(String url) {
        return url != null && url.matches("/([2-9TJQKA][CDHS]|Back)\\.png");
    }

    private static byte[] readFile(File f) {
        try (InputStream in = new FileInputStream(f)) {
            return in.readAllBytes();
        } catch (IOException e) {
            return null;
        }
    }
}