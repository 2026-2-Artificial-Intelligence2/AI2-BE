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

    /** @param player 이름에 든 글자(빈 문자열이면 모두) @param mode "solo"·"multi"·"" */
    @Transactional(readOnly = true)
    public List<PlayRecord> search(String player, String mode, int offset, int limit) {
        int size = Math.clamp(limit, 1, MAX_LIMIT);
        int page = Math.max(0, offset) / size;
        return records.search(clean(player), clean(mode), PageRequest.of(page, size));
    }

    @Transactional(readOnly = true)
    public List<PlayRecordRepository.PlayerRow> players(String player, int limit) {
        return records.players(clean(player), Math.clamp(limit, 1, MAX_LIMIT));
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
