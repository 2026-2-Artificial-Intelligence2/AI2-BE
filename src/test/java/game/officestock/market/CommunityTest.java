package game.officestock.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 종목 토론방: 실제 community.json으로 상황마다 글이 오르는지 본다. */
class CommunityTest {
    private static CommunityDeck deck;
    private static final StockCatalog STOCKS = new StockCatalog(List.of(
            new StockCatalog.Stock("MINT", "민트전자", 10_000, 100_000, 0.001, List.of(), null, null, "식품"),
            new StockCatalog.Stock("MOON", "달나라", 20_000, 100_000, 0.001, List.of(), null, null, "우주")));

    @BeforeAll
    static void load() throws IOException {
        try (var in = CommunityTest.class.getResourceAsStream("/market/community.json")) {
            deck = new ObjectMapper().readValue(in, CommunityDeck.class);
        }
    }

    private static Community community(long seed) {
        return new Community(deck, STOCKS, new SplittableRandom(seed));
    }

    /** 가격을 고정한 채 seconds초 흘린다. */
    private static void run(Community c, long from, long seconds, Map<String, Long> prices, boolean closing) {
        for (long s = from; s < from + seconds; s++) c.advance(s, prices::get, closing);
    }

    @Test
    void 출연진은_성격마다_한_명_이상이다() {
        for (long seed = 0; seed < 20; seed++) {
            assertThat(community(seed).castByType().keySet()).containsExactlyInAnyOrderElementsOf(CommunityDeck.TYPES);
        }
    }

    @Test
    void 조용하면_잡담이_가끔_오른다() {
        var c = community(1);
        run(c, 0, 120, Map.of("MINT", 10_000L, "MOON", 20_000L), false);
        // 12초 넘게 조용하면 8~18초 간격으로: 2분에 5~10개쯤.
        assertThat(c.posts()).hasSizeBetween(4, 12);
        assertThat(c.posts()).allSatisfy(p -> {
            assertThat(p.text()).doesNotContain("{name}", "{pct}");
            assertThat(p.tone()).isEqualTo("none");
        });
    }

    @Test
    void 급등하면_그_종목_글이_우르르_오른다() {
        var c = community(2);
        var prices = new HashMap<>(Map.of("MINT", 10_000L, "MOON", 20_000L));
        run(c, 0, 31, prices, false);
        int before = c.posts().size();
        prices.put("MINT", 10_600L);   // +6%
        run(c, 31, 8, prices, false);
        var surge = c.posts().subList(before, c.posts().size()).stream()
                .filter(p -> "MINT".equals(p.symbol()) && p.tone().equals("up")).toList();
        assertThat(surge).hasSizeBetween(2, 3);
        assertThat(surge).allSatisfy(p -> assertThat(p.text()).contains("민트전자"));
    }

    @Test
    void 속보와_찌라시에_반응한다() {
        var c = community(3);
        var prices = Map.of("MINT", 10_000L, "MOON", 20_000L);
        c.onNews(Map.of("MOON", -8), 0);
        c.onRumor("MINT", 0);
        run(c, 0, 15, prices, false);
        assertThat(c.posts()).anySatisfy(p -> {
            assertThat(p.symbol()).isEqualTo("MOON");
            assertThat(p.tone()).isEqualTo("down");
            assertThat(p.text()).contains("달나라");
        });
        assertThat(c.posts()).anySatisfy(p -> assertThat(p.symbol()).isEqualTo("MINT"));
    }

    @Test
    void 큰_거래만_글이_되고_한_초에_두_개까지만_오른다() {
        var c = community(4);
        c.onTrade("MINT", 100, 100_000, true, 0);        // 0.1%: 조용히 지나간다
        c.onTrade("MOON", 5_000, 100_000, false, 0);     // 5%: 글 하나
        c.onNews(Map.of("MINT", 10, "MOON", 9), 0);       // 4~8개가 10초 안에 몰린다
        long maxPerSecond = 0;
        var prices = Map.of("MINT", 10_000L, "MOON", 20_000L);
        for (long s = 0; s < 20; s++) {
            int before = c.posts().size();
            c.advance(s, prices::get, false);
            maxPerSecond = Math.max(maxPerSecond, c.posts().size() - before);
        }
        assertThat(maxPerSecond).isLessThanOrEqualTo(Community.MAX_PER_SECOND);
        assertThat(c.posts()).anySatisfy(p -> assertThat(p.tone()).isEqualTo("down"));
        assertThat(c.postsAfter(2)).allSatisfy(p -> assertThat(p.number()).isGreaterThan(2));
    }

    @Test
    void 덱에_종목_이름_없는_종목_문구가_있으면_서버가_뜨지_않는다() {
        var lines = new HashMap<>(deck.lines());
        lines.put("surge", Map.of("hype", List.of("가즈아")));
        assertThatThrownBy(() -> new CommunityDeck(deck.authors(), lines, deck.replies()))
                .hasMessageContaining("{name}");
    }
}
