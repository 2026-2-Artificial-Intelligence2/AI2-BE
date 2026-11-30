package game.officestock.room;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class WorkRulesTest {
    @Test
    void 성과급_단계는_판_길이에_비례하고_어려울수록_크다() {
        var ten = LobbySocket.goalTiers(600);
        assertThat(ten).extracting(t -> t.tasks()).containsExactly(10, 15, 20, 25);
        assertThat(ten).extracting(t -> t.bonusWon()).containsExactly(10_000L, 25_000L, 50_000L, 100_000L);
        assertThat(ten.get(2).maxWrongPercent()).isEqualTo(10);
        assertThat(ten.get(3).flawless()).isTrue();
        var five = LobbySocket.goalTiers(300);
        assertThat(five).extracting(t -> t.bonusWon()).containsExactly(5_000L, 13_000L, 25_000L, 50_000L);
        assertThat(LobbySocket.maxMissionOffers(600)).isEqualTo(3);
        assertThat(LobbySocket.maxMissionOffers(300)).isEqualTo(2);
    }
}
