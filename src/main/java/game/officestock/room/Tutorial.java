package game.officestock.room;

import java.util.Map;

/** One server-owned lesson for an unranked solo room. Mutated under the lobby lock. */
final class Tutorial {
    enum Step {
        WORK, OPEN_MARKET, SELECT_STOCK, BUY, HOLDINGS, RUMOR, NEWS, BOSS,
        WORK_AGAIN, LOOK, REOPEN_MARKET, SELL, TRADES, DONE
    }

    Step step = Step.WORK;
    boolean paused = true;
    boolean eventReady;
    long resumedAt;
    String symbol = "";

    void resume(long tick) {
        paused = false;
        resumedAt = tick;
    }

    void next() {
        step = Step.values()[step.ordinal() + 1];
        paused = true;
        eventReady = false;
    }

    Map<String, Object> snapshot() {
        return Map.of("step", step.name(), "paused", paused, "symbol", symbol, "eventReady", eventReady);
    }

    boolean allows(String command) {
        if (command.equals("NEWS HISTORY") || command.equals("DANCE OFF")) return true;
        if (paused) return false;
        return switch (step) {
            case WORK, WORK_AGAIN -> command.startsWith("WORK ");
            case OPEN_MARKET, BOSS, REOPEN_MARKET -> command.equals("SWITCH");
            case BUY -> command.equals("BUY " + symbol + " 1");
            case SELL -> command.equals("SELL " + symbol + " 1");
            case LOOK -> command.equals("DANCE ON");
            default -> false;
        };
    }
}
