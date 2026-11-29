package game.officestock.market;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.ToLongFunction;
import java.util.random.RandomGenerator;

/**
 * 종목 토론방. 가상의 개미들이 시세·뉴스·찌라시·큰 거래에 반응해 글을 올린다(구경만 한다).
 * 글은 미리 만든 문구 덱({@link CommunityDeck})에서 고르므로 플레이 중 비용이 없다. 같은 방이면 모두에게 같은 글이 보인다.
 *
 * 글이 오르는 때:
 * - 급등·급락: 30초 사이 ±4%(레버리지 종목은 배수만큼 더 크게) 넘게 움직이면 1~2개. 같은 종목·방향은 30초에 한 번.
 * - 속보: 호재·악재에 따라 2~3개(가장 크게 움직인 종목 하나).
 * - 찌라시: 1~2개.
 * - 큰 거래: 풀 주식의 1% 넘게(풀 3억이면 약 300만 원어치) 한 번에 사고팔면 1개. 같은 종목은 25초에 한 번.
 * - 장 마감 구간에 들어서면 2개.
 * - 그 밖에 14초 넘게 조용하면 잡담 1개(14~24초 간격).
 * 화면이 따라 읽을 수 있게 글과 글 사이는 적어도 3초 띄운다. 밀린 글이 25초 넘게 기다리면 버린다(이미 지난 이야기다).
 */
public final class Community {
    /** @param second 댓글이 달리는 판 경과 초. 화면은 이 시각이 지나야 보여 준다. */
    public record Reply(String author, String text, long second) {}

    /**
     * @param symbol 이야기하는 종목. 종목 없는 잡담이면 null
     * @param tone "up"(오름), "down"(내림), "none"
     * @param likes 추천 수. 화면은 글이 오른 뒤 30초에 걸쳐 이 수까지 늘려 보여 준다.
     */
    public record Post(int number, long second, String author, String symbol, String text, String tone,
                       int likes, List<Reply> replies) {}

    static final int CAST_SIZE = 18;
    static final int WINDOW_SECONDS = 30;
    static final double SWING_PERCENT = 4;
    static final long SWING_COOLDOWN_SECONDS = 30;
    static final double BIG_TRADE_SHARE = 0.01;
    static final long BIG_TRADE_COOLDOWN_SECONDS = 25;
    static final long QUIET_SECONDS = 14;
    /** 글과 글 사이 최소 간격(초). */
    static final long MIN_GAP_SECONDS = 3;
    /** 이보다 오래 밀린 글은 버린다. */
    static final long STALE_SECONDS = 25;
    /** 보관하는 글 수. 다시 접속하면 이만큼 받는다. */
    static final int KEEP = 120;

    private record Pending(long due, String situation, String symbol, double percent) {}

    private final CommunityDeck deck;
    private final StockCatalog listed;
    private final RandomGenerator random;
    /** 이번 판에 활동하는 글쓴이(덱에서 무작위로 CAST_SIZE명). */
    private final List<CommunityDeck.Author> cast;
    private final List<Post> posts = new ArrayList<>();
    private final List<Pending> pending = new ArrayList<>();
    private final Map<String, ArrayDeque<Long>> recentPrices = new HashMap<>();
    private final Map<String, Long> cooldownUntil = new HashMap<>();
    /** 최근에 쓴 문구(같은 말이 연달아 나오지 않게). */
    private final ArrayDeque<String> recentLines = new ArrayDeque<>();
    private long second;
    private long lastPostSecond;
    private long nextIdleSecond;
    private boolean closingAnnounced;

    public Community(CommunityDeck deck, StockCatalog listed, RandomGenerator random) {
        this.deck = deck;
        this.listed = listed;
        this.random = random;
        var shuffled = new ArrayList<>(deck.authors());
        for (int i = shuffled.size() - 1; i > 0; i--) java.util.Collections.swap(shuffled, i, random.nextInt(i + 1));
        var picked = new ArrayList<>(shuffled.subList(0, Math.min(CAST_SIZE, shuffled.size())));
        // 성격마다 한 명은 꼭 있게 한다(없으면 그 성격 문구를 쓸 사람이 없다).
        for (var type : CommunityDeck.TYPES) {
            if (picked.stream().noneMatch(a -> a.type().equals(type)))
                shuffled.stream().filter(a -> a.type().equals(type)).findFirst().ifPresent(picked::add);
        }
        cast = List.copyOf(picked);
        nextIdleSecond = 4;
    }

    /** number보다 뒤의 글(오래된 것부터). */
    public List<Post> postsAfter(int number) {
        return posts.stream().filter(p -> p.number() > number).toList();
    }

    public int lastNumber() {
        return posts.isEmpty() ? 0 : posts.getLast().number();
    }

    List<Post> posts() {
        return posts;
    }

    void onNews(Map<String, Integer> moves, long now) {
        moves.entrySet().stream().sorted((a, b) -> Integer.compare(Math.abs(b.getValue()), Math.abs(a.getValue())))
                .limit(1).forEach(move -> {
                    int count = 2 + random.nextInt(2);
                    for (int i = 0; i < count; i++) {
                        schedule(now + 1 + random.nextInt(10), move.getValue() >= 0 ? "newsGood" : "newsBad",
                                move.getKey(), 0);
                    }
                });
    }

    void onRumor(String symbol, long now) {
        int count = 1 + random.nextInt(2);
        for (int i = 0; i < count; i++) schedule(now + 1 + random.nextInt(6), "rumor", symbol, 0);
    }

    /** 뉴스 없이 크게 움직이기 시작했다(이유 없는 급등·급락). 1~2초 뒤부터 2~3개가 술렁인다. */
    void onMystery(String symbol, double percent, long now) {
        int count = 2 + random.nextInt(2);
        for (int i = 0; i < count; i++) schedule(now + 1 + random.nextInt(6), "mystery", symbol, percent);
    }

    /** 같은 테마 종목이 큰 뉴스를 따라 움직이기 시작했다. */
    void onTheme(String symbol, double percent, long now) {
        schedule(now + 2 + random.nextInt(5), "theme", symbol, percent);
    }

    /** @param buying 값이 올랐으면(산 거래) true */
    void onTrade(String symbol, long quantity, long poolShares, boolean buying, long now) {
        if (poolShares <= 0 || quantity < poolShares * BIG_TRADE_SHARE) return;
        if (!cool(symbol + ":trade", now, BIG_TRADE_COOLDOWN_SECONDS)) return;
        schedule(now + 1 + random.nextInt(3), buying ? "bigBuy" : "bigSell", symbol, 0);
    }

    void advance(long now, ToLongFunction<String> spot, boolean closing) {
        second = now;
        for (var stock : listed.stocks()) {
            var prices = recentPrices.computeIfAbsent(stock.id(), id -> new ArrayDeque<>());
            prices.addLast(spot.applyAsLong(stock.id()));
            if (prices.size() > WINDOW_SECONDS + 1) prices.removeFirst();
            if (prices.size() <= WINDOW_SECONDS) continue;
            double percent = (prices.getLast() - prices.getFirst()) * 100.0 / prices.getFirst();
            double threshold = SWING_PERCENT * (stock.derived() ? Math.abs(stock.leverage()) : 1);
            if (Math.abs(percent) < threshold) continue;
            String situation = percent > 0 ? "surge" : "plunge";
            if (!cool(stock.id() + ":" + situation, now, SWING_COOLDOWN_SECONDS)) continue;
            int count = 1 + random.nextInt(2);
            for (int i = 0; i < count; i++) schedule(now + random.nextInt(6), situation, stock.id(), percent);
        }
        if (closing && !closingAnnounced) {
            closingAnnounced = true;
            for (int i = 0; i < 2; i++) schedule(now + random.nextInt(8), "closing", randomSymbol(), 0);
        }
        if (now - lastPostSecond >= QUIET_SECONDS && now >= nextIdleSecond && pending.isEmpty()) {
            schedule(now, closing ? "closing" : "idle", randomSymbol(), 0);
        }
        pending.removeIf(p -> now - p.due() > STALE_SECONDS);
        if (!posts.isEmpty() && now - lastPostSecond < MIN_GAP_SECONDS) return;
        pending.sort((a, b) -> Long.compare(a.due(), b.due()));
        if (!pending.isEmpty() && pending.getFirst().due() <= now) write(pending.removeFirst(), now);
    }

    private boolean cool(String key, long now, long cooldown) {
        if (cooldownUntil.getOrDefault(key, Long.MIN_VALUE) > now) return false;
        cooldownUntil.put(key, now + cooldown);
        return true;
    }

    private void schedule(long due, String situation, String symbol, double percent) {
        pending.add(new Pending(Math.max(due, second), situation, symbol, percent));
    }

    private String randomSymbol() {
        var stocks = listed.stocks();
        return stocks.get(random.nextInt(stocks.size())).id();
    }

    private void write(Pending next, long now) {
        var byType = deck.lines().get(next.situation());
        var types = new ArrayList<>(byType.keySet());
        java.util.Collections.sort(types);
        String type = types.get(random.nextInt(types.size()));
        var author = pick(cast.stream().filter(a -> a.type().equals(type)).toList());
        String line = freshLine(byType.get(type));
        String symbol = line.contains(CommunityDeck.NAME) ? next.symbol() : null;
        String text = line.replace(CommunityDeck.PERCENT, String.format(Locale.ROOT, "%.1f%%", Math.abs(next.percent())));
        if (symbol != null) text = text.replace(CommunityDeck.NAME, listed.stock(symbol).name());
        String tone = switch (next.situation()) {
            case "surge", "newsGood", "bigBuy" -> "up";
            case "plunge", "newsBad", "bigSell" -> "down";
            case "mystery", "theme" -> next.percent() > 0 ? "up" : next.percent() < 0 ? "down" : "none";
            default -> "none";
        };
        boolean hot = !tone.equals("none");
        int likes = hot ? 3 + random.nextInt(58) : random.nextInt(21);
        var replies = new ArrayList<Reply>();
        // 댓글: 시세가 움직일 때 글은 90%가 2~5개, 잡담은 60%가 1~3개. 한 글에 같은 댓글은 두 번 달리지 않는다.
        int replyCount = random.nextDouble() < (hot ? 0.9 : 0.6) ? (hot ? 2 + random.nextInt(4) : 1 + random.nextInt(3)) : 0;
        long at = now;
        var used = new java.util.HashSet<String>();
        for (int i = 0; i < replyCount; i++) {
            at += 2 + random.nextInt(7);
            var pool = random.nextDouble() < 0.6 && hot ? deck.replies().get(tone) : deck.replies().get("any");
            var fresh = pool.stream().filter(candidate -> !used.contains(candidate)).toList();
            if (fresh.isEmpty()) break;
            String reply = pick(fresh);
            used.add(reply);
            var replier = pick(cast.stream().filter(a -> !a.equals(author)).toList());
            replies.add(new Reply(replier.name(), reply, at));
        }
        posts.add(new Post(lastNumber() + 1, now, author.name(), symbol, text, tone, likes, List.copyOf(replies)));
        if (posts.size() > KEEP) posts.removeFirst();
        lastPostSecond = now;
        nextIdleSecond = now + 14 + random.nextInt(11);
    }

    /** 최근 30개 안에 쓴 문구는 되도록 피한다. */
    private String freshLine(List<String> lines) {
        var fresh = lines.stream().filter(l -> !recentLines.contains(l)).toList();
        String line = pick(fresh.isEmpty() ? lines : fresh);
        recentLines.addLast(line);
        if (recentLines.size() > 30) recentLines.removeFirst();
        return line;
    }

    private <T> T pick(List<T> items) {
        return items.get(random.nextInt(items.size()));
    }

    /** 테스트용: 성격별 출연진 수. */
    Map<String, Long> castByType() {
        var counts = new LinkedHashMap<String, Long>();
        for (var a : cast) counts.merge(a.type(), 1L, Long::sum);
        return counts;
    }
}
