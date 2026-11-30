package game.officestock.player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 한 사람의 업무 책상. 수당 규칙:
 * <ul>
 *   <li>기본 수당(rewardWon). 틀리지 않고 연속으로 끝내면 3번째부터 STREAK_STEP_WON씩, 최대 STREAK_MAX_WON까지 더 준다.</li>
 *   <li>한 번이라도 틀린 업무는 기본 수당의 절반만 주고 연속이 끊긴다(틀릴 때마다 업무 게이지도 오른다: 방이 처리).</li>
 *   <li>연속 HARD_STREAK번부터는 어려운 업무가 나오고 HARD_BONUS_WON을 더 준다.</li>
 *   <li>긴급 업무(부장님 지시)는 제한 시간 안에 끝내면 그 건 수당이 두 배다.</li>
 *   <li>오늘의 실적 목표(건수)를 채우면 퇴근 때 성과급을 준다.</li>
 *   <li>건너뛰기: 수당 없이 다음 업무로 넘어가고 연속이 끊긴다(업무 게이지는 방이 올린다). 실적 목표에 세지 않는다.</li>
 * </ul>
 */
public final class WorkDesk {
    public static final long STREAK_STEP_WON = 1_000, STREAK_MAX_WON = 3_000, HARD_BONUS_WON = 1_000;
    public static final int STREAK_FROM = 3, HARD_STREAK = 4;
    private final PlayerWallet wallet;
    private final long rewardWon;
    /** 지금까지 틀리지 않고 연속으로 끝낸 업무 수. */
    private int streak;
    /** 지금 업무가 어려운 업무인가. */
    private boolean hard;
    /** 긴급 업무 마감(판 경과 초). 긴급이 아니면 -1. */
    private long urgentUntilSecond = -1;
    private int urgentDone, urgentMissed, skipped;
    /** 오늘의 실적 목표(건수, 0이면 없음)와 채웠을 때 성과급. */
    private int goalTasks;
    private long goalBonusWon;
    private boolean goalPaid;
    private final boolean practice;
    private Task current;
    /** 지금 업무의 정답과 틀렸을 때 안내. 화면에는 보내지 않는다. */
    private String currentAnswer;
    private String currentHint;

    // 플레이테스트 기록: 업무 1건에 실제로 얼마나 걸리는지 잰다.
    private long taskStartedNanos;
    private long workingNanos;
    private long lastObservedNanos;
    private boolean lastWorking = true;
    private int wrongAnswers;
    private final List<TaskTiming> timings = new ArrayList<>();
    /** 아직 받지 않은 메일 번호. 한 판 안에서 같은 메일이 다시 오지 않게 한다. */
    private final java.util.ArrayDeque<Integer> mailDeck = new java.util.ArrayDeque<>();

    public WorkDesk(long startingCashWon, long rewardWon, int feeBps, long nowNanos) {
        this(startingCashWon, rewardWon, feeBps, nowNanos, false);
    }

    public WorkDesk(long startingCashWon, long rewardWon, int feeBps, long nowNanos, boolean practice) {
        if (rewardWon <= 0) {
            throw new IllegalArgumentException("업무 수당은 양수여야 합니다.");
        }
        this.wallet = new PlayerWallet(startingCashWon, feeBps);
        this.rewardWon = rewardWon;
        this.practice = practice;
        this.current = nextTask(1);
        this.taskStartedNanos = nowNanos;
        this.lastObservedNanos = nowNanos;
    }

    /**
     * 업무 한 건. kind는 "sheet"(엑셀 집계), "approval"(전자결재), "mail"(메일 분류)이고,
     * data에 화면에 그릴 내용이 들어 있다(정답은 없다).
     */
    public record Task(long number, String kind, String title, Map<String, Object> data, boolean hard) {}

    /**
     * @param rewardWon 지금 업무를 지금 끝내면 받을 수당(연속·어려움·긴급·오답 반영)
     * @param baseRewardWon 기본 수당 @param streak 연속 정답 수 @param wrongAnswers 지금 업무에서 틀린 횟수
     * @param urgentUntilSecond 긴급 업무 마감(판 경과 초, 아니면 -1)
     * @param goalTasks 오늘의 실적 목표(0이면 없음) @param goalBonusWon 목표를 채우면 퇴근 때 받을 성과급
     */
    public record State(Task task, PlayerWallet.Balance balance, long rewardWon, long baseRewardWon, int streak,
                        int wrongAnswers, long urgentUntilSecond, int goalTasks, long goalBonusWon) {}

    /** 틀린 답. 방이 업무 게이지를 올리려고 다른 오류와 구분한다. */
    public static final class WrongAnswer extends IllegalArgumentException {
        WrongAnswer(String message) {
            super(message);
        }
    }

    /**
     * 업무 1건의 기록. elapsed는 배정부터 완료까지 전체 시간, working은 그중 업무 창을 보고 있던 시간이다.
     * 수당은 working 기준으로 정한다(주식 창·훈계 시간은 빠진다).
     */
    public record TaskTiming(long number, long elapsedMillis, long workingMillis, int wrongAnswers) {}

    public State state() {
        return new State(current, wallet.balance(), currentReward(), rewardWon, streak, wrongAnswers,
                urgentUntilSecond, goalTasks, goalBonusWon);
    }

    /** 테스트용: 지금 업무의 정답. */
    String answerForTest() {
        return currentAnswer;
    }

        /** 연속 n번째(이번 업무 포함) 업무의 보너스. */
    static long streakBonus(int n) {
        return Math.min(STREAK_MAX_WON, Math.max(0, n - STREAK_FROM + 1) * STREAK_STEP_WON);
    }

    /** 지금 업무를 지금 끝내면 받을 수당. */
    public long currentReward() {
        long reward = wrongAnswers > 0 ? rewardWon / 2
                : rewardWon + streakBonus(streak + 1) + (hard ? HARD_BONUS_WON : 0);
        return urgentUntilSecond >= 0 ? reward * 2 : reward;
    }

    /** 긴급 업무를 건다(지금 업무에). 이미 긴급이거나 연습이면 false. */
    public boolean startUrgent(long nowSecond, int seconds) {
        if (practice || urgentUntilSecond >= 0) return false;
        urgentUntilSecond = nowSecond + seconds;
        return true;
    }

    /** 업무를 할 수 없는 동안(훈계·점심·연결 끊김) 긴급 마감을 미룬다. */
    public void postponeUrgent(int seconds) {
        if (urgentUntilSecond >= 0) urgentUntilSecond += seconds;
    }

    /** 긴급 업무 마감이 지났으면 풀고 true(놓침). */
    public boolean expireUrgent(long nowSecond) {
        if (urgentUntilSecond < 0 || nowSecond <= urgentUntilSecond) return false;
        urgentUntilSecond = -1;
        urgentMissed++;
        return true;
    }

    public int skipped() { return skipped; }
    public int urgentDone() { return urgentDone; }
    public int urgentMissed() { return urgentMissed; }

    /** 오늘의 실적 목표를 정한다. */
    public void setGoal(int tasks, long bonusWon) {
        if (practice || tasks <= 0) return;
        goalTasks = tasks;
        goalBonusWon = bonusWon;
    }

    public int goalTasks() { return goalTasks; }
    public long goalBonusWon() { return goalBonusWon; }

    /** 퇴근: 목표를 채웠으면 성과급을 주고 그 금액을, 아니면 0. 한 번만 준다. */
    public long payGoalBonus() {
        if (goalPaid || goalTasks <= 0 || wallet.balance().completedTasks() < goalTasks) return 0;
        goalPaid = true;
        wallet.rewardBonus(goalBonusWon);
        return goalBonusWon;
    }

    public PlayerWallet wallet() {
        return wallet;
    }

    public List<TaskTiming> timings() {
        return List.copyOf(timings);
    }

    /** 화면 상태를 알린다. 업무 창을 보고 있던 구간만 working 시간에 더한다. 화면이 바뀔 때와 매 틱 부른다. */
    public void observeView(boolean working, long nowNanos) {
        if (lastWorking) workingNanos += nowNanos - lastObservedNanos;
        lastObservedNanos = nowNanos;
        lastWorking = working;
    }

    /**
     * @param answer 엑셀은 숫자(쉼표 허용), 결재는 APPROVE/REJECT, 메일은 폴더 이름
     * @return 새로 완료한 업무의 기록, 이미 처리한 업무 번호면 null
     */
    public TaskTiming submit(long number, String answer, long nowNanos) {
        if (number < current.number() && number > 0) return null;
        if (number != current.number()) {
            throw new IllegalArgumentException("현재 업무 번호를 확인하세요.");
        }
        String given = answer == null ? "" : answer.strip();
        if (current.kind().equals("sheet") || current.kind().equals("receipt")) given = given.replace(",", "");
        if (!given.equals(currentAnswer)) {
            wrongAnswers++;
            streak = 0;
            throw new WrongAnswer(currentHint + " (이번 업무 수당은 절반이에요)");
        }
        long reward = currentReward();
        if (urgentUntilSecond >= 0) urgentDone++;
        urgentUntilSecond = -1;
        streak = wrongAnswers == 0 ? streak + 1 : 0;
        wallet.rewardCompletedTask(number, reward);
        observeView(lastWorking, nowNanos);
        var timing = new TaskTiming(number, (nowNanos - taskStartedNanos) / 1_000_000,
                workingNanos / 1_000_000, wrongAnswers);
        timings.add(timing);
        current = nextTask(number + 1);
        taskStartedNanos = nowNanos;
        workingNanos = 0;
        wrongAnswers = 0;
        return timing;
    }

    /**
     * 지금 업무를 건너뛴다. 수당은 없고 연속이 끊기며, 긴급 업무였으면 놓친 것으로 센다. 업무 번호는 그대로 다음으로 넘어간다.
     * @return 건너뛴 업무가 긴급이었으면 true
     */
    public boolean skip(long number, long nowNanos) {
        if (practice) throw new IllegalStateException("튜토리얼에서는 건너뛸 수 없습니다.");
        if (number != current.number()) throw new IllegalArgumentException("현재 업무 번호를 확인하세요.");
        boolean wasUrgent = urgentUntilSecond >= 0;
        if (wasUrgent) urgentMissed++;
        urgentUntilSecond = -1;
        streak = 0;
        skipped++;
        observeView(lastWorking, nowNanos);
        current = nextTask(number + 1);
        taskStartedNanos = nowNanos;
        workingNanos = 0;
        wrongAnswers = 0;
        return wasUrgent;
    }

    private Task nextTask(long number) {
        var random = ThreadLocalRandom.current();
        hard = !practice && streak >= HARD_STREAK;
        var made = practice ? TaskFactory.sheet(random) : TaskFactory.make(random, mailDeck, hard);
        currentAnswer = made.answer();
        currentHint = made.hint();
        return new Task(number, made.kind(), made.title(), made.data(), hard);
    }
}
