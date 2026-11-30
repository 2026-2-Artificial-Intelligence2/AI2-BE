package game.officestock.market;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.random.RandomGenerator;
import java.util.regex.Pattern;

/**
 * 종목 목록. 종목을 추가할 때는 resources/market/stocks.json에 항목을 하나 더하면 된다.
 * 뉴스는 news.json에 따로 있다(NewsCatalog). 서버가 시작할 때 한 번 읽고 검증하며,
 * 잘못된 항목이 있으면 서버가 뜨지 않는다.
 */
public record StockCatalog(List<Stock> stocks) {
    private static final Pattern ID = Pattern.compile("[A-Z0-9_]{1,16}");

    /**
     * @param id 주문·시세 메시지에 쓰는 고정 코드(영문 대문자·숫자·밑줄). 화면에 보이지 않는다.
     * @param name 화면과 뉴스에 보이는 이름
     * @param startPriceWon 시작 기준가. 적정가는 이 값의 1/10~10배 안에서 움직인다.
     * @param poolShares 풀의 주식 수. 클수록 큰 주문에도 가격이 덜 밀린다.
     * @param volatilityPerSecond 평소 흔들림의 초당 표준편차(0.01 = 1%)
     * @param story 출근 전 주가 흐름(선택). 구간을 순서대로 이어 붙여 차트의 과거 봉을 만들고, 마지막은 시작가에 닿는다.
     * @param underlying 레버리지·인버스 종목이면 기초 종목 코드(아니면 null). 뉴스·흔들림·story는 기초 종목을 따른다.
     * @param leverage 레버리지 배수(예: 3, 2, -1 인버스). underlying이 있을 때만 쓴다.
     * @param sector 업종(예: "은행", "항공"). 시세표에 보여 외부 뉴스가 어떤 종목에 닿는지 읽게 한다.
     *               일반 종목은 꼭 적고, 레버리지 종목은 비워 두면 기초 종목의 업종을 따른다.
     */
    public record Stock(String id, String name, long startPriceWon, long poolShares,
                        double volatilityPerSecond, List<StorySegment> story, String underlying, Double leverage,
                        String sector) {
        public Stock {
            story = story == null ? List.of() : List.copyOf(story);
            if (sector != null && sector.isBlank()) sector = null;
        }

        public Stock(String id, String name, long startPriceWon, long poolShares, double volatilityPerSecond,
                     List<StorySegment> story, String underlying, Double leverage) {
            this(id, name, startPriceWon, poolShares, volatilityPerSecond, story, underlying, leverage, null);
        }

        public Stock(String id, String name, long startPriceWon, long poolShares, double volatilityPerSecond) {
            this(id, name, startPriceWon, poolShares, volatilityPerSecond, List.of(), null, null);
        }

        public Stock(String id, String name, long startPriceWon, long poolShares, double volatilityPerSecond,
                     List<StorySegment> story) {
            this(id, name, startPriceWon, poolShares, volatilityPerSecond, story, null, null);
        }

        /** 레버리지·인버스 종목인가. */
        public boolean derived() {
            return underlying != null;
        }
    }

    /**
     * 출근 전 흐름의 한 구간.
     * @param candles 이 구간의 10초 봉 개수
     * @param changePercent 구간 처음부터 끝까지의 변화율(%)
     * @param volatility 봉 하나의 흔들림(표준편차, 0.005 = 0.5%)
     * @param note 차트에 "지난 소식"으로 표시할 설명(선택)
     */
    public record StorySegment(int candles, double changePercent, double volatility, String note) {}

    /** 출근 전 흐름의 최대 길이(10초 봉 개수). 360개면 1시간. */
    public static final int MAX_STORY_CANDLES = 360;

    public StockCatalog {
        if (stocks == null || stocks.isEmpty()) throw invalid("종목이 하나 이상 필요합니다.");
        stocks = List.copyOf(stocks);
        var ids = new HashSet<String>();
        var names = new HashSet<String>();
        for (var s : stocks) {
            if (s.id() == null || !ID.matcher(s.id()).matches())
                throw invalid("종목 코드는 영문 대문자·숫자·밑줄 1~16자여야 합니다: " + s.id());
            if (!ids.add(s.id())) throw invalid("종목 코드가 겹칩니다: " + s.id());
            if (s.name() == null || s.name().isBlank()) throw invalid(s.id() + ": 이름이 비었습니다.");
            if (!names.add(s.name())) throw invalid("종목 이름이 겹칩니다: " + s.name());
            if (!s.derived() && s.sector() == null) throw invalid(s.id() + ": 업종(sector)을 적어야 합니다.");
            if (s.sector() != null && s.sector().length() > 12) throw invalid(s.id() + ": 업종은 12자 이내여야 합니다.");
            if (s.startPriceWon() < 10) throw invalid(s.id() + ": 시작 기준가는 10원 이상이어야 합니다.");
            if (s.poolShares() < 10) throw invalid(s.id() + ": 풀 주식 수는 10주 이상이어야 합니다.");
            Math.multiplyExact(s.startPriceWon(), s.poolShares());
            if (!(s.volatilityPerSecond() >= 0 && s.volatilityPerSecond() < 0.2))
                throw invalid(s.id() + ": 흔들림은 0 이상 0.2 미만이어야 합니다.");
            int storyCandles = 0;
            for (var seg : s.story()) {
                if (seg.candles() < 1) throw invalid(s.id() + ": story 구간의 candles는 1 이상이어야 합니다.");
                if (!(seg.changePercent() > -100)) throw invalid(s.id() + ": story 구간의 changePercent는 -100보다 커야 합니다.");
                if (!(seg.volatility() >= 0 && seg.volatility() < 0.1))
                    throw invalid(s.id() + ": story 구간의 volatility는 0 이상 0.1 미만이어야 합니다.");
                if (seg.note() != null && seg.note().length() > 40)
                    throw invalid(s.id() + ": story 구간의 note는 40자 이내여야 합니다.");
                storyCandles += seg.candles();
            }
            if (storyCandles > MAX_STORY_CANDLES)
                throw invalid(s.id() + ": story는 모두 합쳐 " + MAX_STORY_CANDLES + "봉(1시간)까지입니다.");
        }
        for (var s : stocks) {
            if (!s.derived()) {
                if (s.leverage() != null) throw invalid(s.id() + ": leverage는 underlying과 함께 써야 합니다.");
                continue;
            }
            var base = stocks.stream().filter(b -> b.id().equals(s.underlying())).findFirst()
                    .orElseThrow(() -> invalid(s.id() + ": 없는 기초 종목입니다: " + s.underlying()));
            if (base.derived()) throw invalid(s.id() + ": 레버리지 종목의 기초 종목은 일반 종목이어야 합니다.");
            if (s.leverage() == null || s.leverage() == 0 || s.leverage() == 1 || Math.abs(s.leverage()) > 5)
                throw invalid(s.id() + ": leverage는 0과 1이 아니고 -5~5 사이여야 합니다(예: 3, 2, -1).");
            if (!s.story().isEmpty()) throw invalid(s.id() + ": 레버리지 종목은 story를 쓰지 않습니다(기초 종목을 따릅니다).");
        }
    }

    /** 화면에 보일 업종. 레버리지 종목이 비워 두었으면 기초 종목의 업종을 쓴다. */
    public String sectorOf(Stock stock) {
        if (stock.sector() != null || !stock.derived()) return stock.sector();
        var base = stock(stock.underlying());
        return base == null ? null : base.sector();
    }

    public Stock stock(String id) {
        return stocks.stream().filter(s -> s.id().equals(id)).findFirst().orElse(null);
    }

    /**
     * 이번 판에 상장할 종목. 일반 종목 가운데 count개를 무작위로 고르고, 기초 종목이 뽑힌 레버리지·인버스 종목을 더한다.
     * 순서는 stocks.json 순서를 따른다. count가 0 이하이거나 일반 종목 수 이상이면 전부 쓴다.
     */
    public StockCatalog pick(int count, RandomGenerator random) {
        var plain = new ArrayList<>(stocks.stream().filter(s -> !s.derived()).toList());
        if (count <= 0 || count >= plain.size()) return this;
        Collections.shuffle(plain, random);
        var chosen = new HashSet<String>();
        for (var stock : plain.subList(0, count)) chosen.add(stock.id());
        return new StockCatalog(stocks.stream()
                .filter(s -> chosen.contains(s.derived() ? s.underlying() : s.id())).toList());
    }

    /** 레버리지·인버스 상품을 합쳐 최대 limit개를 뽑고 목록 순서를 유지한다. */
    public StockCatalog limitDerived(int limit, RandomGenerator random) {
        var candidates = new ArrayList<>(stocks.stream().filter(Stock::derived).toList());
        if (candidates.size() <= limit) return this;
        Collections.shuffle(candidates, random);
        var selected = new HashSet<>(candidates.subList(0, limit));
        return new StockCatalog(stocks.stream().filter(s -> !s.derived() || selected.contains(s)).toList());
    }

    /**
     * 풀 깊이를 multiplier배로 늘린 종목 목록(풀 주식 수만 늘고 시작가는 그대로). 깊을수록 같은 주문에 가격이 덜 밀린다.
     * 뉴스·찌라시·세력·부장님 매매의 가격 움직임은 비율로 정해지므로 깊이와 상관없다.
     */
    public StockCatalog deepened(int multiplier) {
        if (multiplier < 1) throw new IllegalArgumentException("풀 깊이 배수는 1 이상이어야 합니다.");
        if (multiplier == 1) return this;
        return new StockCatalog(stocks.stream().map(s -> new Stock(s.id(), s.name(), s.startPriceWon(),
                Math.multiplyExact(s.poolShares(), (long) multiplier), s.volatilityPerSecond(), s.story(), s.underlying(),
                s.leverage(), s.sector())).toList());
    }

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException("stocks.json: " + message);
    }
}
