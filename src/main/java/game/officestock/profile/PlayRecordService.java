package game.officestock.profile;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/** 판마다 플레이어 기록을 남기고, 관리자 페이지가 찾아본다. */
@Service
public class PlayRecordService {
    public static final int MAX_LIMIT = 2000;
    private final PlayRecordRepository records;

    PlayRecordService(PlayRecordRepository records) {
        this.records = records;
    }

    @Transactional
    public void saveAll(List<PlayRecord> played) {
        records.saveAll(played);
    }

    /**
     * @param player "이름", "이름#1234", "#1234" 꼴(빈 문자열이면 모두) @param device 기기 해시(빈 문자열이면 모두)
     * @param mode "solo"·"multi"·""
     */
    @Transactional(readOnly = true)
    public List<PlayRecord> search(String player, String device, String mode, int offset, int limit) {
        int size = Math.clamp(limit, 1, MAX_LIMIT);
        int page = Math.max(0, offset) / size;
        var query = Query.of(player);
        return records.search(query.name(), query.tag(), clean(device), clean(mode), PageRequest.of(page, size));
    }

    @Transactional(readOnly = true)
    public List<PlayRecordRepository.PlayerRow> players(String player, int limit) {
        var query = Query.of(player);
        return records.players(query.name(), query.tag(), Math.clamp(limit, 1, MAX_LIMIT));
    }

    /** 검색어를 이름과 꼬리표로 나눈다: "김#1234" → (김, 1234), "#1234" → ("", 1234). */
    record Query(String name, String tag) {
        static Query of(String text) {
            var t = clean(text);
            int hash = t.lastIndexOf('#');
            if (hash < 0) return new Query(t, "");
            var tag = t.substring(hash + 1).strip();
            if (!tag.matches("\\d{1,4}")) return new Query(t, "");
            return new Query(t.substring(0, hash).strip(), "%04d".formatted(Integer.parseInt(tag)));
        }
    }

    @Transactional(readOnly = true)
    public List<PlayRecordRepository.SummaryRow> summary() {
        return records.summary();
    }

    @Transactional(readOnly = true)
    public long total() {
        return records.count();
    }

    @Transactional(readOnly = true)
    public long since(Instant from) {
        return records.countByFinishedAtGreaterThanEqual(from);
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip();
    }
}
