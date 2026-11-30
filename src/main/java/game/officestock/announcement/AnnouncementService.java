package game.officestock.announcement;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Service
public class AnnouncementService {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final int BODY_LIMIT = 4000;
    private static final Set<String> CATEGORIES = Set.of("업데이트", "점검");
    private static final RowMapper<View> ROW = (row, index) -> {
        var body = row.getString("body");
        var date = row.getObject("published_at", OffsetDateTime.class).atZoneSameInstant(KST).toLocalDate().toString();
        return new View(row.getLong("id"), row.getString("category"), row.getString("title"), body, date,
                AnnouncementFormat.blocks(body));
    };

    private final JdbcClient jdbc;

    AnnouncementService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record View(long id, String category, String title, String body, String releasedOn,
                       List<AnnouncementFormat.Block> blocks) {}
    public record Draft(String category, String title, String body) {}

    public List<View> list() {
        return jdbc.sql("""
                SELECT id, category, title, body, published_at
                FROM announcement
                ORDER BY published_at DESC, id DESC
                """).query(ROW).list();
    }

    public List<AnnouncementFormat.Block> preview(String body) {
        return AnnouncementFormat.blocks(required(body, "본문", BODY_LIMIT));
    }

    public View publish(Draft draft) {
        return bind("""
                INSERT INTO announcement (category, title, body) VALUES (:category, :title, :body)
                RETURNING id, category, title, body, published_at
                """, draft).query(ROW).single();
    }

    public Optional<View> update(long id, Draft draft) {
        return bind("""
                UPDATE announcement SET category = :category, title = :title, body = :body,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = :id
                RETURNING id, category, title, body, published_at
                """, draft).param("id", id).query(ROW).optional();
    }

    private JdbcClient.StatementSpec bind(String sql, Draft draft) {
        if (draft.category() == null || !CATEGORIES.contains(draft.category()))
            throw new IllegalArgumentException("공지 분류를 선택하세요.");
        return jdbc.sql(sql)
                .param("category", draft.category())
                .param("title", required(draft.title(), "제목", 100))
                .param("body", required(draft.body(), "본문", BODY_LIMIT));
    }

    private static String required(String value, String label, int maxLength) {
        String text = value == null ? "" : value.strip();
        if (text.isEmpty() || text.length() > maxLength)
            throw new IllegalArgumentException(label + "을(를) 1~" + maxLength + "자로 입력하세요.");
        return text;
    }
}
