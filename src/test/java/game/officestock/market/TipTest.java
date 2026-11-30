package game.officestock.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;

/** 특명 업무의 기밀 정보는 알려 준 방향으로 움직여야 한다(찌라시 선반영 뒤 되돌림이 없다). */
class TipTest {
    @Test
    void 기밀_정보로_알려_준_종목은_다음_속보에_그_방향으로_움직인다() throws Exception {
        var json = new ObjectMapper();
        StockCatalog stocks;
        NewsCatalog news;
        TwistCatalog twists;
        try (var s = getClass().getResourceAsStream("/market/stocks.json");
             var n = getClass().getResourceAsStream("/market/news.json");
             var t = getClass().getResourceAsStream("/market/twists.json")) {
            stocks = json.readValue(s, StockCatalog.class);
            news = json.readValue(n, NewsCatalog.class).checkAgainst(stocks);
            twists = json.readValue(t, TwistCatalog.class);
        }
        int right = 0, total = 0;
        for (int game = 0; game < 40; game++) {
            var random = new SplittableRandom(game);
            var listed = stocks.pick(12, random);
            var market = new Market(listed, news.restrictTo(listed), random, 600);
            market.attachTwists(twists);
            Market.Tip tip = null;
            long before = 0, checkAt = -1;
            for (long tick = 1; tick <= 560; tick++) {
                if (tip == null && checkAt < 0) {
                    var peek = market.nextNewsTip(tick);
                    if (peek != null && peek.inSeconds() == 2) {
                        tip = peek;
                        before = market.spotPrice(tip.symbol());
                        checkAt = tick + 2 + 5;   // 발표 5초 뒤
                    }
                }
                market.advance(tick);
                if (tick == checkAt) {
                    long after = market.spotPrice(tip.symbol());
                    total++;
                    if (tip.up() ? after > before : after < before) right++;
                    tip = null;
                    checkAt = Long.MAX_VALUE;   // 판마다 한 번만 본다
                }
            }
        }
        assertThat(total).isGreaterThanOrEqualTo(30);
        assertThat((double) right / total).as(right + "/" + total).isGreaterThanOrEqualTo(0.95);
    }
}
