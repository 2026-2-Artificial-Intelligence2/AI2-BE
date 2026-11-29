package game.officestock.room;

import game.officestock.market.StockPool;
import game.officestock.player.PlayerWallet;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** 의자 춤: 부장님 시선, 면제권, 벌금. */
class ChairDanceTest {
    private static Patrol seated(UUID player) {
        var patrol = new Patrol();
        patrol.start(List.of(player));
        return patrol;
    }

    @Test
    void 자리에_앉은_부장님은_예고_1초_뒤_3초_동안만_사무실을_본다() {
        var player = UUID.randomUUID();
        var patrol = seated(player);
        var seat = patrol.seats.get(player);
        var seen = new StringBuilder();
        for (long second = 0; second < 60; second++) {
            patrol.updateGlance(second);
            seen.append(switch (patrol.glance) { case NONE -> '.'; case WARN -> 'w'; case LOOK -> 'L'; });
            assertThat(patrol.sees(seat)).isEqualTo(patrol.glance == Patrol.Glance.LOOK);
        }
        // 60초 안에 고개 들기가 두 번 이상, 늘 "w" 한 칸 뒤 "LLL".
        assertThat(seen.toString()).contains("wLLL");
        assertThat(seen.toString().split("wLLL", -1).length - 1).isGreaterThanOrEqualTo(2);
        assertThat(seen.toString()).doesNotContain(".L").doesNotContain("LLLL");
    }

    @Test
    void 안_들키고_3초_추면_면제권을_채우고_들키면_춤이_멈추고_불려_간다() {
        var player = UUID.randomUUID();
        var patrol = seated(player);
        var seat = patrol.seats.get(player);
        seat.dancing = true;
        int filled = 0;
        boolean caught = false;
        for (long second = 0; second < 40 && !caught; second++) {
            filled += patrol.watchDancers(second, second / 2).size();
            caught = !patrol.justCaughtDancing.isEmpty();
        }
        assertThat(filled).isGreaterThanOrEqualTo(3);             // 처음 고개 들기 전 10초 넘게 안전하다
        assertThat(caught).isTrue();
        assertThat(seat.dancing).isFalse();
        assertThat(seat.view).isEqualTo(Patrol.View.MEETING);
        assertThat(seat.meetingReason).isEqualTo("dance");
        assertThat(patrol.justCalled).containsExactly(player);
    }

    @Test
    void 점심시간에는_부장님이_없어_아무도_못_본다() {
        var player = UUID.randomUUID();
        var patrol = seated(player);
        var seat = patrol.seats.get(player);
        patrol.setAway(true, 0);
        seat.dancing = true;
        for (long second = 0; second < 60; second++) patrol.watchDancers(second, second / 2);
        assertThat(patrol.justCaughtDancing).isEmpty();
        assertThat(seat.dancing).isTrue();
    }

    @Test
    void 면제권이_있으면_다음_매매_수수료가_0원이고_한_장_준다() {
        var wallet = new PlayerWallet(10_000_000, 20);
        assertThat(wallet.addFeeWaiver(2)).isTrue();
        assertThat(wallet.addFeeWaiver(2)).isTrue();
        assertThat(wallet.addFeeWaiver(2)).isFalse();             // 최대 2장
        var pool = new StockPool(10_000, 100_000_000);
        assertThat(wallet.buy("A", pool, 10).feeWon()).isZero();
        assertThat(wallet.sell("A", pool, 10).feeWon()).isZero();
        assertThat(wallet.feeWaivers()).isZero();
        assertThat(wallet.buy("A", pool, 10).feeWon()).isPositive();
    }

    @Test
    void 벌금은_현금에서_내고_모자라면_있는_만큼만_낸다() {
        var wallet = new PlayerWallet(20_000, 20);
        assertThat(wallet.penalize(30_000)).isEqualTo(20_000);
        assertThat(wallet.penalize(30_000)).isZero();
    }
}
