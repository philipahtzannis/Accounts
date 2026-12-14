package org.example.accounts;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.OutputStream;
import java.time.Clock;
import java.time.Instant;

/**
 * GET /api/healthcheck: answers {"status": "UP", "timestamp": "..."} with the server's
 * current time, to show the server is running.
 */
public class HealthHandler implements HttpHandler {

    public static final String PATH = "/api/healthcheck";

    /** The response body. */
    record Health(String status, Instant timestamp) {
    }

    private final ObjectMapper mapper;
    private final Clock clock;

    public HealthHandler(ObjectMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath().replaceAll("/+$", "");
            if (!path.equals(PATH)) {
                send(ex, 404, new AccountHandler.ErrorBody(404, "Not found"));
            } else if (!method.equals("GET")) {
                send(ex, 405, new AccountHandler.ErrorBody(405, "Method not allowed"));
            } else {
                send(ex, 200, new Health("UP", clock.instant()));
            }
        }
    }

    private void send(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = mapper.writeValueAsBytes(body);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
