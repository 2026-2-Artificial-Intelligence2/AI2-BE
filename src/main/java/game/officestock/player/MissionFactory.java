package game.officestock.player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * 특명 업무: 30~90초 걸리는 어려운 문제. 부장님이 제안하고 받을지는 플레이어가 고른다.
 * 세금계산서 대조(다른 줄 찾기), 재고 맞추기(입출고 계산), 해외 출장 정산(환율·한도).
 */
final class MissionFactory {
    private MissionFactory() {}

    static TaskFactory.Made make(RandomGenerator random) {
        return switch (random.nextInt(3)) {
            case 0 -> invoice(random);
            case 1 -> inventory(random);
            default -> travel(random);
        };
    }

    // ── 세금계산서 대조 ───────────────────────────────────
    private static final List<String> GOODS = List.of("A4 복사용지", "토너 카트리지", "사무용 의자", "모니터 받침대",
            "USB 허브", "무선 마우스", "화이트보드 마커", "파일 바인더", "택배 상자", "포장 테이프", "명함 인쇄",
            "회의용 생수", "서류 파쇄기", "멀티탭", "노트북 파우치", "스테이플러 심");

    static TaskFactory.Made invoice(RandomGenerator random) {
        var goods = new ArrayList<>(GOODS);
        Collections.shuffle(goods, random);
        int count = 6;
        int wrong = random.nextInt(count);
        boolean quantityDiffers = random.nextBoolean();
        var order = new ArrayList<Map<String, Object>>();
        var invoice = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < count; i++) {
            long quantity = random.nextInt(2, 40);
            long price = random.nextInt(3, 60) * 500L;
            order.add(Map.of("name", goods.get(i), "quantity", quantity, "priceWon", price));
            long q = quantity, p = price;
            if (i == wrong) {
                // 비슷해 보이게: 수량은 자리 바꿈·1 차이, 단가는 500원 차이
                if (quantityDiffers) q = quantity >= 10 && quantity % 10 != quantity / 10 ? (quantity % 10) * 10 + quantity / 10 : quantity + 1;
                else p = price + (random.nextBoolean() ? 500 : -500);
                if (p <= 0) p = price + 500;
            }
            invoice.add(Map.of("name", goods.get(i), "quantity", q, "priceWon", p));
        }
        var data = new LinkedHashMap<String, Object>();
        data.put("vendor", List.of("한빛유통", "새봄마트", "푸른상사", "누리테크", "다온상사").get(random.nextInt(5)));
        data.put("order", order);
        data.put("invoice", invoice);
        data.put("choices", goods.subList(0, count));
        data.put("rule", "발주서와 세금계산서를 줄마다 비교해 수량이나 단가가 다른 품목 하나를 고른다.");
        return new TaskFactory.Made("invoice", "특명 · 세금계산서 대조", data, goods.get(wrong),
                "그 품목은 두 서류가 같습니다. 수량과 단가를 한 줄씩 다시 보세요.");
    }

    // ── 재고 맞추기 ──────────────────────────────────────
    private record Move(String label, int sign) {}

    private static final List<Move> MOVES = List.of(new Move("입고", 1), new Move("반품 입고", 1),
            new Move("출고", -1), new Move("파손 폐기", -1), new Move("샘플 출고", -1));

    static TaskFactory.Made inventory(RandomGenerator random) {
        var item = GOODS.get(random.nextInt(GOODS.size()));
        long stock = random.nextInt(8, 31) * 10L;
        long start = stock;
        var lines = new ArrayList<Map<String, Object>>();
        int days = 6;
        for (int i = 0; i < days; i++) {
            Move move = MOVES.get(random.nextInt(MOVES.size()));
            long amount = random.nextInt(1, 13) * 5L;
            if (move.sign() < 0 && stock - amount < 0) move = MOVES.get(0);
            stock += move.sign() * amount;
            lines.add(Map.of("day", "12월 " + (i + 2) + "일", "kind", move.label(), "amount", amount));
        }
        var data = new LinkedHashMap<String, Object>();
        data.put("item", item);
        data.put("opening", start);
        data.put("lines", lines);
        data.put("rule", "입고·반품 입고는 더하고 출고·파손 폐기·샘플 출고는 뺀다. 12월 7일 마감 재고(개)를 입력한다.");
        return new TaskFactory.Made("inventory", "특명 · 재고 맞추기 · " + item, data, Long.toString(stock),
                "마감 재고가 맞지 않습니다. 더하고 빼는 줄을 다시 보세요.");
    }

    // ── 해외 출장 정산 ────────────────────────────────────
    static final long USD_RATE = 1_400, JPY_RATE_PER_1000 = 9_500, MEAL_LIMIT_USD = 50;

    static TaskFactory.Made travel(RandomGenerator random) {
        boolean usd = random.nextBoolean();
        var items = new ArrayList<Map<String, Object>>();
        long total = 0;
        if (usd) {
            // 달러: 5달러 단위, 식비는 한 건 50달러까지만
            String[][] kinds = {{"호텔 1박", "lodging"}, {"택시", "transport"}, {"거래처 저녁", "meal"}, {"점심", "meal"}};
            for (var kind : kinds) {
                long amount = kind[1].equals("lodging") ? random.nextInt(24, 41) * 5L
                        : kind[1].equals("meal") ? random.nextInt(6, 17) * 5L : random.nextInt(3, 11) * 5L;
                long allowed = kind[1].equals("meal") ? Math.min(amount, MEAL_LIMIT_USD) : amount;
                total += allowed * USD_RATE;
                items.add(Map.of("name", kind[0], "amount", amount, "currency", "USD"));
            }
        } else {
            // 엔화: 1,000엔 단위, 식비는 한 건 5,000엔까지만
            String[][] kinds = {{"비즈니스호텔 1박", "lodging"}, {"신칸센", "transport"}, {"거래처 저녁", "meal"}, {"점심", "meal"}};
            for (var kind : kinds) {
                long amount = kind[1].equals("lodging") ? random.nextInt(8, 16) * 1_000L
                        : kind[1].equals("meal") ? random.nextInt(2, 9) * 1_000L : random.nextInt(5, 15) * 1_000L;
                long allowed = kind[1].equals("meal") ? Math.min(amount, 5_000) : amount;
                total += allowed / 1_000 * JPY_RATE_PER_1000;
                items.add(Map.of("name", kind[0], "amount", amount, "currency", "JPY"));
            }
        }
        var data = new LinkedHashMap<String, Object>();
        data.put("items", items);
        data.put("rate", usd ? "1달러 = 1,400원" : "1,000엔 = 9,500원");
        data.put("rule", usd ? "식비(저녁·점심)는 한 건 50달러까지만 정산한다. 원화로 바꾼 정산 합계(원)를 입력한다."
                : "식비(저녁·점심)는 한 건 5,000엔까지만 정산한다. 원화로 바꾼 정산 합계(원)를 입력한다.");
        return new TaskFactory.Made("travel", "특명 · 해외 출장 정산", data, Long.toString(total),
                "정산 합계가 맞지 않습니다. 식비 한도와 환율을 다시 보세요.");
    }
}
