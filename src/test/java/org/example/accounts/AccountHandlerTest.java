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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Tests the HTTP layer. The {@link HttpExchange} is a Mockito mock: the test feeds it the
 * request and captures the response the handler sends back. The {@link CallLog} is mocked
 * too, so the tests can check what each call writes to the log file.
 */
@ExtendWith(MockitoExtension.class)
class AccountHandlerTest {

    private static final Instant CREATED = Instant.parse("2026-12-14T10:00:00Z");

    private final ObjectMapper mapper = App.createMapper();

    @Mock private HttpExchange exchange;
    @Mock private AccountRepository repo;
    @Mock private TransferService transfers;
    @Mock private CallLog callLog;

    private AccountHandler handler;
    private ByteArrayOutputStream responseBody;
    private Headers responseHeaders;

    @BeforeEach
    void setUp() {
        handler = new AccountHandler(repo, transfers, callLog, mapper);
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

    /** Checks the call was written to the call log once, and returns the logged result. */
    private String logged(String call, String input, int status) {
        ArgumentCaptor<String> result = ArgumentCaptor.forClass(String.class);
        verify(callLog).log(eq(call), eq(input), eq(status), result.capture());
        return result.getValue();
    }

    private static Account account(long id, String owner, String balance) {
        return new Account(id, owner, new BigDecimal(balance), CREATED);
    }

    // ---- CREATE --------------------------------------------------------------------------

    @Nested
    class Create {

        @Test
        void createsAccountAndReturns201() throws Exception {
            request("POST", "/api/accounts/create", "{\"owner\":\"Alice\"}");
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

            String result = logged("CREATE", "{\"owner\":\"Alice\"}", 201);
            assertEquals(mapper.readTree(responseBody.toByteArray()), mapper.readTree(result),
                    "the log holds the response that was sent");
        }

        @Test
        void missingOwnerReturns400() throws Exception {
            request("POST", "/api/accounts/create", "{}");
            captureResponse();

            handler.handle(exchange);

            assertEquals("'owner' is required", sent(400).get("error").asText());
            verify(repo, never()).create(any());
        }

        @Test
        void blankOwnerReturns400() throws Exception {
            request("POST", "/api/accounts/create", "{\"owner\":\"   \"}");
            captureResponse();

            handler.handle(exchange);

            sent(400);
            verify(repo, never()).create(any());
        }

        @Test
        void invalidJsonReturns400() throws Exception {
            request("POST", "/api/accounts/create", "{not json");
            captureResponse();

            handler.handle(exchange);

            assertEquals(400, sent(400).get("status").asInt());
            verify(repo, never()).create(any());
            assertTrue(logged("CREATE", "{not json", 400).contains("Invalid JSON"),
                    "unreadable input is logged as it was sent");
        }

        @Test
        void validationErrorIsLogged() throws Exception {
            request("POST", "/api/accounts/create", "{\"owner\":\"Alice\",\"balance\":-1}");
            captureResponse();

            handler.handle(exchange);

            sent(400);
            assertEquals("{\"status\":400,\"error\":\"'balance' cannot be negative\"}",
                    logged("CREATE", "{\"owner\":\"Alice\",\"balance\":-1}", 400));
        }

        @Test
        void databaseErrorReturns500AndIsLogged() throws Exception {
            request("POST", "/api/accounts/create", "{\"owner\":\"Alice\"}");
            captureResponse();
            when(repo.create(any())).thenThrow(new DatabaseException("Could not create account", null));

            handler.handle(exchange);

            assertEquals("Internal server error", sent(500).get("error").asText());
            assertTrue(logged("CREATE", "{\"owner\":\"Alice\"}", 500).contains("Could not create account"));
        }

        @Test
        void getIsNotAllowedAndNotLogged() throws Exception {
            request("GET", "/api/accounts/create", null);
            captureResponse();

            handler.handle(exchange);

            sent(405);
            verifyNoInteractions(callLog);
        }

        @Test
        void negativeBalanceReturns400() throws Exception {
            request("POST", "/api/accounts/create", "{\"owner\":\"Alice\",\"balance\":-1}");
            captureResponse();

            handler.handle(exchange);

            assertEquals("'balance' cannot be negative", sent(400).get("error").asText());
            verify(repo, never()).create(any());
        }

        @Test
        void balanceWithMoreThanTwoDecimalsReturns400() throws Exception {
            request("POST", "/api/accounts/create", "{\"owner\":\"Alice\",\"balance\":1.005}");
            captureResponse();

            handler.handle(exchange);

            assertEquals("'balance' can have at most 2 decimals", sent(400).get("error").asText());
            verify(repo, never()).create(any());
        }
    }

    // ---- LIST ----------------------------------------------------------------------------

    @Nested
    class ListAccounts {

        @Test
        void returnsAllAccounts() throws Exception {
            request("GET", "/api/accounts/list", null);
            captureResponse();
            when(repo.findAll()).thenReturn(List.of(account(1, "Alice", "100"), account(2, "Bob", "5.25")));

            handler.handle(exchange);

            JsonNode json = sent(200);
            assertEquals(2, json.size());
            assertEquals("Alice", json.get(0).get("owner").asText());
            assertEquals(new BigDecimal("5.25"), json.get(1).get("balance").decimalValue());

            String result = logged("LIST", null, 200);
            assertEquals(json, mapper.readTree(result), "the log holds the list that was sent");
        }

        @Test
        void databaseErrorReturns500AndIsLogged() throws Exception {
            request("GET", "/api/accounts/list", null);
            captureResponse();
            when(repo.findAll()).thenThrow(new DatabaseException("Could not list accounts", null));

            handler.handle(exchange);

            sent(500);
            assertTrue(logged("LIST", null, 500).contains("Could not list accounts"));
        }

        @Test
        void returnsEmptyArrayWhenNoAccounts() throws Exception {
            request("GET", "/api/accounts/list", null);
            captureResponse();
            when(repo.findAll()).thenReturn(List.of());

            handler.handle(exchange);

            JsonNode json = sent(200);
            assertEquals(true, json.isArray());
            assertEquals(0, json.size());
        }
    }

    // ---- TRANSFER ------------------------------------------------------------------------

    /** The transfer logic and its logging are mocked here; see TransferServiceTest for those. */
    @Nested
    class Transfer {

        private static final String PATH = "/api/accounts/transfer";

        @Test
        void passesRequestToServiceAndReturnsBothAccounts() throws Exception {
            request("POST", PATH, "{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":25.50}");
            captureResponse();
            when(transfers.transfer(new TransferRequest(1L, 2L, 25.5)))
                    .thenReturn(List.of(account(1, "Alice", "74.5"), account(2, "Bob", "25.5")));

            handler.handle(exchange);

            JsonNode json = sent(200);
            assertEquals(new BigDecimal("74.5"), json.get(0).get("balance").decimalValue());
            assertEquals(new BigDecimal("25.5"), json.get(1).get("balance").decimalValue());
            verify(transfers).transfer(new TransferRequest(1L, 2L, 25.5));

            String result = logged("TRANSFER", "{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":25.5}", 200);
            assertEquals(json, mapper.readTree(result), "the log holds both updated accounts");
        }

        @Test
        void insufficientFundsReturns409() throws Exception {
            request("POST", PATH, "{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":1000}");
            captureResponse();
            when(transfers.transfer(any())).thenThrow(new TransferException(409, "Insufficient funds in account 1"));

            handler.handle(exchange);

            assertEquals("Insufficient funds in account 1", sent(409).get("error").asText());
            assertEquals("{\"status\":409,\"error\":\"Insufficient funds in account 1\"}",
                    logged("TRANSFER", "{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":1000}", 409));
        }

        @Test
        void unknownAccountReturns404() throws Exception {
            request("POST", PATH, "{\"fromAccountId\":1,\"toAccountId\":9,\"amount\":1}");
            captureResponse();
            when(transfers.transfer(any())).thenThrow(new TransferException(404, "Account 9 not found"));

            handler.handle(exchange);

            assertEquals("Account 9 not found", sent(404).get("error").asText());
            logged("TRANSFER", "{\"fromAccountId\":1,\"toAccountId\":9,\"amount\":1}", 404);
        }

        @Test
        void validationErrorFromServiceReturns400() throws Exception {
            request("POST", PATH, "{\"fromAccountId\":1,\"amount\":5}");
            captureResponse();
            when(transfers.transfer(new TransferRequest(1L, null, 5.0)))
                    .thenThrow(new TransferException(400, "'fromAccountId', 'toAccountId' and 'amount' are required"));

            handler.handle(exchange);

            assertEquals(400, sent(400).get("status").asInt());
            logged("TRANSFER", "{\"fromAccountId\":1,\"amount\":5}", 400);
        }

        @Test
        void invalidJsonIsLoggedAndReturns400() throws Exception {
            request("POST", PATH, "{nope");
            captureResponse();

            handler.handle(exchange);

            String error = sent(400).get("error").asText();
            verify(transfers).recordUnreadableRequest(error);
            verify(transfers, never()).transfer(any());
            assertTrue(logged("TRANSFER", "{nope", 400).contains(error));
        }

        @Test
        void emptyBodyIsLoggedAndReturns400() throws Exception {
            request("POST", PATH, "");
            captureResponse();

            handler.handle(exchange);

            sent(400);
            verify(transfers).recordUnreadableRequest(anyString());
            logged("TRANSFER", "", 400);
        }

        @Test
        void unexpectedErrorReturns500() throws Exception {
            request("POST", PATH, "{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":1}");
            captureResponse();
            when(transfers.transfer(any())).thenThrow(new DatabaseException("Transfer failed", null));

            handler.handle(exchange);

            assertEquals("Internal server error", sent(500).get("error").asText());
            assertTrue(logged("TRANSFER", "{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":1}", 500)
                    .contains("Transfer failed"));
        }

        @Test
        void getIsNotAllowedAndNotLogged() throws Exception {
            request("GET", PATH, null);
            captureResponse();

            handler.handle(exchange);

            sent(405);
            verifyNoInteractions(transfers);
            verifyNoInteractions(callLog);
        }
    }
}
