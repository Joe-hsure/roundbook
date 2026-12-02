package lab.roundbook.desk;

import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class Lookups {
    record Draft(String instruction) {}
    record Card(UUID id, String instruction) {}
    record Result(UUID id, String instruction, String source) {}

    private static final Logger log = LoggerFactory.getLogger(Lookups.class);
    private final RestClient cards;
    private final StringRedisTemplate cache;

    Lookups(RestClient.Builder builder, @Value("${card.base-url}") String baseUrl,
            @Value("${CARD_SERVICE_PASSWORD}") String servicePassword, StringRedisTemplate cache) {
        var http = new SimpleClientHttpRequestFactory();
        http.setConnectTimeout(Duration.ofSeconds(2));
        http.setReadTimeout(Duration.ofSeconds(4));
        this.cards = builder.baseUrl(baseUrl).requestFactory(http)
                .defaultHeaders(headers -> headers.setBasicAuth("desk", servicePassword, java.nio.charset.StandardCharsets.UTF_8))
                .build();
        this.cache = cache;
    }

    @PostMapping("/cards")
    @ResponseStatus(HttpStatus.CREATED)
    Card create(@RequestBody Draft draft) {
        try {
            return cards.post().uri("/cards").body(draft).retrieve().body(Card.class);
        } catch (HttpClientErrorException.BadRequest ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid instruction");
        } catch (RestClientException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "card-service unavailable", ex);
        }
    }

    @GetMapping("/lookup/{id}")
    Result lookup(@PathVariable UUID id) {
        String key = "card:" + id;
        boolean cacheAvailable = true;
        try {
            String hit = cache.opsForValue().get(key);
            if (hit != null) {
                return new Result(id, hit, "redis");
            }
        } catch (DataAccessException ex) {
            cacheAvailable = false;
            log.debug("Cache read unavailable", ex);
        }

        Card card;
        try {
            card = cards.get().uri("/cards/{id}", id).retrieve().body(Card.class);
        } catch (HttpClientErrorException.NotFound ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        } catch (RestClientException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "card-service unavailable", ex);
        }
        if (card == null || !id.equals(card.id()) || card.instruction() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "invalid card response");
        }
        if (cacheAvailable) {
            try {
                cache.opsForValue().set(key, card.instruction(), Duration.ofMinutes(5));
            } catch (DataAccessException ex) {
                log.debug("Cache write unavailable", ex);
            }
        }
        return new Result(id, card.instruction(), "card-service");
    }
}
