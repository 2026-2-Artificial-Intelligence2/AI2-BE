package game.officestock.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import game.officestock.TestDatabase;
import game.officestock.profile.PlayRecord;
import game.officestock.profile.PlayRecordService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"game.admin-token=test-admin-token", "game.playtest-log=build/test-playtest.csv"})
@Import(TestDatabase.class)
class AdminApiTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    TestRestTemplate http;
    @Autowired
    PlayRecordService records;

    private ResponseEntity<String> get(String path, String token) {
        var headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    @Test
    void 가동_감시와_관리자_페이지는_토큰_없이_열리고_데이터는_토큰이_있어야_한다() {
        assertThat(get("/health", null).getBody()).isEqualTo("ok");
        var page = get("/admin", null);
        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page.getBody()).contains("관리자 토큰");
        assertThat(get("/admin/api/status", null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(get("/admin/api/status", "wrong").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(get("/admin/api/records.csv", null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(post("/admin/api/maintenance", "{\"on\":true}", null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private ResponseEntity<String> post(String path, String json, String token) {
        var headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, HttpMethod.POST, new HttpEntity<>(json, headers), String.class);
    }

    @Test
    void 점검_대기를_켜고_끈다() throws Exception {
        var on = JSON.readTree(post("/admin/api/maintenance", "{\"on\":true,\"message\":\"10분 뒤 점검\"}", "test-admin-token").getBody());
        assertThat(on.path("maintenance").asText()).isEqualTo("10분 뒤 점검");
        var status = JSON.readTree(get("/admin/api/status", "test-admin-token").getBody());
        assertThat(status.path("maintenance").asText()).isEqualTo("10분 뒤 점검");
        assertThat(status.path("playingRooms").asLong()).isZero();
        var off = JSON.readTree(post("/admin/api/maintenance", "{\"on\":false}", "test-admin-token").getBody());
        assertThat(off.path("maintenance").isNull()).isTrue();
    }

    @Test
    void 판_기록을_찾고_플레이어별로_묶고_CSV로_준다() throws Exception {
        var now = Instant.now();
        records.saveAll(List.of(
                new PlayRecord(now, "111111", "multi", 600, 2, "관리테스트김", 1, 10_000_000, 11_000_000, false,
                        40_000, 10, 2, 1, 5, 0),
                new PlayRecord(now, "111111", "multi", 600, 2, "=관리테스트이", 2, 10_000_000, 9_000_000, false,
                        8_000, 2, 0, 0, 12, 0),
                new PlayRecord(now.plusSeconds(1), "222222", "solo", 300, 1, "관리테스트김", 1, 10_000_000, 9_500_000,
                        false, 12_000, 3, 1, 0, 4, 0),
                // 같은 기기가 이름을 바꿔 두 판, 다른 기기가 같은 이름으로 한 판
                new PlayRecord(now, "333333", "solo", 300, 1, "기기테스트갑", 1, 10_000_000, 10_100_000, false,
                        0, 0, 0, 0, 1, 0).withDevice("a".repeat(64)),
                new PlayRecord(now.plusSeconds(2), "444444", "solo", 300, 1, "기기테스트을", 1, 10_000_000, 10_300_000, false,
                        0, 0, 0, 0, 1, 0).withDevice("a".repeat(64)),
                new PlayRecord(now.plusSeconds(3), "555555", "solo", 300, 1, "기기테스트갑", 1, 10_000_000, 9_900_000, false,
                        0, 0, 0, 0, 1, 0).withDevice("b".repeat(64))));

        var status = JSON.readTree(get("/admin/api/status", "test-admin-token").getBody());
        assertThat(status.path("system").path("heapMaxBytes").asLong()).isPositive();
        assertThat(status.path("recordsTotal").asLong()).isGreaterThanOrEqualTo(3);
        assertThat(status.path("rooms").isArray()).isTrue();
        assertThat(status.path("summary").isArray()).isTrue();

        JsonNode found = JSON.readTree(get("/admin/api/records?player=관리테스트김", "test-admin-token").getBody());
        assertThat(found).hasSize(2);
        assertThat(found.get(0).path("mode").asText()).isEqualTo("solo");   // 최근 판부터
        assertThat(found.get(1).path("returnPercent").asDouble()).isEqualTo(10.0);
        JsonNode solo = JSON.readTree(get("/admin/api/records?player=관리테스트&mode=solo", "test-admin-token").getBody());
        assertThat(solo).hasSize(1);

        JsonNode players = JSON.readTree(get("/admin/api/players?player=관리테스트김", "test-admin-token").getBody());
        assertThat(players).hasSize(1);
        var kim = players.get(0);
        assertThat(kim.path("games").asLong()).isEqualTo(2);
        assertThat(kim.path("soloGames").asLong()).isEqualTo(1);
        assertThat(kim.path("wins").asLong()).isEqualTo(1);
        assertThat(kim.path("tasks").asLong()).isEqualTo(13);
        assertThat(kim.path("wrongAnswers").asLong()).isEqualTo(3);
        assertThat(kim.path("averageReturn").asDouble()).isEqualTo(2.5);

        JsonNode byDevice = JSON.readTree(get("/admin/api/players?player=기기테스트", "test-admin-token").getBody());
        assertThat(byDevice).hasSize(2);   // 기기 a(이름 둘)와 기기 b
        var deviceA = byDevice.get(1);
        assertThat(deviceA.path("player").asText()).isEqualTo("기기테스트을");   // 가장 최근 이름
        assertThat(deviceA.path("games").asLong()).isEqualTo(2);
        assertThat(deviceA.path("names").asText()).contains("기기테스트갑").contains("기기테스트을");
        var tag = deviceA.path("tag").asText();
        assertThat(tag).matches("\\d{4}");
        JsonNode byTag = JSON.readTree(get("/admin/api/records?player=%23" + tag, "test-admin-token").getBody());
        assertThat(byTag).allMatch(r -> r.path("tag").asText().equals(tag));
        JsonNode byHash = JSON.readTree(get("/admin/api/records?device=" + "a".repeat(64), "test-admin-token").getBody());
        assertThat(byHash).hasSize(2);

        var csv = get("/admin/api/records.csv?player=관리테스트", "test-admin-token");
        assertThat(csv.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("play-records-");
        assertThat(csv.getBody()).startsWith("﻿끝난 시각,").contains(",관리테스트김,").contains(",'=관리테스트이,");
    }
}
