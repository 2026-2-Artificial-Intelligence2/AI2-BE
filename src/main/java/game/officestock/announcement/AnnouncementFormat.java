package game.officestock.announcement;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 공지 본문에서 지원하는 서식만 화면에 전달한다. */
public final class AnnouncementFormat {
    private static final Pattern BOLD = Pattern.compile("\\*\\*([^*]+)\\*\\*");

    private AnnouncementFormat() {}

    public record Span(String text, boolean bold) {}
    public record Block(String kind, List<List<Span>> rows) {}

    static List<Block> blocks(String body) {
        if (body.isBlank()) return List.of();
        var blocks = new ArrayList<Block>();
        var rows = new ArrayList<List<Span>>();
        String previousKind = "paragraph";
        for (var line : body.split("\\R", -1)) {
            String kind = "paragraph";
            String text = line;
            if (line.startsWith("## ") && !line.substring(3).isBlank()) {
                kind = "heading";
                text = line.substring(3);
            } else if (line.startsWith("- ") && !line.substring(2).isBlank()) {
                kind = "list";
                text = line.substring(2);
            }
            if (!rows.isEmpty() && (!kind.equals(previousKind) || kind.equals("heading"))) {
                blocks.add(new Block(previousKind, List.copyOf(rows)));
                rows.clear();
            }
            rows.add(spans(text));
            previousKind = kind;
        }
        blocks.add(new Block(previousKind, List.copyOf(rows)));
        return List.copyOf(blocks);
    }

    private static List<Span> spans(String text) {
        var spans = new ArrayList<Span>();
        var bold = BOLD.matcher(text);
        int start = 0;
        while (bold.find()) {
            if (start < bold.start()) spans.add(new Span(text.substring(start, bold.start()), false));
            spans.add(new Span(bold.group(1), true));
            start = bold.end();
        }
        if (start < text.length()) spans.add(new Span(text.substring(start), false));
        return List.copyOf(spans);
    }
}
