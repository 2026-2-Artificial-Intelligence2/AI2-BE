package game.officestock.room;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import game.officestock.TestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실제 서버를 띄우고 WebSocket으로 한 판을 끝까지 해 본다: 회원 가입·비회원 → 방 만들기·입장 → 시작 → 매매 →
 * 퇴근 정산 → 회원 결과만 저장. 근무 시간은 8초로 줄인다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"game.session-seconds=8", "game.playtest-log=build/test-playtest.csv"})
@Import(TestDatabase.class)
class GameFlowTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    LobbySocket lobbies;

    private final List<Client> clients = new ArrayList<>();

    /** 받은 메시지를 모두 쌓아 두고, 조건에 맞는 메시지를 기다리는 테스트용 접속. */
    final class Client extends TextWebSocketHandler {
        final List<JsonNode> received = new CopyOnWriteArrayList<>();
        WebSocketSession session;

        @Override
        protected void handleTextMessage(WebSocketSession s, TextMessage message) throws Exception {
            received.add(JSON.readTree(message.getPayload()));
        }

        void send(String command) throws Exception {
            session.sendMessage(new TextMessage(command));
        }

        /** 보낸 뒤 새로 온 메시지 가운데 type이 맞고 조건을 만족하는 첫 메시지. */
        JsonNode request(String command, String type) throws Exception {
            int from = received.size();
            send(command);
            return await(type, m -> true, from);
        }

        JsonNode await(String type, Predicate<JsonNode> condition, int from) throws InterruptedException {
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (System.nanoTime() < deadline) {
                for (int i = from; i < received.size(); i++) {
                    var m = received.get(i);
                    if (m.path("type").asText().equals(type) && condition.test(m)) return m;
                    if (m.path("type").asText().equals("error") && !type.equals("error"))
                        throw new AssertionError("서버 오류: " + m.path("message").asText());
                }
                Thread.sleep(20);
            }
            throw new AssertionError(type + " 메시지가 오지 않았습니다. 받은 것: " + received.stream()
                    .map(m -> m.path("type").asText()).toList());
        }
    }

    private Client connect() throws Exception {
        var client = new Client();
        // 시작할 때 오는 차트 메시지가 수백 KB라 받는 버퍼를 넉넉히 둔다(기본 8KB면 클라이언트가 연결을 끊는다).
        var container = jakarta.websocket.ContainerProvider.getWebSocketContainer();
        container.setDefaultMaxTextMessageBufferSize(4 * 1024 * 1024);
        client.session = new StandardWebSocketClient(container)
                .execute(client, "ws://localhost:" + port + "/ws/lobby").get(5, TimeUnit.SECONDS);
        clients.add(client);
        return client;
    }

    @AfterEach
    void close() throws Exception {
        for (var c : clients) if (c.session.isOpen()) c.session.close();
    }

    @Test
    void 튜토리얼은_안내에서_멈추고_실제_업무와_매매를_완료한다() throws Exception {
        var player = connect();
        player.send("TUTORIAL");
        var prompt = tutorialMarket(player, 0, "WORK", true);
        assertThat(prompt.path("second").asLong()).isZero();
        assertThat(player.request("SWITCH", "error").path("message").asText()).contains("튜토리얼");
        var startWork = player.await("work", m -> true, 0);
        var symbol = prompt.path("tutorial").path("symbol").asText();

        int from = player.received.size();
        int liveMessages = from;
        player.send("TUTORIAL CONTINUE WORK");
        player.await("market", m -> !m.path("tutorial").path("paused").asBoolean()
                && m.path("second").asLong() > 0, from);
        submitSheet(player, startWork);

        tutorialMarket(player, from, "OPEN_MARKET", true);
        from = player.received.size();
        player.send("TUTORIAL CONTINUE WORK");
        Thread.sleep(1200);
        assertThat(player.received.subList(from, player.received.size())).isEmpty();

        playTutorialStep(player, "OPEN_MARKET", "SWITCH", "SELECT_STOCK");
        playTutorialStep(player, "SELECT_STOCK", "TUTORIAL ACTION SELECT_STOCK", "BUY");
        var bought = playTutorialStep(player, "BUY", "BUY " + symbol + " 1", "HOLDINGS");
        assertThat(bought.path("holdings").path(symbol).asInt()).isEqualTo(1);
        playTutorialStep(player, "HOLDINGS", "TUTORIAL ACTION HOLDINGS", "RUMOR");

        from = player.received.size();
        player.send("TUTORIAL CONTINUE RUMOR");
        var rumor = player.await("market", m -> m.path("tutorial").path("eventReady").asBoolean(), from);
        assertThat(rumor.path("newsKind").asText()).isEqualTo("rumor");
        assertThat(rumor.path("headline").asText()).contains("협상 결렬설");
        player.send("TUTORIAL ACTION RUMOR");
        tutorialMarket(player, from, "NEWS", true);

        from = player.received.size();
        player.send("TUTORIAL CONTINUE NEWS");
        var news = player.await("market", m -> m.path("tutorial").path("eventReady").asBoolean(), from);
        assertThat(news.path("newsKind").asText()).isEqualTo("news");
        assertThat(news.path("headline").asText()).contains("신규 계약 체결");
        assertThat(news.path("prices").path(symbol).asLong()).isGreaterThan(rumor.path("prices").path(symbol).asLong());
        player.send("TUTORIAL ACTION NEWS");
        tutorialMarket(player, from, "BOSS", true);

        from = player.received.size();
        player.send("TUTORIAL CONTINUE BOSS");
        assertThat(tutorialMarket(player, from, "BOSS", false).path("walking").asBoolean()).isTrue();
        player.send("SWITCH");
        tutorialMarket(player, from, "WORK_AGAIN", true);
        var currentWork = player.await("work", m -> m.path("desk").path("task").path("number").asInt() == 2, liveMessages);
        from = player.received.size();
        player.send("TUTORIAL CONTINUE WORK_AGAIN");
        tutorialMarket(player, from, "WORK_AGAIN", false);
        submitSheet(player, currentWork);
        var look = tutorialMarket(player, from, "LOOK", true);
        assertThat(look.path("suspicion").asInt()).isLessThan(45);
        from = player.received.size();
        player.send("TUTORIAL CONTINUE LOOK");
        tutorialMarket(player, from, "LOOK", false);
        player.send("DANCE ON");
        player.await("market", m -> m.path("dance").path("waivers").asInt() == 1, from);
        player.send("DANCE OFF");
        player.send("TUTORIAL ACTION LOOK");
        tutorialMarket(player, from, "REOPEN_MARKET", true);
        playTutorialStep(player, "REOPEN_MARKET", "SWITCH", "SELL");
        from = player.received.size();
        var sold = playTutorialStep(player, "SELL", "SELL " + symbol + " 1", "TRADES");
        assertThat(sold.path("holdings").path(symbol).asInt()).isZero();
        assertThat(sold.path("dance").path("waivers").asInt()).isZero();
        assertThat(player.await("fill", m -> m.path("side").asText().equals("매도"), from)
                .path("feeWon").asLong()).isZero();
        long paid = bought.path("portfolio").path("positions").path(symbol).path("costWon").asLong();
        assertThat(paid).isPositive();
        assertThat(sold.path("portfolio").path("realizedWon").asLong()).isGreaterThanOrEqualTo(Math.max(1, paid / 20));
        playTutorialStep(player, "TRADES", "TUTORIAL ACTION TRADES", "DONE");
        player.request("LEAVE", "closed");
        assertThat(player.received).noneMatch(m -> m.path("type").asText().equals("result"));
    }

    private static JsonNode tutorialMarket(Client player, int from, String step, boolean paused) throws Exception {
        return player.await("market", m -> step.equals(m.path("tutorial").path("step").asText())
                && m.path("tutorial").path("paused").asBoolean() == paused, from);
    }

    private static JsonNode playTutorialStep(Client player, String step, String action, String next) throws Exception {
        int from = player.received.size();
        player.send("TUTORIAL CONTINUE " + step);
        tutorialMarket(player, from, step, false);
        player.send(action);
        return tutorialMarket(player, from, next, true);
    }

    private static void submitSheet(Client player, JsonNode work) throws Exception {
        var task = work.path("desk").path("task");
        assertThat(task.path("kind").asText()).isEqualTo("sheet");
        long sum = 0;
        for (var row : task.path("data").path("rows")) sum += row.path("amount").asLong();
        player.send("WORK " + task.path("number").asLong() + " " + sum);
    }

    @Test
    void 텍스트_마이크_오류와_ID가_붙은_요청_응답을_구분한다() throws Exception {
        var player = connect();
        assertThat(player.await("hello", m -> true, 0).path("requestIds").asBoolean()).isTrue();

        // 기존 클라이언트와 동일한 텍스트 명령.
        player.request("CREATE", "state");

        int from = player.received.size();
        player.send("MIC 101");
        player.send("""
                {"requestId":"duration-1","command":"LENGTH 5"}
                """);
        var micError = player.await("error", m -> true, from);
        assertThat(micError.path("command").asText()).isEqualTo("MIC");
        assertThat(micError.has("requestId")).isFalse();
        from = player.received.indexOf(micError) + 1;
        player.await("state", m -> m.path("sessionSeconds").asInt() == 300, from);
        player.await("ack", m -> m.path("requestId").asText().equals("duration-1"), from);

        var invalidDuration = player.request("""
                {"requestId":"duration-2","command":"LENGTH 99"}
                """, "error");
        assertThat(invalidDuration.path("command").asText()).isEqualTo("LENGTH");
        assertThat(invalidDuration.path("requestId").asText()).isEqualTo("duration-2");

        var voiceError = player.request("VOICE SIGNAL P2 {}", "error");
        assertThat(voiceError.path("command").asText()).isEqualTo("VOICE SIGNAL");
        assertThat(voiceError.has("requestId")).isFalse();
        assertThat(player.received).noneMatch(m -> m.path("type").asText().equals("ack")
                && m.path("requestId").asText().equals("duration-2"));
    }

    @Test
    void 회원과_비회원이_한_판을_끝까지_하고_회원_결과만_저장된다() throws Exception {
        var tag = Long.toString(System.nanoTime() % 100_000);
        var member = connect();
        var guest = connect();

        var profile = member.request("SIGNUP 테스터" + tag + " secret1", "profile");
        var token = profile.path("token").asText();
        assertThat(token).isNotBlank();
        member.send("DEVICE abcdefghijklmnop-member");
        guest.send("DEVICE abcdefghijklmnop-guest1");
        var guestMessage = guest.request("GUEST 손님" + tag, "guest");
        assertThat(guestMessage.path("notice").asText()).contains("이 기기");

        var state = member.request("CREATE", "state");
        var code = state.path("code").asText();
        int before = member.received.size();
        guest.send("JOIN " + code);
        state = member.await("state", m -> m.path("members").size() == 2, before);
        assertThat(state.path("members").findValuesAsText("label")).containsExactly("테스터" + tag, "손님" + tag);
        assertThat(state.path("members").get(0).path("member").asBoolean()).isTrue();
        assertThat(state.path("members").get(1).path("member").asBoolean()).isFalse();

        before = member.received.size();
        member.send("START");
        var catalog = member.await("catalog", m -> true, before);
        var market = member.await("market", m -> true, before);
        var symbol = catalog.path("stocks").get(0).path("id").asText();
        assertThat(catalog.path("stocks").get(0).path("sector").asText()).isNotBlank();
        assertThat(market.path("recoveryLoanAvailableWon").asLong(-1)).isZero();
        assertThat(catalog.path("margin").path("leverages")).extracting(JsonNode::asInt).containsExactly(2, 3);

        assertThat(market.path("cashLoan").path("limitWon").asLong()).isEqualTo(2_000_000);
        assertThat(market.path("cashLoan").path("feePercent").asInt()).isEqualTo(5);
        assertThat(guest.request("CASH_LOAN 2000001", "error").path("message").asText()).contains("가능액");
        var borrowed = guest.request("CASH_LOAN 2000000", "work").path("desk").path("balance");
        assertThat(borrowed.path("cashWon").asLong()).isEqualTo(12_000_000);
        assertThat(borrowed.path("cashLoanRepayWon").asLong()).isEqualTo(2_100_000);
        var repaid = guest.request("REPAY_CASH_LOAN", "work").path("desk").path("balance");
        assertThat(repaid.path("cashWon").asLong()).isEqualTo(9_900_000);
        assertThat(repaid.path("cashLoanRepayWon").asLong(-1)).isZero();
        assertThat(guest.request("CASH_LOAN 1", "error").path("message").asText()).contains("한 번");
        int guestAfterLoan = guest.received.size();

        member.request("SWITCH", "view");
        long cashBefore = member.await("work", m -> true, before).path("desk").path("balance").path("cashWon").asLong();
        assertThat(member.request("LOAN 5000000", "error").path("message").asText()).contains("조건을 충족");
        assertThat(member.request("BUY " + symbol + " 3 x5", "error").path("message").asText()).contains("[2, 3]");
        int from = member.received.size();
        var fill = member.request("BUY " + symbol + " 3 x2", "fill");
        assertThat(fill.path("side").asText()).isEqualTo("신용 2배 매수");
        var balance = member.await("work", m -> true, from).path("desk").path("balance");
        assertThat(balance.path("cashWon").asLong()).isEqualTo(
                cashBefore - fill.path("amount").asLong() + fill.path("borrowedWon").asLong());
        assertThat(balance.path("loanRepayWon").asLong()).isZero();
        assertThat(member.request("CASH_LOAN 100000", "error").path("message").asText()).contains("신용 빚");
        int afterRejectedLoan = member.received.size();
        assertThat(member.request("BUY " + symbol + " 1 x3", "fill").path("side").asText()).isEqualTo("신용 3배 매수");
        var result = member.await("result", m -> true, afterRejectedLoan);
        var guestResult = guest.await("result", m -> true, guestAfterLoan);
        // 함께 하기 결과에는 명예의 전당 올리기가 없다(혼자 하기만).
        assertThat(result.has("share")).isFalse();
        assertThat(guestResult.has("share")).isFalse();
        assertThat(guest.request("SHARE abcdefghijklmnop0123 손님", "error").path("message").asText()).contains("혼자 하기");
        assertThat(result.path("standings").size()).isEqualTo(2);
        assertThat(result.path("awards").isArray()).isTrue();

        Integer saved = jdbc.queryForObject("""
                SELECT COUNT(*) FROM game_result r JOIN profile p ON p.id = r.profile_id
                WHERE p.name = ? AND r.mode = 'multi' AND r.player_count = 2 AND r.session_seconds = 8
                """, Integer.class, "테스터" + tag);
        assertThat(saved).isEqualTo(1);

        // 관리자 페이지용 기록은 회원·비회원 모두 한 줄씩 남는다.
        var played = jdbc.queryForList("""
                SELECT player, mode, player_count, trades, tag, device_hash, cash_loan_principal_won
                FROM play_record WHERE room = ? ORDER BY rank
                """, code);
        // 기기 열쇠를 보낸 화면은 꼬리표(이름#1234)가 붙고, 원문이 아니라 해시만 남는다.
        assertThat(played).allMatch(r -> String.valueOf(r.get("tag")).matches("\\d{4}")
                && String.valueOf(r.get("device_hash")).length() == 64);
        assertThat(played).extracting(r -> r.get("device_hash")).doesNotHaveDuplicates();
        assertThat(played).extracting(r -> r.get("player")).containsExactlyInAnyOrder("테스터" + tag, "손님" + tag);
        assertThat(played).allMatch(r -> r.get("mode").equals("multi") && ((Number) r.get("player_count")).intValue() == 2);
        assertThat(played).anyMatch(r -> ((Number) r.get("trades")).intValue() >= 1);
        assertThat(played).anyMatch(r -> r.get("player").equals("손님" + tag)
                && ((Number) r.get("cash_loan_principal_won")).longValue() == 2_000_000);

        // 다른 접속에서 열쇠로 자동 로그인
        var again = connect();
        assertThat(again.request("AUTOLOGIN " + token, "profile").path("name").asText()).isEqualTo("테스터" + tag);
    }

    @Test
    void 점검_대기_중에는_새_방을_막고_공지하며_풀면_다시_된다() throws Exception {
        var waiting = connect();
        waiting.await("hello", m -> m.path("device").asBoolean(), 0);
        lobbies.startMaintenance(null);
        try {
            waiting.await("maintenance", m -> m.path("message").asText().contains("점검"), 0);
            assertThat(waiting.request("CREATE", "error").path("message").asText()).contains("점검");
            assertThat(waiting.request("SOLO 5", "error").path("message").asText()).contains("점검");
            var late = connect();
            assertThat(late.await("hello", m -> true, 0).path("maintenance").asText()).contains("점검");
        } finally {
            int from = waiting.received.size();
            lobbies.stopMaintenance();
            waiting.await("maintenance", m -> m.path("message").isNull(), from);
        }
        assertThat(waiting.request("CREATE", "state").path("code").asText()).isNotBlank();
        assertThat(waiting.request("DEVICE 짧음", "error").path("message").asText()).contains("기기");
    }

    @Test
    void 솔로는_바로_시작하고_메신저와_입장이_막힌다() throws Exception {
        var tag = Long.toString(System.nanoTime() % 100_000);
        var player = connect();
        player.request("SIGNUP 솔로" + tag + " secret1", "profile");
        var state = player.request("SOLO 5", "state");
        var started = state.path("room").path("startedAt").isNull()
                ? player.await("state", m -> !m.path("room").path("startedAt").isNull(), 0) : state;
        assertThat(started.path("solo").asBoolean()).isTrue();
        assertThat(started.path("sessionSeconds").asLong()).isEqualTo(300);

        assertThat(player.request("CHAT ALL 안녕", "error").path("message").asText()).contains("메신저");
        var other = connect();
        assertThat(other.request("JOIN " + started.path("code").asText(), "error").path("message").asText())
                .contains("시작한");
        assertThat(player.request("SOLO 7", "error").path("message").asText()).contains("이미 방");
    }

    @Test
    void 음성_대화는_참여한_사람끼리만_연결_정보를_전달하고_끊기면_빠진다() throws Exception {
        var tag = Long.toString(System.nanoTime() % 100_000);
        var a = connect();
        var b = connect();
        var c = connect();
        a.request("GUEST 가" + tag, "guest");
        b.request("GUEST 나" + tag, "guest");
        c.request("GUEST 다" + tag, "guest");
        var code = a.request("CREATE", "state").path("code").asText();
        b.request("JOIN " + code, "state");
        c.request("JOIN " + code, "state");

        var config = a.request("VOICE JOIN", "voiceConfig");
        assertThat(config.path("iceServers").get(0).path("urls").asText()).startsWith("stun:");
        int from = a.received.size();
        b.send("VOICE JOIN");
        var state = a.await("state", m -> m.path("members").findValuesAsText("voice").stream()
                .filter(Boolean::parseBoolean).count() == 2, from);
        assertThat(state.path("members").get(2).path("voice").asBoolean()).isFalse();

        // 가 → 나: 그대로 전달된다
        from = b.received.size();
        a.send("VOICE SIGNAL 나" + tag + " {\"sdp\":{\"type\":\"offer\",\"sdp\":\"v=0\"}}");
        var relayed = b.await("voiceSignal", m -> true, from);
        assertThat(relayed.path("from").asText()).isEqualTo("가" + tag);
        assertThat(relayed.path("data").path("sdp").path("type").asText()).isEqualTo("offer");

        // 참여하지 않은 다에게는 못 보내고, 다는 보낼 수도 없다
        assertThat(a.request("VOICE SIGNAL 다" + tag + " {}", "error").path("message").asText()).contains("참여한 사람");
        assertThat(c.request("VOICE SIGNAL 가" + tag + " {}", "error").path("message").asText()).contains("먼저 음성");
        assertThat(a.request("VOICE SIGNAL 나" + tag + " [1]", "error").path("message").asText()).contains("JSON 객체");

        // 음소거가 모두에게 보인다
        from = c.received.size();
        b.send("VOICE MUTE");
        c.await("state", m -> m.path("members").get(1).path("muted").asBoolean(), from);

        // 나가 연결을 끊으면 음성에서 빠진다
        from = a.received.size();
        b.session.close();
        a.await("state", m -> !m.path("members").get(1).path("voice").asBoolean(), from);
    }

    @Test
    void 솔로_방에는_음성_대화가_없다() throws Exception {
        var player = connect();
        player.request("GUEST 혼자" + System.nanoTime() % 100_000, "guest");
        player.request("SOLO 5", "state");
        assertThat(player.request("VOICE JOIN", "error").path("message").asText()).contains("음성 대화가 없습니다");
    }
}
