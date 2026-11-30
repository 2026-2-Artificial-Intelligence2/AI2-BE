package game.officestock.admin;

import game.officestock.announcement.AnnouncementService;
import game.officestock.profile.PlayRecordService;
import game.officestock.room.LobbySocket;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 관리자 페이지(/admin)와 그 데이터. 데이터는 ADMIN_TOKEN(설정 game.admin-token)을 Authorization: Bearer로 보내야 준다.
 * 토큰을 정하지 않으면 데이터는 404로 막힌다. /health는 가동 감시용으로 누구나 부를 수 있다.
 */
@RestController
class AdminController {
    static final ZoneId KST = ZoneId.of("Asia/Seoul");
    /** 1분에 이만큼 틀리면 그 주소는 잠시 막는다. */
    private static final int MAX_FAILURES_PER_MINUTE = 10;

    private final byte[] token;
    private final LobbySocket lobbies;
    private final PlayRecordService records;
    private final RecentLogs logs;
    private final AnnouncementService announcements;
    private final Map<String, long[]> failures = new ConcurrentHashMap<>();

    AdminController(@Value("${game.admin-token:}") String token, LobbySocket lobbies, PlayRecordService records,
                    RecentLogs logs, AnnouncementService announcements) {
        this.token = token == null || token.isBlank() ? null : token.strip().getBytes(StandardCharsets.UTF_8);
        this.lobbies = lobbies;
        this.records = records;
        this.logs = logs;
        this.announcements = announcements;
    }

    @GetMapping("/health")
    ResponseEntity<String> health() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.TEXT_PLAIN).body("ok");
    }

    @GetMapping({"/admin", "/admin/", "/admin/announcements", "/admin/announcements/"})
    ResponseEntity<byte[]> page() throws IOException {
        var html = new ClassPathResource("admin/index.html").getContentAsByteArray();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.TEXT_HTML)
                .header("X-Robots-Tag", "noindex").header("X-Frame-Options", "DENY")
                .header("Referrer-Policy", "no-referrer").body(html);
    }

    @GetMapping("/admin/api/status")
    ResponseEntity<?> status(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @RequestHeader(value = "X-Forwarded-For", required = false) String forwarded) {
        var denied = check(auth, forwarded);
        if (denied != null) return denied;
        var body = new LinkedHashMap<String, Object>();
        body.put("now", Instant.now());
        body.put("system", SystemStats.read());
        var rooms = lobbies.roomsView();
        body.put("rooms", rooms);
        body.put("maintenance", lobbies.maintenance());
        // 배포 스크립트가 기다리는 수: 진행 중인 판(튜토리얼 제외, 튜토리얼은 안내에서 멈춰 끝없이 이어질 수 있다).
        body.put("playingRooms", rooms.stream().filter(r -> "playing".equals(r.get("state"))
                && !"tutorial".equals(r.get("mode"))).count());
        body.put("playersOnline", rooms.stream().mapToInt(r -> (int) r.get("connected")).sum());
        var today = ZonedDateTime.now(KST).toLocalDate().atStartOfDay(KST).toInstant();
        body.put("recordsTotal", records.total());
        body.put("recordsToday", records.since(today));
        body.put("summary", records.summary());
        long[] counts = logs.counts();
        body.put("warnings", counts[0]);
        body.put("errors", counts[1]);
        body.put("logs", logs.recent());
        return noStore(body);
    }

    @GetMapping("/admin/api/records")
    ResponseEntity<?> records(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @RequestHeader(value = "X-Forwarded-For", required = false) String forwarded,
                              @RequestParam(defaultValue = "") String player, @RequestParam(defaultValue = "") String device,
                              @RequestParam(defaultValue = "") String mode,
                              @RequestParam(defaultValue = "0") int offset, @RequestParam(defaultValue = "100") int limit) {
        var denied = check(auth, forwarded);
        if (denied != null) return denied;
        return noStore(records.search(player, device, mode, offset, limit));
    }

    /** 점검 대기 켜기·끄기. 본문 {"on": true, "message": "…"}(message는 비우면 기본 문구). 배포 스크립트가 부른다. */
    @PostMapping("/admin/api/maintenance")
    ResponseEntity<?> maintenance(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @RequestHeader(value = "X-Forwarded-For", required = false) String forwarded,
                                  @RequestBody Map<String, Object> body) {
        var denied = check(auth, forwarded);
        if (denied != null) return denied;
        if (Boolean.TRUE.equals(body.get("on"))) {
            var message = body.get("message") instanceof String text ? text : null;
            if (message != null && message.length() > 200) message = message.substring(0, 200);
            lobbies.startMaintenance(message);
        } else {
            lobbies.stopMaintenance();
        }
        var result = new LinkedHashMap<String, Object>();
        result.put("maintenance", lobbies.maintenance());
        return noStore(result);
    }

    @GetMapping("/admin/api/players")
    ResponseEntity<?> players(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @RequestHeader(value = "X-Forwarded-For", required = false) String forwarded,
                              @RequestParam(defaultValue = "") String player, @RequestParam(defaultValue = "200") int limit) {
        var denied = check(auth, forwarded);
        if (denied != null) return denied;
        return noStore(records.players(player, limit));
    }

    @GetMapping("/admin/api/announcements")
    ResponseEntity<?> announcements(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                    @RequestHeader(value = "X-Forwarded-For", required = false) String forwarded) {
        var denied = check(auth, forwarded);
        return denied != null ? denied : noStore(announcements.list());
    }

    @PostMapping("/admin/api/announcements")
    ResponseEntity<?> publishAnnouncement(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                          @RequestHeader(value = "X-Forwarded-For", required = false) String forwarded,
                                          @RequestBody AnnouncementService.Draft draft) {
        var denied = check(auth, forwarded);
        if (denied != null) return denied;
        try {
            return noStore(announcements.publish(draft));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    record AnnouncementPreview(String body) {}

    @PostMapping("/admin/api/announcements/preview")
    ResponseEntity<?> previewAnnouncement(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                          @RequestHeader(value = "X-Forwarded-For", required = false) String forwarded,
                                          @RequestBody AnnouncementPreview draft) {
        var denied = check(auth, forwarded);
        if (denied != null) return denied;
        try {
            return noStore(announcements.preview(draft.body()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PutMapping("/admin/api/announcements/{id}")
    ResponseEntity<?> updateAnnouncement(@PathVariable("id") long id,
                                         @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                         @RequestHeader(value = "X-Forwarded-For", required = false) String forwarded,
                                         @RequestBody AnnouncementService.Draft draft) {
        var denied = check(auth, forwarded);
        if (denied != null) return denied;
        try {
            var updated = announcements.update(id, draft);
            if (updated.isPresent()) return noStore(updated.get());
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "수정할 공지를 찾을 수 없어요."));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @GetMapping("/admin/api/records.csv")
    ResponseEntity<?> csv(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                          @RequestHeader(value = "X-Forwarded-For", required = false) String forwarded,
                          @RequestParam(defaultValue = "") String player, @RequestParam(defaultValue = "") String device,
                          @RequestParam(defaultValue = "") String mode) {
        var denied = check(auth, forwarded);
        if (denied != null) return denied;
        var rows = records.search(player, device, mode, 0, PlayRecordService.MAX_LIMIT);
        var out = new StringBuilder("﻿");   // 엑셀이 한글을 깨지 않게
        out.append("끝난 시각,방,모드,근무 시간(초),인원,이름,꼬리표,순위,시작 자금,최종 자산,수익률(%),파산,업무 수당,업무 건수,오답,면담,매매,대출 상환\n");
        var time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(KST);
        for (var r : rows) out.append(csvLine(List.of(time.format(r.getFinishedAt()), r.getRoom(), r.getMode(),
                r.getSessionSeconds(), r.getPlayerCount(), r.getPlayer(), r.getTag() == null ? "" : "#" + r.getTag(), r.getRank(), r.getStartingCashWon(),
                r.getNetWorthWon(), String.format("%.2f", r.getReturnPercent()), r.isBankrupt(), r.getWorkIncomeWon(),
                r.getCompletedTasks(), r.getWrongAnswers(), r.getMeetings(), r.getTrades(), r.getLoanWon())));
        var name = "play-records-" + DateTimeFormatter.ofPattern("yyyyMMdd-HHmm").withZone(KST).format(Instant.now()) + ".csv";
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .body(out.toString());
    }

    /** 쉼표·따옴표를 감싸고, =·+·-·@로 시작하는 이름은 엑셀이 수식으로 읽지 않게 앞에 '를 붙인다. */
    static String csvLine(List<?> values) {
        var line = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) line.append(',');
            var v = String.valueOf(values.get(i));
            if (values.get(i) instanceof String && !v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) v = "'" + v;
            if (v.contains(",") || v.contains("\"") || v.contains("\n")) v = "\"" + v.replace("\"", "\"\"") + "\"";
            line.append(v);
        }
        return line.append('\n').toString();
    }

    private static ResponseEntity<Object> noStore(Object body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    /** 통과면 null, 아니면 돌려줄 응답. */
    private ResponseEntity<?> check(String auth, String forwarded) {
        if (token == null) return ResponseEntity.notFound().build();
        String client = forwarded == null ? "-" : forwarded.split(",")[0].strip();
        long minute = System.currentTimeMillis() / 60_000;
        var window = failures.get(client);
        if (window != null && window[0] == minute && window[1] >= MAX_FAILURES_PER_MINUTE)
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of("message", "잠시 뒤 다시 시도하세요."));
        String given = auth != null && auth.startsWith("Bearer ") ? auth.substring(7).strip() : "";
        if (MessageDigest.isEqual(token, given.getBytes(StandardCharsets.UTF_8))) return null;
        failures.compute(client, (k, w) -> w == null || w[0] != minute ? new long[]{minute, 1} : new long[]{minute, w[1] + 1});
        if (failures.size() > 1000) failures.clear();
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "관리자 토큰이 맞지 않습니다."));
    }
}
