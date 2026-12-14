package org.example.accounts;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Routes:
 *   GET    /api/accounts/list        list all
 *   POST   /api/accounts/create      create   body: {"owner": "...", "balance": 100.00}
 *   POST   /api/accounts/transfer    transfer body: {"fromAccountId": 1, "toAccountId": 2, "amount": 25.50}
 *   GET    /api/accounts/{id}        get one
 *   PUT    /api/accounts/{id}        update   body: {"owner": "...", "balance": 100.00}
 *   DELETE /api/accounts/{id}        delete
 *
 * CREATE, LIST and TRANSFER calls are written to the {@link CallLog}, whatever their result.
 */
public class AccountHandler implements HttpHandler {

    private static final String BASE = "/api/accounts";

    private final AccountRepository repo;
    private final TransferService transfers;
    private final CallLog callLog;
    private final ObjectMapper mapper;
    private final ObjectWriter compact;

    public AccountHandler(AccountRepository repo, TransferService transfers, CallLog callLog, ObjectMapper mapper) {
        this.repo = repo;
        this.transfers = transfers;
        this.callLog = callLog;
        this.mapper = mapper;
        this.compact = mapper.writer().without(SerializationFeature.INDENT_OUTPUT);
    }

    /** A response: HTTP status and the object to send as JSON. */
    private record Reply(int status, Object body) {
    }

    /** Error response body; a record keeps the JSON fields in this order. */
    record ErrorBody(int status, String error) {
    }

    /** A call to run and log. */
    private interface Call {
        Reply run() throws Exception;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String path = ex.getRequestURI().getPath().replaceAll("/+$", "");
            String method = ex.getRequestMethod();

            if (path.equals(BASE + "/create")) {
                if (method.equals("POST")) {
                    String body = readBody(ex);
                    logged(ex, "CREATE", body, () -> create(body));
                } else {
                    send(ex, error(405, "Method not allowed"));
                }
                return;
            }
            if (path.equals(BASE + "/list")) {
                if (method.equals("GET")) logged(ex, "LIST", null, () -> new Reply(200, repo.findAll()));
                else send(ex, error(405, "Method not allowed"));
                return;
            }
            if (path.equals(BASE + "/transfer")) {
                if (method.equals("POST")) {
                    String body = readBody(ex);
                    logged(ex, "TRANSFER", body, () -> transfer(body));
                } else {
                    send(ex, error(405, "Method not allowed"));
                }
                return;
            }

            Long id = parseId(path);
            if (id == null) {
                send(ex, error(404, "Not found"));
                return;
            }
            switch (method) {
                case "GET" -> send(ex, orNotFound(id, repo.findById(id)));
                case "PUT" -> {
                    Object parsed = parseAccount(readBody(ex));
                    send(ex, parsed instanceof Reply r ? r : orNotFound(id, repo.update(id, (Account) parsed)));
                }
                case "DELETE" -> {
                    if (repo.delete(id)) ex.sendResponseHeaders(204, -1);
                    else send(ex, error(404, "Account " + id + " not found"));
                }
                default -> send(ex, error(405, "Method not allowed"));
            }
        } catch (Exception e) {
            e.printStackTrace();
            try { send(ex, error(500, "Internal server error")); } catch (IOException ignored) { }
        }
    }

    /** Runs a call, logs it with its input and result, and sends the result. */
    private void logged(HttpExchange ex, String name, String input, Call call) throws IOException {
        Reply reply;
        String logResult;
        try {
            reply = call.run();
            logResult = compact.writeValueAsString(reply.body());
        } catch (Exception e) {
            e.printStackTrace();
            reply = error(500, "Internal server error");
            logResult = "Internal server error: " + e;
        }
        callLog.log(name, input == null ? null : asCompactJson(input), reply.status(), logResult);
        send(ex, reply);
    }

    private Reply create(String body) {
        Object parsed = parseAccount(body);
        return parsed instanceof Reply r ? r : new Reply(201, repo.create((Account) parsed));
    }

    /** Every transfer is also stored in the database by {@link TransferService}, even unreadable ones. */
    private Reply transfer(String body) {
        TransferRequest req;
        try {
            req = mapper.readValue(body, TransferRequest.class);
        } catch (JsonProcessingException e) {
            String message = "Invalid JSON: " + e.getOriginalMessage();
            transfers.recordUnreadableRequest(message);
            return error(400, message);
        }
        try {
            return new Reply(200, transfers.transfer(req));
        } catch (TransferException e) {
            return error(e.status(), e.getMessage());
        }
    }

    /** Parses and validates an account body: returns the {@link Account}, or a 400 {@link Reply}. */
    private Object parseAccount(String body) {
        Account input;
        try {
            input = mapper.readValue(body, Account.class);
        } catch (JsonProcessingException e) {
            return error(400, "Invalid JSON: " + e.getOriginalMessage());
        }
        if (input == null) return error(400, "Request body is required");
        if (input.owner() == null || input.owner().isBlank()) return error(400, "'owner' is required");
        BigDecimal balance = input.balance();
        if (balance != null) {
            if (balance.signum() < 0) return error(400, "'balance' cannot be negative");
            if (balance.stripTrailingZeros().scale() > 2) return error(400, "'balance' can have at most 2 decimals");
        }
        return input;
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** The request body as compact JSON for the log; as sent, if it isn't valid JSON. */
    private String asCompactJson(String body) {
        if (body.isBlank()) return body;
        try {
            return compact.writeValueAsString(mapper.readTree(body));
        } catch (JsonProcessingException e) {
            return body;
        }
    }

    private static Long parseId(String path) {
        if (!path.startsWith(BASE + "/")) return null;
        try {
            return Long.parseLong(path.substring(BASE.length() + 1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Reply orNotFound(long id, Optional<Account> account) {
        return account.<Reply>map(a -> new Reply(200, a)).orElseGet(() -> error(404, "Account " + id + " not found"));
    }

    private static Reply error(int status, String message) {
        return new Reply(status, new ErrorBody(status, message));
    }

    private void send(HttpExchange ex, Reply reply) throws IOException {
        byte[] bytes = mapper.writeValueAsBytes(reply.body());
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(reply.status(), bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
