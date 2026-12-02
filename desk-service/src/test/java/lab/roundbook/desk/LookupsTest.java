package lab.roundbook.desk;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LookupsTest {
    final UUID id = UUID.randomUUID();
    final String key = "card:" + id;
    final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    final ValueOperations<String, String> values = mock(ValueOperations.class);
    HttpServer upstream;
    Lookups desk;

    @BeforeEach void start() throws Exception {
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.start();
        when(redis.opsForValue()).thenReturn(values);
        desk = new Lookups(RestClient.builder(), "http://127.0.0.1:" + upstream.getAddress().getPort(), "test-only", redis);
    }

    @AfterEach void stop() {
        upstream.stop(0);
    }

    void respond(int status) {
        upstream.createContext("/cards/" + id, exchange -> {
            byte[] data = ("{\"id\":\"" + id + "\",\"instruction\":\"Check disk\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, data.length);
            try (var output = exchange.getResponseBody()) {
                output.write(data);
            }
        });
    }

    @Test void missFetchesCardAndSetsTtl() {
        respond(200);
        assertEquals("card-service", desk.lookup(id).source());
        verify(values).set(key, "Check disk", Duration.ofMinutes(5));
    }

    @Test void hitWorksWithoutUpstreamRoute() {
        when(values.get(key)).thenReturn("Check disk");
        assertEquals(new Lookups.Result(id, "Check disk", "redis"), desk.lookup(id));
    }

    @Test void redisOutageFallsBackToCard() {
        respond(200);
        when(values.get(key)).thenThrow(new RedisConnectionFailureException("offline"));
        assertEquals("card-service", desk.lookup(id).source());
    }

    @Test void missingCardIsNotCached() {
        respond(404);
        assertEquals(404, assertThrows(ResponseStatusException.class, () -> desk.lookup(id)).getStatusCode().value());
        verify(values, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test void upstreamFailureReturnsUnavailable() {
        respond(500);
        assertEquals(503, assertThrows(ResponseStatusException.class, () -> desk.lookup(id)).getStatusCode().value());
    }
}
