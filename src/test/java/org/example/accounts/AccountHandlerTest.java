package org.example.accounts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests the HTTP layer. The {@link HttpExchange} is a Mockito mock: the test feeds it the
 * request and captures the response the handler sends back.
 */
@ExtendWith(MockitoExtension.class)
class AccountHandlerTest {

    private static final Instant CREATED = Instant.parse("2026-12-14T10:00:00Z");

    private final ObjectMapper mapper = App.createMapper();

    @Mock private HttpExchange exchange;
    @Mock private AccountRepository repo;

    private AccountHandler handler;
    private ByteArrayOutputStream responseBody;
    private Headers responseHeaders;

    @BeforeEach
    void setUp() {
        handler = new AccountHandler(repo, mapper);
        responseBody = new ByteArrayOutputStream();
        responseHeaders = new Headers();
    }

    // ---- helpers -------------------------------------------------------------------------

    /** Makes the mocked exchange look like an incoming request. */
    private void request(String method, String path, String body) {
        when(exchange.getRequestMethod()).thenReturn(method);
        when(exchange.getRequestURI()).thenReturn(URI.create(path));
        if (body != null) {
            when(exchange.getRequestBody())
                    .thenReturn(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
        }
    }

    /** Stubs the parts of the exchange the handler writes the response to. */
    private void captureResponse() {
        when(exchange.getResponseHeaders()).thenReturn(responseHeaders);
        when(exchange.getResponseBody()).thenReturn(responseBody);
    }

    /** Checks the status and length the handler sent, and returns the JSON body. */
    private JsonNode sent(int expectedStatus) throws Exception {
        ArgumentCaptor<Long> length = ArgumentCaptor.forClass(Long.class);
        verify(exchange).sendResponseHeaders(eq(expectedStatus), length.capture());
        assertEquals(responseBody.size(), length.getValue(), "Content-Length must match body");
        assertEquals("application/json; charset=utf-8", responseHeaders.getFirst("Content-Type"));
        verify(exchange).close();
        return mapper.readTree(responseBody.toByteArray());
    }

    private static Account account(long id, String owner, String balance) {
        return new Account(id, owner, new BigDecimal(balance), CREATED);
    }

    // ---- CREATE --------------------------------------------------------------------------

    @Nested
    class Create {

        @Test
        void createsAccountAndReturns201() throws Exception {
            request("POST", "/api/accounts", "{\"owner\":\"Alice\"}");
            captureResponse();
            when(repo.create(any())).thenReturn(account(1, "Alice", "0"));

            handler.handle(exchange);

            JsonNode json = sent(201);
            assertEquals(1, json.get("id").asLong());
            assertEquals("Alice", json.get("owner").asText());
            assertEquals(0, json.get("balance").decimalValue().signum());
            assertEquals("2026-12-14T10:00:00Z", json.get("createdAt").asText());

            ArgumentCaptor<Account> saved = ArgumentCaptor.forClass(Account.class);
            verify(repo).create(saved.capture());
            assertEquals("Alice", saved.getValue().owner());
        }

        @Test
        void missingOwnerReturns400() throws Exception {
            request("POST", "/api/accounts", "{}");
            captureResponse();

            handler.handle(exchange);

            assertEquals("'owner' is required", sent(400).get("error").asText());
            verify(repo, never()).create(any());
        }

        @Test
        void blankOwnerReturns400() throws Exception {
            request("POST", "/api/accounts", "{\"owner\":\"   \"}");
            captureResponse();

            handler.handle(exchange);

            sent(400);
            verify(repo, never()).create(any());
        }

        @Test
        void invalidJsonReturns400() throws Exception {
            request("POST", "/api/accounts", "{not json");
            captureResponse();

            handler.handle(exchange);

            assertEquals(400, sent(400).get("status").asInt());
            verify(repo, never()).create(any());
        }
    }

    // ---- LIST ----------------------------------------------------------------------------

    @Nested
    class ListAccounts {

        @Test
        void returnsAllAccounts() throws Exception {
            request("GET", "/api/accounts", null);
            captureResponse();
            when(repo.findAll()).thenReturn(List.of(account(1, "Alice", "100"), account(2, "Bob", "5.25")));

            handler.handle(exchange);

            JsonNode json = sent(200);
            assertEquals(2, json.size());
            assertEquals("Alice", json.get(0).get("owner").asText());
            assertEquals(new BigDecimal("5.25"), json.get(1).get("balance").decimalValue());
        }

        @Test
        void returnsEmptyArrayWhenNoAccounts() throws Exception {
            request("GET", "/api/accounts", null);
            captureResponse();
            when(repo.findAll()).thenReturn(List.of());

            handler.handle(exchange);

            JsonNode json = sent(200);
            assertEquals(true, json.isArray());
            assertEquals(0, json.size());
        }
    }

    // ---- TRANSFER ------------------------------------------------------------------------

    @Nested
    class Transfer {

        private static final String PATH = "/api/accounts/transfer";

        @Test
        void transfersAndReturnsBothAccounts() throws Exception {
            request("POST", PATH, "{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":25.50}");
            captureResponse();
            when(repo.transfer(1L, 2L, new BigDecimal("25.5")))
                    .thenReturn(List.of(account(1, "Alice", "74.5"), account(2, "Bob", "25.5")));

            handler.handle(exchange);

            JsonNode json = sent(200);
            assertEquals(new BigDecimal("74.5"), json.get(0).get("balance").decimalValue());
            assertEquals(new BigDecimal("25.5"), json.get(1).get("balance").decimalValue());
            verify(repo).transfer(1L, 2L, new BigDecimal("25.5"));
        }

        @Test
        void insufficientFundsReturns409() throws Exception {
            request("POST", PATH, "{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":1000}");
            captureResponse();
            when(repo.transfer(anyLong(), anyLong(), any()))
                    .thenThrow(new TransferException(409, "Insufficient funds in account 1"));

            handler.handle(exchange);

            assertEquals("Insufficient funds in account 1", sent(409).get("error").asText());
        }

        @Test
        void unknownAccountReturns404() throws Exception {
            request("POST", PATH, "{\"fromAccountId\":1,\"toAccountId\":9,\"amount\":1}");
            captureResponse();
            when(repo.transfer(anyLong(), anyLong(), any()))
                    .thenThrow(new TransferException(404, "Account 9 not found"));

            handler.handle(exchange);

            assertEquals("Account 9 not found", sent(404).get("error").asText());
        }

        @Test
        void missingFieldReturns400() throws Exception {
            request("POST", PATH, "{\"fromAccountId\":1,\"amount\":5}");
            captureResponse();

            handler.handle(exchange);

            sent(400);
            verify(repo, never()).transfer(anyLong(), anyLong(), any());
        }

        @Test
        void sameAccountReturns400() throws Exception {
            request("POST", PATH, "{\"fromAccountId\":1,\"toAccountId\":1,\"amount\":5}");
            captureResponse();

            handler.handle(exchange);

            assertEquals("Cannot transfer to the same account", sent(400).get("error").asText());
            verify(repo, never()).transfer(anyLong(), anyLong(), any());
        }

        @Test
        void nonPositiveAmountReturns400() throws Exception {
            request("POST", PATH, "{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":0}");
            captureResponse();

            handler.handle(exchange);

            assertEquals("'amount' must be greater than 0", sent(400).get("error").asText());
            verify(repo, never()).transfer(anyLong(), anyLong(), any());
        }

        @Test
        void getIsNotAllowed() throws Exception {
            request("GET", PATH, null);
            captureResponse();

            handler.handle(exchange);

            sent(405);
        }
    }
}
