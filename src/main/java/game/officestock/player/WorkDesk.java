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
 *   <li>성과급은 단계(기본·우수·탁월·전설)마다 건수와 조건(오답 비율, 건너뛰기·긴급 놓침 없음)이 있고, 채운 단계를 모두 더해 퇴근 때 준다.</li>
 *   <li>특명 업무: 부장님이 제안하면 받을지 고른다. 제한 시간 안에 풀면 수당과 기밀 정보, 못 풀거나 건너뛰면 감봉과 업무 게이지.</li>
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
    /** 성과급 단계. 비어 있으면 없음(튜토리얼). */
    private List<GoalTier> goals = List.of();
    private boolean goalPaid;
    private final List<String> achievedGoals = new ArrayList<>();
    /** 한 번이라도 틀리고 끝낸 업무 수(성과급 조건의 오답 비율). */
    private int wrongTasks;

    // 특명 업무
    public static final int MISSION_SECONDS = 90, MISSION_OFFER_SECONDS = 20;
    public static final long MISSION_REWARD_WON = 10_000, MISSION_FINE_WON = 10_000;
    private long missionOfferUntil = -1;
    private Task mission;
    private String missionAnswer, missionHint;
    private long missionUntilSecond = -1;
    private int missionsDone, missionsFailed;
    /** 특명 업무로 얻은 기밀 정보(최근 3개, 화면 표시용). */
    private final java.util.ArrayDeque<String> tips = new java.util.ArrayDeque<>();

    /**
     * 성과급 한 단계. @param tasks 처리한 업무 건수 @param maxWrongPercent 틀린 업무 비율 상한(%), 없으면 -1
     * @param flawless 건너뛰기와 긴급 업무 놓침이 한 번도 없어야 한다
     */
    public record GoalTier(String name, int tasks, int maxWrongPercent, boolean flawless, long bonusWon) {}

    /** 화면용 단계: 지금 기준으로 채웠는지. */
    public record GoalView(String name, int tasks, int maxWrongPercent, boolean flawless, long bonusWon, boolean met) {}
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
    public record Task(long number, String kind, String title, Map<String, Object> data, boolean hard, boolean mission) {}

    /**
     * @param rewardWon 지금 업무를 지금 끝내면 받을 수당(연속·어려움·긴급·오답 반영)
     * @param baseRewardWon 기본 수당 @param streak 연속 정답 수 @param wrongAnswers 지금 업무에서 틀린 횟수
     * @param urgentUntilSecond 긴급 업무 마감(판 경과 초, 아니면 -1)
     * @param goals 성과급 단계와 지금 채웠는지 @param wrongTasks 틀리고 끝낸 업무 수 @param skipped 건너뛴 수
     * @param urgentMissed 놓친 긴급 업무 수 @param missionOfferUntilSecond 특명 업무 제안 마감(없으면 -1)
     * @param missionUntilSecond 받은 특명 업무 마감(없으면 -1, 이때 task가 특명 업무다)
     */
    public record State(Task task, PlayerWallet.Balance balance, long rewardWon, long baseRewardWon, int streak,
                        int wrongAnswers, long urgentUntilSecond, List<GoalView> goals, int wrongTasks, int skipped,
                        int urgentMissed, long missionOfferUntilSecond, long missionUntilSecond,
                        long missionRewardWon, long missionFineWon, List<String> tips) {}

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

    /** 지금 화면에 뜬 업무가 특명이 아니면 일반 업무 제출을 받는다(특명 중에는 일반 업무가 잠긴다). */
    public State state() {
        boolean onMission = mission != null;
        return new State(onMission ? mission : current, wallet.balance(), onMission ? MISSION_REWARD_WON : currentReward(),
                rewardWon, streak, onMission ? 0 : wrongAnswers, onMission ? -1 : urgentUntilSecond, goalViews(),
                wrongTasks, skipped, urgentMissed, missionOfferUntil, missionUntilSecond, MISSION_REWARD_WON,
                MISSION_FINE_WON, List.copyOf(tips));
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

    /** 긴급 업무를 건다(지금 업무에). 이미 긴급이거나 연습이거나 특명 업무 중이면 false. */
    public boolean startUrgent(long nowSecond, int seconds) {
        if (practice || urgentUntilSecond >= 0 || mission != null || missionOfferUntil >= 0) return false;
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

    /** 성과급 단계를 정한다(쉬운 단계부터). */
    public void setGoals(List<GoalTier> tiers) {
        if (practice) return;
        goals = List.copyOf(tiers);
    }

    /** 이 단계를 지금 채웠는가. */
    boolean met(GoalTier tier) {
        long done = wallet.balance().completedTasks();
        if (done < tier.tasks()) return false;
        if (tier.maxWrongPercent() >= 0 && wrongTasks * 100L > tier.maxWrongPercent() * done) return false;
        return !tier.flawless() || (skipped == 0 && urgentMissed == 0 && missionsFailed == 0);
    }

    private List<GoalView> goalViews() {
        return goals.stream().map(t -> new GoalView(t.name(), t.tasks(), t.maxWrongPercent(), t.flawless(),
                t.bonusWon(), met(t))).toList();
    }

    public List<GoalTier> goals() { return goals; }
    public List<String> achievedGoals() { return List.copyOf(achievedGoals); }

    /** 퇴근: 채운 단계의 성과급을 모두 더해 주고 그 금액을 돌려준다. 한 번만 준다. */
    public long payGoalBonus() {
        if (goalPaid) return 0;
        goalPaid = true;
        long total = 0;
        for (var tier : goals) {
            if (!met(tier)) continue;
            achievedGoals.add(tier.name());
            total += tier.bonusWon();
        }
        wallet.rewardBonus(total);
        return total;
    }

    // ── 특명 업무 ───────────────────────────────────────
    public boolean missionActive() { return mission != null; }
    /** 지금 업무가 어려운 업무인가(특명 중이면 false). */
    public boolean hardTask() { return hard && mission == null; }
    public boolean missionOffered() { return missionOfferUntil >= 0; }
    public int missionsDone() { return missionsDone; }
    public int missionsFailed() { return missionsFailed; }

    /** 특명 업무를 제안한다. 연습·특명 중·제안 중·긴급 업무 중이면 false. */
    public boolean offerMission(long nowSecond) {
        if (practice || mission != null || missionOfferUntil >= 0 || urgentUntilSecond >= 0) return false;
        missionOfferUntil = nowSecond + MISSION_OFFER_SECONDS;
        return true;
    }

    /** 제안 마감이 지났으면 거두고 true(받지 않은 것은 손해가 없다). */
    public boolean expireOffer(long nowSecond) {
        if (missionOfferUntil < 0 || nowSecond <= missionOfferUntil) return false;
        missionOfferUntil = -1;
        return true;
    }

    public void declineMission() {
        if (missionOfferUntil < 0) throw new IllegalStateException("받을 수 있는 특명 업무가 없습니다.");
        missionOfferUntil = -1;
    }

    /** 제안을 받는다: 지금 업무는 잠시 미뤄 두고 특명 업무가 업무 창에 뜬다. */
    public void acceptMission(long nowSecond, java.util.random.RandomGenerator random) {
        if (missionOfferUntil < 0) throw new IllegalStateException("받을 수 있는 특명 업무가 없습니다.");
        missionOfferUntil = -1;
        var made = MissionFactory.make(random);
        mission = new Task(current.number(), made.kind(), made.title(), made.data(), true, true);
        missionAnswer = made.answer();
        missionHint = made.hint();
        missionUntilSecond = nowSecond + MISSION_SECONDS;
    }

    /** 특명 업무 답. 맞으면 수당을 주고 true, 틀리면 WrongAnswer(다시 풀 수 있다). */
    public boolean submitMission(long number, String answer) {
        if (mission == null) throw new IllegalStateException("진행 중인 특명 업무가 없습니다.");
        if (number != mission.number()) throw new IllegalArgumentException("현재 업무 번호를 확인하세요.");
        String given = answer == null ? "" : answer.strip().replace(",", "");
        if (!given.equals(missionAnswer)) throw new WrongAnswer(missionHint);
        mission = null;
        missionUntilSecond = -1;
        missionsDone++;
        wallet.rewardBonus(MISSION_REWARD_WON);
        return true;
    }

    /** 특명 업무 실패(시간 초과·건너뛰기): 감봉하고 원래 업무로 돌아간다. 깎은 금액을 돌려준다. */
    public long failMission() {
        if (mission == null) return 0;
        mission = null;
        missionUntilSecond = -1;
        missionsFailed++;
        return wallet.penalize(MISSION_FINE_WON);
    }

    /** 기밀 정보를 남긴다(최근 3개). */
    public void addTip(String tip) {
        tips.addFirst(tip);
        while (tips.size() > 3) tips.removeLast();
    }

    /** 특명 업무 마감이 지났는가. */
    public boolean missionExpired(long nowSecond) {
        return mission != null && nowSecond > missionUntilSecond;
    }

    /** 할 수 없는 동안(훈계·점심·연결 끊김) 특명 마감을 미룬다. */
    public void postponeMission(int seconds) {
        if (mission != null) missionUntilSecond += seconds;
    }

    /** 테스트용: 특명 업무 정답. */
    String missionAnswerForTest() {
        return missionAnswer;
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
        if (mission != null) throw new IllegalStateException("특명 업무를 먼저 끝내세요.");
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
        if (wrongAnswers > 0) wrongTasks++;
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
        if (mission != null) throw new IllegalStateException("특명 업무는 방이 실패로 처리합니다.");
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
        return new Task(number, made.kind(), made.title(), made.data(), hard, false);
    }
}
