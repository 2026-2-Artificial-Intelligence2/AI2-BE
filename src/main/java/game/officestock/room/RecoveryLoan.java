package game.officestock.room;

import game.officestock.market.Market;
import game.officestock.player.PlayerWallet;

final class RecoveryLoan {
    private static final long ELIGIBLE_NET_WORTH_WON = 2_500_000;
    private static final long RECOVERY_TARGET_WON = 5_000_000;
    private static final long REQUIRED_SECONDS = 20;

    private long lowEquitySince = -1;

    long availableWon(PlayerWallet wallet, Market market, long second, long roundSeconds) {
        var balance = wallet.balance();
        if (balance.loanRepayWon() > 0) return 0;

        long netWorth = Settlement.netWorthWon(balance, Settlement.stockValueWon(wallet, market));
        if (netWorth > ELIGIBLE_NET_WORTH_WON) {
            lowEquitySince = -1;
            return 0;
        }
        if (lowEquitySince < 0) lowEquitySince = second;
        if (second * 2 < roundSeconds || second >= roundSeconds || second - lowEquitySince < REQUIRED_SECONDS) return 0;
        return RECOVERY_TARGET_WON - Math.max(netWorth, 0);
    }

    static boolean allowsBuy(Market market, String symbol, int leverage) {
        return leverage == 1 && !market.catalog().stock(symbol).derived();
    }
}
