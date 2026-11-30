package game.officestock.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** 변화구: 후속 보도, 천천히 오르는 뉴스, 관련주 확산, 이유 없는 급등. */
class TwistsTest {
    private static StockCatalog stocks;
    private static NewsCatalog news;
    private static TwistCatalog twists;
    private static CommunityDeck deck;

    @BeforeAll
    static void load() throws IOException {
        var json = new ObjectMapper();
        try (var s = TwistsTest.class.getResourceAsStream("/market/stocks.json");
             var n = TwistsTest.class.getResourceAsStream("/market/news.json");
             var t = TwistsTest.class.getResourceAsStream("/market/twists.json");
             var c = TwistsTest.class.getResourceAsStream("/market/community.json")) {
            stocks = json.readValue(s, StockCatalog.class);
            news = json.readValue(n, NewsCatalog.class).checkAgainst(stocks);
            twists = json.readValue(t, TwistCatalog.class).checkAgainst(stocks);
            deck = json.readValue(c, CommunityDeck.class);
        }
    }

    @Test
    void 천천히_오르는_뉴스는_처음엔_30퍼센트만_움직이고_나머지는_계단처럼_따라간다() {
        var drift = new PriceDrift(10_000, 0);
        var random = new SplittableRandom(1);
        assertThat(drift.onNews(10, false, 30, random)).isEqualTo(PriceDrift.Reaction.SLOW);
        long first = drift.advance(1, random);
        assertThat(first).isBetween(10_250L, 10_350L);       // 약 +3%
        long last = first;
        for (int i = 0; i < 40; i++) last = drift.advance(1, random);
        assertThat(last / 10_000.0).isCloseTo(1.10, within(0.005));
    }

    @Test
    void 글라이드는_정한_틱_동안_고르게_나눠_움직인다() {
        var drift = new PriceDrift(10_000, 0);
        var random = new SplittableRandom(2);
        drift.glidePercent(-20, 4);
        long[] seen = new long[4];
        for (int i = 0; i < 4; i++) seen[i] = drift.advance(1, random);
        assertThat(seen).isSortedAccordingTo((a, b) -> Long.compare(b, a));
        assertThat(seen[3]).isEqualTo(8_000L);
    }

    @Test
    void 모든_업종이_테마에_들어_있다() {
        for (var stock : stocks.stocks()) {
            if (!stock.derived()) assertThat(twists.themeOf(stock.sector())).as(stock.id()).isNotNull();
        }
    }

    @Test
    void 약세_종목의_추가_하락은_가끔_발생하고_한_판에_한_번만_공개된다() {
        var listed = new StockCatalog(List.of(
                new StockCatalog.Stock("A", "에이", 10_000, 10_000, 0, List.of(), null, null, "업종")));
        var adverseNews = new NewsCatalog(List.of(new NewsCatalog.Card("A", -2, null, "악재", null)),
                new NewsCatalog.Rumors(List.of("{name} 좋다"), List.of("{name} 나쁘다"))).checkAgainst(listed);
        int selloffs = 0;
        for (long seed = 0; seed < 24; seed++) {
            var market = new Market(listed, adverseNews, new SplittableRandom(seed), 140);
            market.attachTwists(twists);
            market.pool("A").moveToward(2_000, 1);
            market.recordTrade("A", 20_000, 1);
            for (long tick = 1; tick < 140; tick++) {
                long before = market.spotPrice("A");
                int nextArticle = market.history().size();
                market.advance(tick);
                for (var item : market.history().subList(nextArticle, market.history().size())) {
                    if (!item.headline().contains("매도세 이어지며 낙폭 확대")) continue;
                    assertThat(item.kind()).isEqualTo("followup");
                    assertThat(market.movesOf(item.number()).get("A")).isBetween(-8, -4);
                    assertThat(market.spotPrice("A")).isLessThan(before);
                    selloffs++;
                }
            }
            assertThat(market.history().stream().filter(item -> item.headline().contains("매도세 이어지며 낙폭 확대")))
                    .hasSizeLessThanOrEqualTo(1);
        }
        assertThat(selloffs).isBetween(1, 23);
    }

    @Test
    void 여러_판을_돌리면_후속_보도와_이유_기사와_술렁이는_토론방이_나온다() {
        int followUps = 0, explained = 0, mystery = 0, theme = 0;
        for (long seed = 0; seed < 30; seed++) {
            var random = new SplittableRandom(seed);
            var listed = stocks.pick(12, random).deepened(3);
            var market = new Market(listed, news.restrictTo(listed), random, 900, false);
            var community = new Community(deck, listed, random);
            market.attachCommunity(community);
            market.attachTwists(twists);
            for (long t = 1; t < 900; t++) market.advance(t);
            for (var item : market.history()) {
                if (item.kind().equals("followup")) {
                    followUps++;
                    assertThat(item.headline()).contains("[후속]").doesNotContain("{name}");
                    assertThat(market.movesOf(item.number())).hasSize(1);
                }
                if (item.headline().contains("급등") || item.headline().contains("급락")) explained++;
            }
            mystery += (int) community.posts().stream().filter(p -> deck.lines().get("mystery").values().stream()
                    .flatMap(java.util.List::stream).anyMatch(l -> p.text().endsWith(l.substring(l.indexOf(' ') + 1)))).count();
            theme += (int) community.posts().stream().filter(p -> deck.lines().get("theme").values().stream()
                    .flatMap(java.util.List::stream).anyMatch(l -> p.text().endsWith(l.substring(l.indexOf(' ') + 1)))).count();
        }
        // 15분에 속보 20개쯤 × 25% → 판당 후속 2~6개.
        assertThat(followUps).isBetween(30, 200);
        assertThat(explained).isGreaterThan(3);
        assertThat(mystery).isGreaterThan(10);
        assertThat(theme).isGreaterThan(5);
    }
}
