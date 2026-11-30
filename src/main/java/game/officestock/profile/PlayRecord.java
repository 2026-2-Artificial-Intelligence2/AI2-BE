package game.officestock.profile;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;

/** 한 판에서 한 플레이어의 결과. 관리자 페이지용 기록이다(화면에는 보내지 않는다). */
@Entity
@Table(name = "play_record")
public class PlayRecord {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private Instant finishedAt;
    @Column(nullable = false)
    private String room;
    @Column(nullable = false)
    private String mode;
    private int sessionSeconds;
    private int playerCount;
    @Column(nullable = false)
    private String player;
    private int rank;
    private long startingCashWon;
    private long netWorthWon;
    private double returnPercent;
    private boolean bankrupt;
    private long workIncomeWon;
    private int completedTasks;
    private int wrongAnswers;
    private int meetings;
    private int trades;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "trade_details", columnDefinition = "jsonb")
    private List<TradeDetail> tradeDetails;
    private long loanWon;
    private long cashLoanPrincipalWon;
    private String deviceHash;
    private String tag;

    protected PlayRecord() {}

    public record TradeDetail(int sequence, long second, String symbol, String side,
                              long quantity, long amountWon, long feeWon, int leverage,
                              long borrowedWon, long debtRepaidWon, Long realizedProfitWon) {}

    /**
     * @param mode "solo" 또는 "multi" @param room 방 코드(두 번째 판부터 "123456-2")
     * @param meetings 부장님께 불려 간 횟수 @param trades 체결된 매매 수 @param loanWon 비상 대출 상환액(안 받았으면 0)
     */
    public PlayRecord(Instant finishedAt, String room, String mode, int sessionSeconds, int playerCount, String player,
                      int rank, long startingCashWon, long netWorthWon, boolean bankrupt, long workIncomeWon,
                      int completedTasks, int wrongAnswers, int meetings, int trades, long loanWon) {
        this.finishedAt = finishedAt;
        this.room = room;
        this.mode = mode;
        this.sessionSeconds = sessionSeconds;
        this.playerCount = playerCount;
        this.player = player;
        this.rank = rank;
        this.startingCashWon = startingCashWon;
        this.netWorthWon = netWorthWon;
        this.returnPercent = startingCashWon == 0 ? 0 : (netWorthWon - startingCashWon) * 100.0 / startingCashWon;
        this.bankrupt = bankrupt;
        this.workIncomeWon = workIncomeWon;
        this.completedTasks = completedTasks;
        this.wrongAnswers = wrongAnswers;
        this.meetings = meetings;
        this.trades = trades;
        this.loanWon = loanWon;
    }

    /** 기기 열쇠 해시를 붙인다(꼬리표는 해시에서 나온다). null이면 이름만 남는다. */
    public PlayRecord withDevice(String deviceHash) {
        this.deviceHash = deviceHash;
        this.tag = deviceHash == null ? null : ResultService.tagOf(deviceHash);
        return this;
    }

    public PlayRecord withTradeDetails(List<TradeDetail> details) {
        this.tradeDetails = List.copyOf(details);
        return this;
    }

    public PlayRecord withCashLoanPrincipal(long principalWon) {
        this.cashLoanPrincipalWon = principalWon;
        return this;
    }

    public Long getId() { return id; }
    public Instant getFinishedAt() { return finishedAt; }
    public String getRoom() { return room; }
    public String getMode() { return mode; }
    public int getSessionSeconds() { return sessionSeconds; }
    public int getPlayerCount() { return playerCount; }
    public String getPlayer() { return player; }
    public int getRank() { return rank; }
    public long getStartingCashWon() { return startingCashWon; }
    public long getNetWorthWon() { return netWorthWon; }
    public double getReturnPercent() { return returnPercent; }
    public boolean isBankrupt() { return bankrupt; }
    public long getWorkIncomeWon() { return workIncomeWon; }
    public int getCompletedTasks() { return completedTasks; }
    public int getWrongAnswers() { return wrongAnswers; }
    public int getMeetings() { return meetings; }
    public int getTrades() { return trades; }
    public long getLoanWon() { return loanWon; }
    public long getCashLoanPrincipalWon() { return cashLoanPrincipalWon; }
    public String getDeviceHash() { return deviceHash; }
    public String getTag() { return tag; }
}
