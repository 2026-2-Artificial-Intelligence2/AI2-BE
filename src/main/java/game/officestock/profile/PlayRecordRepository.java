package game.officestock.profile;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface PlayRecordRepository extends JpaRepository<PlayRecord, Long> {
    /**
     * 최근 판부터. player가 비어 있으면 모두, 아니면 이름에 그 글자가 든 것만. tag가 비어 있지 않으면 그 꼬리표만,
     * device가 비어 있지 않으면 그 기기만. mode가 비어 있으면 모두.
     */
    @Query("""
            SELECT r FROM PlayRecord r
            WHERE (:player = '' OR LOWER(r.player) LIKE LOWER(CONCAT('%', :player, '%')))
              AND (:tag = '' OR r.tag = :tag)
              AND (:device = '' OR r.deviceHash = :device)
              AND (:mode = '' OR r.mode = :mode)
            ORDER BY r.finishedAt DESC, r.id DESC
            """)
    List<PlayRecord> search(@Param("player") String player, @Param("tag") String tag, @Param("device") String device,
                            @Param("mode") String mode, Pageable page);

    long countByFinishedAtGreaterThanEqual(Instant from);

    /** 플레이어별 합계. 기기 열쇠가 있으면 기기로, 없으면 이름으로 묶는다. player는 가장 최근에 쓴 이름이다. */
    interface PlayerRow {
        String getPlayer();
        String getTag();
        String getDevice();
        String getNames();
        long getGames();
        long getSoloGames();
        double getAverageReturn();
        double getBestReturn();
        double getWorstReturn();
        long getWins();
        long getTasks();
        long getWrongAnswers();
        long getWorkIncome();
        long getMeetings();
        long getTrades();
        long getBankruptcies();
        Instant getFirstPlayed();
        Instant getLastPlayed();
    }

    @Query(value = """
            SELECT (ARRAY_AGG(player ORDER BY finished_at DESC))[1] AS player, MAX(tag) AS tag,
                   MAX(device_hash) AS device, STRING_AGG(DISTINCT player, ', ') AS names, COUNT(*) AS games, SUM(CASE WHEN mode = 'solo' THEN 1 ELSE 0 END) AS soloGames,
                   AVG(return_percent) AS averageReturn, MAX(return_percent) AS bestReturn,
                   MIN(return_percent) AS worstReturn,
                   SUM(CASE WHEN mode = 'multi' AND rank = 1 THEN 1 ELSE 0 END) AS wins,
                   SUM(completed_tasks) AS tasks, SUM(wrong_answers) AS wrongAnswers,
                   SUM(work_income_won) AS workIncome, SUM(meetings) AS meetings, SUM(trades) AS trades,
                   SUM(CASE WHEN bankrupt THEN 1 ELSE 0 END) AS bankruptcies,
                   MIN(finished_at) AS firstPlayed, MAX(finished_at) AS lastPlayed
            FROM play_record
            WHERE (:player = '' OR LOWER(player) LIKE LOWER(CONCAT('%', :player, '%')))
              AND (:tag = '' OR tag = :tag)
            GROUP BY COALESCE(device_hash, 'name:' || player)
            ORDER BY MAX(finished_at) DESC
            LIMIT :limit
            """, nativeQuery = true)
    List<PlayerRow> players(@Param("player") String player, @Param("tag") String tag, @Param("limit") int limit);

    /** 모드·근무 시간별 요약. */
    interface SummaryRow {
        String getMode();
        int getSessionSeconds();
        long getRecords();
        long getRooms();
        double getAverageReturn();
        double getAverageTasks();
        double getAverageWorkIncome();
        double getWrongRate();
    }

    @Query(value = """
            SELECT mode, session_seconds AS sessionSeconds, COUNT(*) AS records, COUNT(DISTINCT room) AS rooms,
                   AVG(return_percent) AS averageReturn, AVG(completed_tasks) AS averageTasks,
                   AVG(work_income_won) AS averageWorkIncome,
                   COALESCE(SUM(wrong_answers)::float / NULLIF(SUM(completed_tasks + wrong_answers), 0), 0) AS wrongRate
            FROM play_record
            GROUP BY mode, session_seconds
            ORDER BY mode, session_seconds
            """, nativeQuery = true)
    List<SummaryRow> summary();
}
