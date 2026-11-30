package game.officestock.market;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

class PriceDriftTest {
    /** 흔들림 없이(volatilityScale 0) 한 틱 진행한 목표가. */
    private static long step(PriceDrift drift, SplittableRandom random) {
        return drift.advance(0, random);
    }

    @Test
    void 하한에_도달하면_시간만으로_반등하지_않고_새_호재로는_회복할_수_있다() {
        var random = new SplittableRandom(1);
        var drift = new PriceDrift(10_000, 0);
        drift.onTrade(10_000, 50);
        for (int tick = 0; tick < 100; tick++) {
            assertThat(step(drift, random)).isEqualTo(500);
        }
        drift.onNews(20, false, random);
        for (int tick = 0; tick < 100; tick++) step(drift, random);
        assertThat(step(drift, random)).isEqualTo(600);
    }

    @Test
    void 반대_방향_뉴스가_나오면_천천히_오르던_기세가_꺾인다() {
        var random = new SplittableRandom(3);
        var drift = new PriceDrift(10_000, 0.01);
        drift.onNews(20, false, 40, random);   // 천천히 오르는 +20% 뉴스
        for (int t = 0; t < 5; t++) step(drift, random);
        drift.onNews(-1, false, random);
        for (int t = 0; t < 80; t++) step(drift, random);
        // 끝까지 올랐다면 약 11,880원(+20% 뒤 −1%)인데, 꺾였으므로 한참 아래에 머문다.
        assertThat(step(drift, random)).isLessThan(11_000);
    }

    @Test
    void 같은_방향_뉴스는_기세를_꺾지_않는다() {
        var random = new SplittableRandom(3);
        var drift = new PriceDrift(10_000, 0.01);
        drift.onNews(20, false, 40, random);
        for (int t = 0; t < 5; t++) step(drift, random);
        drift.onNews(1, false, random);
        for (int t = 0; t < 80; t++) step(drift, random);
        assertThat(step(drift, random)).isGreaterThan(11_800);
    }
}
