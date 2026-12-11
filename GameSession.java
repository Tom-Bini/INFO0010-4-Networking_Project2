import java.util.ArrayList;

/**
 * GameSession - the state of one game of Blackjack (deck, bankroll, hands,
 * current bet) and the Blackjack Protocol (BP v2) logic.
 *
 * A GameSession belongs to a {@link Session}, so it survives the many short
 * HTTP connections and WebSocket reconnections of the player. handle() receives
 * one BP request (the text of one WebSocket message) and returns the BP response.
 *
 * The same game may be reached by two threads (two tabs of the same player):
 * every public method is synchronized, so requests are applied one at a time.
 */
public class GameSession {

    /** Bankroll of a new game. */
    static final long STARTING_BANKROLL = 100;

    /** False once the game is over (GAME OVER or QUIT). */
    private boolean running = true;
    /** Response being built for the current request (null: no response). */
    private String response;
    /** Chips of the player. The bet is deducted when a round starts. */
    private long bankroll = STARTING_BANKROLL;
    /** Best bankroll after a settled round, -1 while no round has been settled. */
    private long bestBankroll = -1;
    /** True between a successful BET and the settlement of the round. */
    private boolean roundInProgress = false;
    /** The 52-card deck of this game (never reshuffled). */
    private final Deck deck;
    /** Cards of the player in the current round. */
    private Hand clientHand;
    /** Cards of the dealer (the house) in the current round. */
    private Hand dealerHand;
    /** Bet of the current round. */
    private long amount;

    /** Prepares a game: new shuffled deck and a bankroll of 100. */
    public GameSession() {
        deck = new Deck();
    }

    /**
     * Handles one BP request and returns the response.
     *
     * A request is a single line: "BET amount", "HIT", "STAND", "BANK", "STATUS"
     * or "QUIT", words separated by exactly one space. A trailing CRLF (the BP
     * message terminator of the first assignment) is tolerated; anything else
     * (extra spaces, lower case, several lines, unknown command) is answered "WRONG".
     *
     * @param request text of the WebSocket message
     * @return the response lines separated by CRLF, or null for a valid QUIT
     *         and for any request received once the game is over (possible with
     *         two tabs of the same player: the other tab then reconnects to the new game)
     */
    public synchronized String handle(String request) {
        response = null;
        if (!running) {
            return null;
        }
        request = request.replaceAll("(\r\n)+$", ""); // optional BP terminator
        String[] parts = request.split(" ", -1);      // -1: keep empty words ("HIT " -> WRONG)
        switch (parts[0]) {
            case "BET"    -> handleBet(parts);
            case "HIT"    -> handleHit(parts);
            case "STAND"  -> handleStand(parts);
            case "BANK"   -> handleBank(parts);
            case "STATUS" -> handleStatus(parts);
            case "QUIT"   -> handleQuit(parts);
            default       -> send("WRONG");
        }
        return response;
    }

    /** @return false once the game is over (GAME OVER sent or QUIT received) */
    public synchronized boolean isRunning() { return running; }

    /** @return the current bankroll (the bet of a round in progress is already deducted) */
    public synchronized long getBankroll() { return bankroll; }

    /** @return the best bankroll reached after a settled round, or -1 if no round was settled */
    public synchronized long getBestBankroll() { return bestBankroll; }

    /** Stores the response: the lines joined with CRLF. */
    private void send(String... lines) {
        response = String.join("\r\n", lines);
    }

    /**
     * Handles "STATUS" (BP v2): the hands of the round in progress (dealer's
     * second card hidden), or "NO ACTIVE ROUND". Used by the page to resume a game.
     */
    private void handleStatus(String[] parts) {
        if (parts.length != 1) { send("WRONG"); return; }
        if (!roundInProgress) { send("NO ACTIVE ROUND"); return; }
        send(clientHand.format("PLAYER", false), dealerHand.format("DEALER", true));
    }

    /**
     * Handles "BET amount": validates the bet, starts a new round and deals.
     *
     * Checks, in this order:
     *   1. exactly two words ("BET" and an amount)                -> else "WRONG";
     *   2. amount is a strictly positive integer without leading 0 -> else "INVALID BET";
     *   3. amount does not exceed the bankroll                     -> else "INSUFFICIENT FUNDS";
     *   4. no round is in progress                                 -> else "ROUND IN PROGRESS".
     *
     * On success the bet is deducted, two cards are dealt to each side and the
     * hands are returned with the dealer's second card hidden. A natural
     * Blackjack settles the round at once: BLACKJACK (pays 3:2, rounded down),
     * PUSH 0 (both naturals) or LOSE (dealer natural only).
     */
    private void handleBet(String[] parts) {
        if (parts.length != 2) {
            send("WRONG");
            return;
        }
        if (!parts[1].matches("[1-9][0-9]*")) { // strictly positive, no leading zero
            send("INVALID BET");
            return;
        }
        long newAmount;
        try {
            newAmount = Long.parseLong(parts[1]);
        } catch (NumberFormatException e) {
            send("INSUFFICIENT FUNDS"); // too large for a long: certainly above the bankroll
            return;
        }
        if (newAmount > bankroll) {
            send("INSUFFICIENT FUNDS");
            return;
        }
        if (roundInProgress) {
            send("ROUND IN PROGRESS");
            return;
        }

        // the bet is accepted: start the round
        amount = newAmount;
        roundInProgress = true;
        bankroll -= amount;
        clientHand = new Hand(deck);
        dealerHand = new Hand(deck);

        ArrayList<String> reply = new ArrayList<>();
        reply.add(clientHand.format("PLAYER", false));

        boolean playerNatural = clientHand.isNatural();
        boolean dealerNatural = dealerHand.isNatural();

        if (!playerNatural && !dealerNatural) {
            reply.add(dealerHand.format("DEALER", true)); // second card stays hidden
            send(reply.toArray(new String[0]));
            return;
        }

        // round settled on the deal: the dealer's hand is revealed
        reply.add(dealerHand.format("DEALER", false));
        if (playerNatural && dealerNatural) {
            reply.add("PUSH 0");
            bankroll += amount;            // bet returned
        } else if (playerNatural) {
            long gain = amount * 3 / 2;    // 3:2, rounded down
            reply.add("BLACKJACK " + gain);
            bankroll += amount + gain;     // bet back + winnings
        } else {
            reply.add("LOSE " + amount);   // bet already deducted
        }
        endRound(reply);
    }

    /**
     * Handles "HIT": gives one more card to the player.
     *   - total below 21: the new hands (dealer still hidden);
     *   - total of 21: the player's turn ends, the dealer plays (as a STAND);
     *   - total above 21: dealer revealed without drawing, "LOSE";
     *   - the card drawn was the last one of the deck: settled as a STAND.
     */
    private void handleHit(String[] parts) {
        if (!roundInProgress) {
            send("NO ACTIVE ROUND");
            return;
        }
        if (parts.length != 1) {
            send("WRONG");
            return;
        }

        if (!clientHand.draw()) { // deck empty: behave as a stand
            dealerPlaysAndSettle();
            return;
        }

        int total = clientHand.total();

        if (total > 21) {
            // bust: the dealer's hidden card is revealed but the dealer draws nothing
            ArrayList<String> reply = new ArrayList<>();
            reply.add(clientHand.format("PLAYER", false));
            reply.add(dealerHand.format("DEALER", false));
            reply.add("LOSE " + amount);
            endRound(reply);
        } else if (total == 21 || deck.numberCard() == 0) {
            dealerPlaysAndSettle(); // 21 reached or no card left: the turn ends
        } else {
            send(clientHand.format("PLAYER", false), dealerHand.format("DEALER", true));
        }
    }

    /** Handles "STAND": the dealer plays and the round is settled. */
    private void handleStand(String[] parts) {
        if (!roundInProgress) {
            send("NO ACTIVE ROUND");
            return;
        }
        if (parts.length != 1) {
            send("WRONG");
            return;
        }
        dealerPlaysAndSettle();
    }

    /**
     * The dealer reveals its hidden card and draws while its total is 16 or less
     * (and cards remain), then the totals are compared:
     * WIN amount (dealer busts or lower total), PUSH 0 (same total) or LOSE amount.
     * Bankroll (the bet was deducted at BET time): WIN +2*amount, PUSH +amount, LOSE +0.
     */
    private void dealerPlaysAndSettle() {
        while (dealerHand.total() <= 16 && dealerHand.draw()) {
            // fixed dealer strategy: hit on 16 or less, stand on 17 or more
        }

        int player = clientHand.total();
        int dealer = dealerHand.total();

        ArrayList<String> reply = new ArrayList<>();
        reply.add(clientHand.format("PLAYER", false));
        reply.add(dealerHand.format("DEALER", false));

        if (dealer > 21 || player > dealer) {
            reply.add("WIN " + amount);
            bankroll += 2 * amount;
        } else if (player == dealer) {
            reply.add("PUSH 0");
            bankroll += amount;
        } else {
            reply.add("LOSE " + amount);
        }
        endRound(reply);
    }

    /**
     * Ends a settled round: records the best bankroll, then sends the reply,
     * completed by "GAME OVER" and "BANKROLL amount" if the game is over
     * (bankroll at zero, or fewer than 4 cards left for a new round).
     */
    private void endRound(ArrayList<String> reply) {
        roundInProgress = false;
        bestBankroll = Math.max(bestBankroll, bankroll);

        if (bankroll <= 0 || deck.numberCard() < 4) {
            reply.add("GAME OVER");
            reply.add("BANKROLL " + bankroll);
            running = false;
        }
        send(reply.toArray(new String[0]));
    }

    /** Handles "BANK": the current bankroll. Allowed at any time. */
    private void handleBank(String[] parts) {
        if (parts.length != 1) {
            send("WRONG");
            return;
        }
        send("BANKROLL " + bankroll);
    }

    /**
     * Handles "QUIT": ends the game at the client's request, at any time (the
     * bet of a round in progress is lost). No reply: the WebSocket is closed.
     */
    private void handleQuit(String[] parts) {
        if (parts.length != 1) {
            send("WRONG");
            return;
        }
        running = false;
    }
}
