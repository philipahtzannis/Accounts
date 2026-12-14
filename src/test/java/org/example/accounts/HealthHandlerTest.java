package org.example.accounts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Tests GET /api/healthcheck with a mocked exchange and a fixed clock. */
@ExtendWith(MockitoExtension.class)
class HealthHandlerTest {

    private static final Instant NOW = Instant.parse("2026-12-14T13:05:42.123Z");

    private final ObjectMapper mapper = App.createMapper();

    @Mock private HttpExchange exchange;

    private HealthHandler handler;
    private ByteArrayOutputStream responseBody;
    private Headers responseHeaders;

    @BeforeEach
    void setUp() {
        handler = new HealthHandler(mapper, Clock.fixed(NOW, ZoneOffset.UTC));
        responseBody = new ByteArrayOutputStream();
        responseHeaders = new Headers();
        when(exchange.getResponseHeaders()).thenReturn(responseHeaders);
        when(exchange.getResponseBody()).thenReturn(responseBody);
    }

    private JsonNode call(String method, String path, int expectedStatus) throws Exception {
        when(exchange.getRequestMethod()).thenReturn(method);
        when(exchange.getRequestURI()).thenReturn(URI.create(path));

        handler.handle(exchange);

        ArgumentCaptor<Long> length = ArgumentCaptor.forClass(Long.class);
        verify(exchange).sendResponseHeaders(eq(expectedStatus), length.capture());
        assertEquals(responseBody.size(), length.getValue());
        assertEquals("application/json; charset=utf-8", responseHeaders.getFirst("Content-Type"));
        verify(exchange).close();
        return mapper.readTree(responseBody.toByteArray());
    }

    @Test
    void returnsStatusAndCurrentTimestamp() throws Exception {
        JsonNode json = call("GET", "/api/healthcheck", 200);

        assertEquals("UP", json.get("status").asText());
        assertEquals("2026-12-14T13:05:42.123Z", json.get("timestamp").asText());
        assertEquals(NOW, Instant.parse(json.get("timestamp").asText()));
    }

    @Test
    void trailingSlashIsAllowed() throws Exception {
        assertEquals("UP", call("GET", "/api/healthcheck/", 200).get("status").asText());
    }

    @Test
    void timestampFollowsTheClock() throws Exception {
        handler = new HealthHandler(mapper, Clock.offset(Clock.fixed(NOW, ZoneOffset.UTC), java.time.Duration.ofHours(1)));

        JsonNode json = call("GET", "/api/healthcheck", 200);

        assertEquals(NOW.plusSeconds(3600), Instant.parse(json.get("timestamp").asText()));
    }

    @Test
    void postIsNotAllowed() throws Exception {
        assertEquals("Method not allowed", call("POST", "/api/healthcheck", 405).get("error").asText());
    }

    @Test
    void otherPathsUnderItAreNotFound() throws Exception {
        assertEquals(404, call("GET", "/api/healthcheck/extra", 404).get("status").asInt());
    }
}
