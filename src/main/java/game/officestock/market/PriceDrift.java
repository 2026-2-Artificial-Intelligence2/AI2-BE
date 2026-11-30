package game.officestock.market;

import java.util.random.RandomGenerator;

/**
 * 한 종목의 목표가. 뉴스가 정하는 적정가 위에 평소 흔들림, 뉴스·찌라시 충격, 플레이어 매매 흔적을 얹는다.
 * 모든 충격은 로그 단위로 더하므로 오를 때와 내릴 때가 대칭이다.
 */
final class PriceDrift {
    // 아래 비율은 초당 값을 틱 길이로 환산한다. 괄호 안은 2초 기준 값.
    /** 평소 흔들림이 남는 비율(2초에 85%). */
    private static final double NOISE_KEEP = perTick(0.922);
    /** 뉴스·찌라시 충격이 남는 비율(2초에 75%). */
    private static final double IMPULSE_DECAY = perTick(0.866);
    /** 플레이어 매매 흔적이 남는 비율(2초에 85%, 약 8초에 절반). */
    private static final double FLOW_DECAY = perTick(0.922);
    /** 플레이어 매매 충격 중 적정가에 영구히 남는 몫. 나머지는 매매 흔적(flow)으로 서서히 되돌아간다. */
    static final double PERMANENT_IMPACT = 0.7;
    /** 찌라시가 진짜 뉴스 전까지 미리 반영하는 몫. */
    private static final double RUMOR_SHARE = 0.4;

    /** 틱당 표준편차. 생성자에는 초당 값을 받는다. */
    private final double volatility;
    /** 적정가와 목표가의 하한은 시작가의 1/20, 상한은 각각 10배와 20배다. */
    private final double minFair, maxFair;
    private final long minTarget, maxTarget;
    private double fairWon;
    private double noise;
    private double impulse;
    private double rumorDrift;
    private double flow;
    /** 앞으로 여러 틱에 걸쳐 적정가에 나눠 더할 움직임(로그)과 남은 틱. 천천히 오르는 뉴스·관련주·이유 없는 급등에 쓴다. */
    private double glideLeft;
    private int glideTicks;
    /** 천천히 반영되는 뉴스가 발표 순간 적정가에 바로 넣는 몫. 나머지는 glide로 나눠 넣는다. */
    static final double SLOW_NEWS_UPFRONT = 0.3;
    /** 반대 방향 뉴스가 나오면 남아 있던 반대쪽 충격(과잉 반응 등)은 이만큼만 남는다. */
    static final double BROKEN_IMPULSE_KEEP = 0.3;

    PriceDrift(long startPriceWon, double volatility) {
        this.fairWon = startPriceWon;
        this.minTarget = priceFloor(startPriceWon);
        this.minFair = minTarget;
        this.maxFair = startPriceWon * 10.0;
        this.maxTarget = startPriceWon * 20;
        this.volatility = volatility * Math.sqrt(Market.TICK_SECONDS);
    }

    static long priceFloor(long startPriceWon) {
        return Math.max(1, startPriceWon / 20);
    }

    private static double perTick(double keptPerSecond) {
        return Math.pow(keptPerSecond, Market.TICK_SECONDS);
    }

    /** 한 틱 진행하고 이번 틱의 목표가를 돌려준다. */
    long advance(double volatilityScale, RandomGenerator random) {
        noise = noise * NOISE_KEEP + volatility * volatilityScale * random.nextGaussian();
        impulse = impulse * IMPULSE_DECAY + rumorDrift;
        flow *= FLOW_DECAY;
        if (glideTicks > 0) {
            double step = glideLeft / glideTicks;
            fairWon = Math.clamp(fairWon * Math.exp(step), minFair, maxFair);
            glideLeft -= step;
            glideTicks--;
        }
        double target = fairWon * Math.exp(noise + impulse + flow);
        return Math.clamp(Math.round(target), minTarget, maxTarget);
    }

    /**
     * 진짜 뉴스. 적정가는 항상 뉴스 방향으로 움직이고, 지나가는 경로만 달라진다.
     * @return 이번 반응의 종류(로그·테스트용)
     */
    Reaction onNews(double changePercent, boolean rumoredBefore, RandomGenerator random) {
        return onNews(changePercent, rumoredBefore, 0, random);
    }

    /**
     * @param slowTicks 0보다 크면 천천히 반영되는 뉴스: 발표 순간에는 SLOW_NEWS_UPFRONT만 움직이고 나머지는 이 틱 동안
     *                  계단처럼 따라간다(과잉 반응 없음). 들고 지켜본 사람이 이득을 본다.
     */
    Reaction onNews(double changePercent, boolean rumoredBefore, int slowTicks, RandomGenerator random) {
        double move = Math.log1p(changePercent / 100.0);
        rumorDrift = 0;
        breakMomentum(move);
        if (slowTicks > 0) {
            fairWon = Math.clamp(fairWon * Math.exp(move * SLOW_NEWS_UPFRONT), minFair, maxFair);
            glide(move * (1 - SLOW_NEWS_UPFRONT), slowTicks);
            return Reaction.SLOW;
        }
        fairWon = Math.clamp(fairWon * (1 + changePercent / 100.0), minFair, maxFair);
        double roll = random.nextDouble();
        if (rumoredBefore && roll < 0.4) {
            impulse -= move * 0.6;
            return Reaction.PRICED_IN;
        }
        if (roll < 0.35) {
            impulse += move * (0.4 + 0.5 * random.nextDouble());
            return Reaction.OVERSHOOT;
        }
        return Reaction.DIRECT;
    }

    /**
     * 반대 방향 뉴스가 나오면 기세가 꺾인다: 아직 반영되지 않은 반대쪽 움직임(천천히 오르는 뉴스, 관련주 확산, 이유 없는 급등)은
     * 버리고, 이미 쌓인 반대쪽 과잉 반응도 대부분 걷어 낸다. 이미 적정가에 들어간 몫은 그대로다.
     */
    private void breakMomentum(double move) {
        if (move == 0) return;
        if (glideLeft * move < 0) {
            glideLeft = 0;
            glideTicks = 0;
        }
        if (impulse * move < 0) impulse *= BROKEN_IMPULSE_KEEP;
    }

    /** 찌라시: 뉴스 발표까지 남은 틱 동안 조금씩 미리 움직인다. 가짜면 발표 후 저절로 되돌아간다. */
    void onRumor(int changePercent, int ticksUntilNews) {
        double move = Math.log1p(changePercent / 100.0);
        // 충격이 틱마다 IMPULSE_DECAY만큼 줄어드는 것을 감안해 발표 시점에 약 RUMOR_SHARE만큼 쌓이게 한다.
        double accumulated = 0;
        for (int i = 0; i < ticksUntilNews; i++) accumulated = accumulated * IMPULSE_DECAY + 1;
        rumorDrift = move * RUMOR_SHARE / accumulated;
    }

    /** 적정가를 ticks 동안 고르게 나눠 changePercent만큼 옮긴다. 이미 진행 중이면 남은 몫에 더한다. */
    void glidePercent(double changePercent, int ticks) {
        glide(Math.log1p(Math.max(changePercent, -95) / 100.0), ticks);
    }

    private void glide(double move, int ticks) {
        glideLeft += move;
        glideTicks = Math.max(glideTicks, Math.max(1, ticks));
    }

    void clearRumor() {
        rumorDrift = 0;
    }

    /** 플레이어 주문이 풀 가격을 before에서 after로 옮겼다. 목표가도 그만큼 따라가 흔적이 잠시 남는다. */
    void onTrade(long beforeWon, long afterWon) {
        if (beforeWon <= 0 || afterWon <= 0) return;
        double move = Math.log((double) afterWon / beforeWon);
        // 충격의 대부분은 적정가에 그대로 남고(시장이 그 매매를 정보로 받아들인 것으로 본다), 일부만 되돌아간다.
        // 전부 되돌아가면 "남이 띄운 걸 팔기", "남이 던진 걸 사기"가 거의 확실한 이득이 된다.
        fairWon = Math.clamp(fairWon * Math.exp(move * PERMANENT_IMPACT), minFair, maxFair);
        flow += move * (1 - PERMANENT_IMPACT);
    }

    enum Reaction { DIRECT, OVERSHOOT, PRICED_IN, SLOW }
}
