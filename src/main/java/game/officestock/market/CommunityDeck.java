package game.officestock.market;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 종목 토론방 글감. resources/market/community.json에서 읽는다.
 * 글쓴이마다 성격(type)이 있고, 상황(situation)마다 성격별 문구가 있다. 글을 쓸 때 상황에 맞는 성격을 고르고,
 * 그 성격의 글쓴이와 문구를 고른다. 문구의 {name}은 종목 이름, {pct}는 등락률(부호 없이 "4.2%")로 바뀐다.
 *
 * @param replies 댓글 문구. up(오를 때), down(내릴 때), any(언제나)
 */
public record CommunityDeck(List<Author> authors, Map<String, Map<String, List<String>>> lines,
                            Map<String, List<String>> replies) {
    public static final String NAME = "{name}", PERCENT = "{pct}";
    /** 성격: 신난 개미, 물린 개미, 냉소, 아는 척, 늘 반대로 가는 사람, 뻘글. */
    public static final Set<String> TYPES = Set.of("hype", "loser", "cynic", "guru", "contrarian", "random");
    /** 상황: 급등, 급락, 호재·악재 속보, 찌라시, 큰 매수·매도, 조용할 때, 장 마감 구간, 뉴스 없는 움직임, 관련주 동반. */
    public static final Set<String> SITUATIONS = Set.of("surge", "plunge", "newsGood", "newsBad", "rumor",
            "bigBuy", "bigSell", "idle", "closing", "mystery", "theme");

    /** 종목 이름 없는 잡담도 되는 상황. */
    static final Set<String> GENERAL = Set.of("idle", "closing");

    public record Author(String name, String type) {}

    public CommunityDeck {
        if (authors == null || authors.isEmpty()) throw invalid("글쓴이가 하나 이상 필요합니다.");
        authors = List.copyOf(authors);
        for (var author : authors) {
            if (author.name() == null || author.name().isBlank()) throw invalid("이름 없는 글쓴이가 있습니다.");
            if (!TYPES.contains(author.type())) throw invalid(author.name() + ": 모르는 성격 " + author.type());
        }
        if (lines == null || !lines.keySet().equals(SITUATIONS))
            throw invalid("lines에는 상황 " + SITUATIONS + "이 모두 있어야 합니다.");
        lines = Map.copyOf(lines);
        for (var situation : lines.entrySet()) {
            if (situation.getValue().isEmpty()) throw invalid(situation.getKey() + ": 문구가 없습니다.");
            for (var byType : situation.getValue().entrySet()) {
                var where = situation.getKey() + "." + byType.getKey();
                if (!TYPES.contains(byType.getKey())) throw invalid(where + ": 모르는 성격");
                if (authors.stream().noneMatch(a -> a.type().equals(byType.getKey())))
                    throw invalid(where + ": 이 성격의 글쓴이가 없습니다.");
                if (byType.getValue() == null || byType.getValue().isEmpty()) throw invalid(where + ": 문구가 비었습니다.");
                for (var line : byType.getValue()) {
                    // 종목 이야기는 종목 이름이 있어야 한다(조용할 때와 장 마감 구간만 종목 없는 잡담을 허용한다).
                    if (!GENERAL.contains(situation.getKey()) && !line.contains(NAME))
                        throw invalid(where + ": {name}이 없는 문구 \"" + line + "\"");
                }
            }
        }
        if (replies == null || !replies.keySet().equals(Set.of("up", "down", "any"))
                || replies.values().stream().anyMatch(List::isEmpty))
            throw invalid("replies에는 up, down, any 댓글이 있어야 합니다.");
        replies = Map.copyOf(replies);
    }

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException("community.json: " + message);
    }
}
