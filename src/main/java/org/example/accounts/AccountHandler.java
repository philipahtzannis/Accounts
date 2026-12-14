package org.example.accounts;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

/**
 * Routes:
 *   GET    /api/accounts        list all
 *   GET    /api/accounts/{id}   get one
 *   POST   /api/accounts        create   body: {"owner": "...", "balance": 100.00}
 *   PUT    /api/accounts/{id}   update   body: {"owner": "...", "balance": 100.00}
 *   DELETE /api/accounts/{id}   delete
 *   POST   /api/accounts/transfer  body: {"fromAccountId": 1, "toAccountId": 2, "amount": 25.50}
 */
public class AccountHandler implements HttpHandler {

    private static final String BASE = "/api/accounts";

    private final AccountRepository repo;
    private final ObjectMapper mapper;

    public AccountHandler(AccountRepository repo, ObjectMapper mapper) {
        this.repo = repo;
        this.mapper = mapper;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String path = ex.getRequestURI().getPath().replaceAll("/+$", "");
            String method = ex.getRequestMethod();

            if (path.equals(BASE)) {
                switch (method) {
                    case "GET" -> send(ex, 200, repo.findAll());
                    case "POST" -> {
                        Account input = readValid(ex);
                        if (input != null) send(ex, 201, repo.create(input));
                    }
                    default -> error(ex, 405, "Method not allowed");
                }
                return;
            }

            if (path.equals(BASE + "/transfer")) {
                if (method.equals("POST")) transfer(ex);
                else error(ex, 405, "Method not allowed");
                return;
            }

            Long id = parseId(path);
            if (id == null) {
                error(ex, 404, "Not found");
                return;
            }
            switch (method) {
                case "GET" -> sendOr404(ex, id, repo.findById(id));
                case "PUT" -> {
                    Account input = readValid(ex);
                    if (input != null) sendOr404(ex, id, repo.update(id, input));
                }
                case "DELETE" -> {
                    if (repo.delete(id)) ex.sendResponseHeaders(204, -1);
                    else error(ex, 404, "Account " + id + " not found");
                }
                default -> error(ex, 405, "Method not allowed");
            }
        } catch (Exception e) {
            e.printStackTrace();
            try { error(ex, 500, "Internal server error"); } catch (IOException ignored) { }
        }
    }

    private void transfer(HttpExchange ex) throws IOException {
        TransferRequest req = readBody(ex, TransferRequest.class);
        if (req == null) return;
        if (req.fromAccountId() == null || req.toAccountId() == null || req.amount() == null) {
            error(ex, 400, "'fromAccountId', 'toAccountId' and 'amount' are required");
            return;
        }
        if (req.fromAccountId().equals(req.toAccountId())) {
            error(ex, 400, "Cannot transfer to the same account");
            return;
        }
        if (req.amount().isNaN() || req.amount().isInfinite() || req.amount() <= 0) {
            error(ex, 400, "'amount' must be greater than 0");
            return;
        }
        try {
            // BigDecimal.valueOf keeps the decimal as written (25.5, not 25.4999...)
            send(ex, 200, repo.transfer(req.fromAccountId(), req.toAccountId(),
                    BigDecimal.valueOf(req.amount())));
        } catch (TransferException e) {
            error(ex, e.status(), e.getMessage());
        }
    }

    /** Parses the request body as JSON; sends a 400 and returns null if it isn't valid. */
    private <T> T readBody(HttpExchange ex, Class<T> type) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            T value = mapper.readValue(in, type);
            if (value == null) error(ex, 400, "Request body is required");
            return value;
        } catch (JsonProcessingException e) {
            error(ex, 400, "Invalid JSON: " + e.getOriginalMessage());
            return null;
        }
    }

    /** Reads and validates an account body; sends a 400 and returns null if invalid. */
    private Account readValid(HttpExchange ex) throws IOException {
        Account input = readBody(ex, Account.class);
        if (input == null) return null;
        if (input.owner() == null || input.owner().isBlank()) {
            error(ex, 400, "'owner' is required");
            return null;
        }
        return input;
    }

    private static Long parseId(String path) {
        if (!path.startsWith(BASE + "/")) return null;
        try {
            return Long.parseLong(path.substring(BASE.length() + 1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void sendOr404(HttpExchange ex, long id, Optional<Account> account) throws IOException {
        if (account.isPresent()) send(ex, 200, account.get());
        else error(ex, 404, "Account " + id + " not found");
    }

    private void send(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = mapper.writeValueAsBytes(body);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private void error(HttpExchange ex, int status, String message) throws IOException {
        send(ex, status, Map.of("status", status, "error", message));
    }
}
