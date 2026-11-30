package game.officestock.player;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkDeskTest {
    private static WorkDesk desk() {
        return new WorkDesk(10_000_000, 5_000, 20, 0);
    }

    private static long solve(WorkDesk desk) {
        long before = desk.wallet().balance().workIncomeWon();
        var task = desk.state().task();
        desk.submit(task.number(), desk.answerForTest(), 1);
        return desk.wallet().balance().workIncomeWon() - before;
    }

    @Test
    void 연속으로_맞히면_세_번째부터_보너스가_붙고_네_번째부터_어려운_업무가_나온다() {
        var desk = desk();
        assertThat(solve(desk)).isEqualTo(5_000);
        assertThat(solve(desk)).isEqualTo(5_000);
        assertThat(solve(desk)).isEqualTo(6_000);
        assertThat(desk.state().streak()).isEqualTo(3);
        assertThat(solve(desk)).isEqualTo(7_000);
        // 연속 4번부터 어려운 업무(+1,000원)
        assertThat(desk.state().task().hard()).isTrue();
        assertThat(desk.state().rewardWon()).isEqualTo(5_000 + 3_000 + 1_000);
        assertThat(solve(desk)).isEqualTo(9_000);
        assertThat(solve(desk)).isEqualTo(9_000);   // 보너스는 최대 3,000원
    }

    @Test
    void 틀리면_그_업무는_절반이고_연속이_끊긴다() {
        var desk = desk();
        solve(desk);
        solve(desk);
        var task = desk.state().task();
        assertThatThrownBy(() -> desk.submit(task.number(), "틀린 답 123456789", 1))
                .isInstanceOf(WorkDesk.WrongAnswer.class).hasMessageContaining("절반");
        assertThat(desk.state().streak()).isZero();
        assertThat(desk.state().rewardWon()).isEqualTo(2_500);
        assertThat(solve(desk)).isEqualTo(2_500);
        assertThat(solve(desk)).isEqualTo(5_000);   // 다시 처음부터
        assertThat(desk.timings().get(2).wrongAnswers()).isEqualTo(1);
    }

    @Test
    void 긴급_업무는_마감_안에_끝내면_두_배고_놓치면_풀린다() {
        var desk = desk();
        assertThat(desk.startUrgent(100, 30)).isTrue();
        assertThat(desk.startUrgent(101, 30)).isFalse();   // 이미 긴급
        assertThat(desk.state().urgentUntilSecond()).isEqualTo(130);
        assertThat(desk.state().rewardWon()).isEqualTo(10_000);
        assertThat(solve(desk)).isEqualTo(10_000);
        assertThat(desk.urgentDone()).isEqualTo(1);

        assertThat(desk.startUrgent(200, 30)).isTrue();
        desk.postponeUrgent(5);                             // 훈계 중 5초는 세지 않는다
        assertThat(desk.expireUrgent(234)).isFalse();
        assertThat(desk.expireUrgent(236)).isTrue();
        assertThat(desk.urgentMissed()).isEqualTo(1);
        assertThat(desk.state().urgentUntilSecond()).isEqualTo(-1);
        assertThat(desk.state().rewardWon()).isEqualTo(5_000 + 0);   // 연속 2번째라 보너스 없음
    }

    @Test
    void 실적_목표를_채우면_퇴근_때_한_번_성과급을_준다() {
        var short_ = desk();
        short_.setGoal(3, 6_000);
        solve(short_);
        assertThat(short_.payGoalBonus()).isZero();          // 못 채움

        var done = desk();
        done.setGoal(2, 4_000);
        solve(done);
        solve(done);
        long cash = done.wallet().balance().cashWon();
        assertThat(done.payGoalBonus()).isEqualTo(4_000);
        assertThat(done.payGoalBonus()).isZero();            // 한 번만
        assertThat(done.wallet().balance().cashWon()).isEqualTo(cash + 4_000);
        assertThat(done.wallet().balance().workIncomeWon()).isEqualTo(5_000 + 5_000 + 4_000);
    }

    @Test
    void 연습_책상에는_긴급_업무와_목표가_없다() {
        var practice = new WorkDesk(10_000_000, 5_000, 20, 0, true);
        practice.setGoal(5, 10_000);
        assertThat(practice.startUrgent(10, 30)).isFalse();
        assertThat(practice.state().goalTasks()).isZero();
    }

    @Test
    void 영수증_정산은_허용된_영수증만_더하고_어려우면_더_많다() {
        var random = new SplittableRandom(3);
        for (int i = 0; i < 50; i++) {
            boolean hard = i % 2 == 0;
            var made = TaskFactory.receipt(random, hard);
            @SuppressWarnings("unchecked")
            var items = (List<Map<String, Object>>) made.data().get("items");
            assertThat(items).hasSizeBetween(hard ? 5 : 3, hard ? 6 : 4);
            long total = items.stream().mapToLong(item -> (long) item.get("amountWon")).sum();
            long answer = Long.parseLong(made.answer());
            assertThat(answer).isPositive().isLessThan(total);   // 빼야 할 영수증이 늘 하나 이상 있다
        }
    }

    @Test
    void 어려운_엑셀은_네다섯_행이고_어려운_결재는_증빙을_본다() {
        var random = new SplittableRandom(5);
        for (int i = 0; i < 40; i++) {
            @SuppressWarnings("unchecked")
            var rows = (List<?>) TaskFactory.sheet(random, true).data().get("rows");
            assertThat(rows).hasSizeBetween(4, 5);
            var made = TaskFactory.make(random, new ArrayDeque<>(), true);
            assertThat(made.kind()).isNotEqualTo("mail");
            if (made.kind().equals("approval")) {
                assertThat(made.data()).containsKey("attachment");
                if (made.data().get("attachment").equals("첨부 없음")) assertThat(made.answer()).isEqualTo("REJECT");
            }
        }
    }

    @Test
    void 건너뛰면_수당_없이_다음_업무로_가고_연속이_끊기며_목표에_세지_않는다() {
        var desk = desk();
        desk.setGoal(2, 4_000);
        solve(desk);
        solve(desk);
        long income = desk.wallet().balance().workIncomeWon();
        var task = desk.state().task();
        assertThat(desk.startUrgent(10, 30)).isTrue();
        assertThat(desk.skip(task.number(), 1)).isTrue();          // 긴급이었다
        assertThat(desk.urgentMissed()).isEqualTo(1);
        assertThat(desk.skipped()).isEqualTo(1);
        assertThat(desk.state().task().number()).isEqualTo(task.number() + 1);
        assertThat(desk.state().streak()).isZero();
        assertThat(desk.wallet().balance().workIncomeWon()).isEqualTo(income);
        assertThat(desk.wallet().balance().completedTasks()).isEqualTo(2);
        assertThat(solve(desk)).isEqualTo(5_000);                  // 번호가 건너뛰어도 수당을 받는다
        assertThat(desk.wallet().balance().completedTasks()).isEqualTo(3);
        assertThatThrownBy(() -> desk.skip(1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkDesk(10_000_000, 5_000, 20, 0, true).skip(1, 1))
                .isInstanceOf(IllegalStateException.class);
    }
}
