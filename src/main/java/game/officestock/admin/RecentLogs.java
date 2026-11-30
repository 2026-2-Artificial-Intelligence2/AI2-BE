package game.officestock.admin;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.AppenderBase;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 최근 경고·오류 로그를 메모리에 조금(최근 KEEP개) 들고 있다가 관리자 페이지에 보여 준다.
 * 서버를 다시 켜면 비워진다(오래 볼 기록은 docker 로그에 있다).
 */
@Component
public class RecentLogs extends AppenderBase<ILoggingEvent> {
    static final int KEEP = 50;

    public record Entry(Instant at, String level, String logger, String message, String error) {}

    private final Deque<Entry> entries = new ArrayDeque<>();
    private long warnings, errors;

    @PostConstruct
    void attach() {
        if (!(LoggerFactory.getILoggerFactory() instanceof LoggerContext context)) return;
        setContext(context);
        setName("recent-logs");
        start();
        context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).addAppender(this);
    }

    @PreDestroy
    void detach() {
        if (getContext() instanceof LoggerContext context)
            context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).detachAppender(this);
        stop();
    }

    @Override
    protected void append(ILoggingEvent event) {
        if (!event.getLevel().isGreaterOrEqual(Level.WARN)) return;
        IThrowableProxy thrown = event.getThrowableProxy();
        String error = thrown == null ? null : thrown.getClassName() + ": " + thrown.getMessage();
        String logger = event.getLoggerName();
        var entry = new Entry(Instant.ofEpochMilli(event.getTimeStamp()), event.getLevel().toString(),
                logger.substring(logger.lastIndexOf('.') + 1), event.getFormattedMessage(), error);
        synchronized (entries) {
            if (event.getLevel() == Level.ERROR) errors++;
            else warnings++;
            entries.addFirst(entry);
            while (entries.size() > KEEP) entries.removeLast();
        }
    }

    public List<Entry> recent() {
        synchronized (entries) {
            return new ArrayList<>(entries);
        }
    }

    /** 서버를 켠 뒤 경고·오류 수. */
    public long[] counts() {
        synchronized (entries) {
            return new long[]{warnings, errors};
        }
    }
}
