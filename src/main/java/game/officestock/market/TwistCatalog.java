package game.officestock.market;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 시장의 변화구 문구와 테마. resources/market/twists.json에서 읽는다.
 *
 * @param themes 테마 이름 → 업종 목록. 같은 테마 종목은 큰 뉴스에 따라 움직인다(관련주 확산).
 * @param followUps 후속 보도 제목. goodMore·goodReverse(호재가 더 커짐·뒤집힘), badMore·badReverse
 * @param explained 이유 없는 급등·급락 뒤에 나오는 이유 기사. up, down
 */
public record TwistCatalog(Map<String, List<String>> themes, Map<String, List<String>> followUps,
                           Map<String, List<String>> explained) {
    static final Set<String> FOLLOW_UP_KEYS = Set.of("goodMore", "goodReverse", "badMore", "badReverse");

    public TwistCatalog {
        if (themes == null || themes.isEmpty()) throw invalid("themes가 없습니다.");
        var seen = new HashMap<String, String>();
        themes.forEach((theme, sectors) -> {
            if (sectors == null || sectors.isEmpty()) throw invalid(theme + ": 업종이 없습니다.");
            for (var sector : sectors) {
                var before = seen.put(sector, theme);
                if (before != null) throw invalid(sector + "이(가) " + before + "와 " + theme + "에 함께 있습니다.");
            }
        });
        themes = Map.copyOf(themes);
        followUps = checked("followUps", followUps, FOLLOW_UP_KEYS);
        explained = checked("explained", explained, Set.of("up", "down"));
    }

    /** 이 업종의 테마. 없으면 null. */
    public String themeOf(String sector) {
        if (sector == null) return null;
        return themes.entrySet().stream().filter(e -> e.getValue().contains(sector)).map(Map.Entry::getKey)
                .findFirst().orElse(null);
    }

    /** 모든 일반 종목의 업종이 어느 테마에든 들어 있는지 확인한다(빠지면 관련주 확산이 일어나지 않는다). */
    public TwistCatalog checkAgainst(StockCatalog stocks) {
        for (var stock : stocks.stocks()) {
            if (!stock.derived() && themeOf(stock.sector()) == null)
                throw invalid(stock.id() + "의 업종 " + stock.sector() + "이(가) 어느 테마에도 없습니다.");
        }
        return this;
    }

    private static Map<String, List<String>> checked(String field, Map<String, List<String>> lists, Set<String> keys) {
        if (lists == null || !lists.keySet().equals(keys)) throw invalid(field + "에는 " + keys + "이 있어야 합니다.");
        lists.forEach((key, lines) -> {
            if (lines == null || lines.isEmpty()) throw invalid(field + "." + key + ": 문구가 없습니다.");
            for (var line : lines) {
                if (!line.contains(NewsCatalog.NAME)) throw invalid(field + "." + key + ": {name}이 없는 문구 " + line);
            }
        });
        return Map.copyOf(lists);
    }

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException("twists.json: " + message);
    }
}
