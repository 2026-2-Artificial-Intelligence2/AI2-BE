package game.officestock.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;

/**
 * 시장 콘텐츠(종목·뉴스)를 서버 시작 때 읽는다.
 * 기본은 classpath:market/stocks.json, classpath:market/news.json이고,
 * 다른 파일로 실험할 때는 game.stock-catalog / game.news-catalog=file:경로 로 바꾼다.
 */
@Configuration
public class MarketContentConfig {
    private static final Logger log = LoggerFactory.getLogger(MarketContentConfig.class);

    @Bean
    public StockCatalog stockCatalog(ObjectMapper json,
            @Value("${game.stock-catalog}") Resource file) throws IOException {
        try (var in = file.getInputStream()) {
            return json.readValue(in, StockCatalog.class);
        }
    }

    @Bean
    public CommunityDeck communityDeck(ObjectMapper json,
            @Value("${game.community-deck}") Resource file) throws IOException {
        CommunityDeck deck;
        try (var in = file.getInputStream()) {
            deck = json.readValue(in, CommunityDeck.class);
        }
        log.info("토론방 글쓴이 {}명, 문구 {}줄", deck.authors().size(),
                deck.lines().values().stream().flatMap(m -> m.values().stream()).mapToInt(java.util.List::size).sum());
        return deck;
    }

    @Bean
    public TwistCatalog twistCatalog(ObjectMapper json, StockCatalog stocks,
            @Value("${game.twists}") Resource file) throws IOException {
        try (var in = file.getInputStream()) {
            var twists = json.readValue(in, TwistCatalog.class).checkAgainst(stocks);
            log.info("변화구: 테마 {}개, 후속 보도 문구 {}줄", twists.themes().size(),
                    twists.followUps().values().stream().mapToInt(java.util.List::size).sum());
            return twists;
        }
    }

    @Bean
    public NewsCatalog newsCatalog(ObjectMapper json, StockCatalog stocks,
            @Value("${game.news-catalog}") Resource file) throws IOException {
        NewsCatalog news;
        try (var in = file.getInputStream()) {
            news = json.readValue(in, NewsCatalog.class).checkAgainst(stocks);
        }
        log.info("뉴스 덱 {}장, 찌라시 문구 호재 {} · 악재 {}", news.news().size(),
                news.rumors().good().size(), news.rumors().bad().size());
        news.summary(stocks).forEach(line -> log.info("  {}", line));
        return news;
    }
}
