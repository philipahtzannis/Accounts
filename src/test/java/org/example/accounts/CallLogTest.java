package org.example.accounts;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Tests the real call log, writing to a temporary file. */
class CallLogTest {

    /** timestamp LEVEL [class] CALL input=... result=STATUS body */
    private static final Pattern LINE = Pattern.compile(
            "(\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}(?:Z|[+-]\\d{2}:\\d{2})) (INFO|WARNING) +\\[([\\w.$]+)] (\\w+) input=(.*) result=(\\d{3}) (.*)");

    @TempDir Path dir;

    private List<String> lines(Path file) throws Exception {
        return Files.readAllLines(file, StandardCharsets.UTF_8);
    }

    private Matcher parse(String line) {
        Matcher m = LINE.matcher(line);
        assertTrue(m.matches(), "unexpected line format: " + line);
        return m;
    }

    @Test
    void writesTimestampCallerClassInputAndResult() throws Exception {
        Path file = dir.resolve("calls.log");
        OffsetDateTime before = OffsetDateTime.now().truncatedTo(ChronoUnit.MILLIS);

        try (CallLog log = new CallLog(file)) {
            log.log("TRANSFER", "{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":25.5}", 200, "[{\"id\":1}]");
        }

        List<String> lines = lines(file);
        assertEquals(1, lines.size());
        Matcher m = parse(lines.get(0));
        OffsetDateTime time = OffsetDateTime.parse(m.group(1));
        assertTrue(!time.isBefore(before) && !time.isAfter(OffsetDateTime.now()), "timestamp is now: " + time);
        assertEquals("INFO", m.group(2));
        assertEquals(CallLogTest.class.getName(), m.group(3), "class that called log()");
        assertEquals("TRANSFER", m.group(4));
        assertEquals("{\"fromAccountId\":1,\"toAccountId\":2,\"amount\":25.5}", m.group(5));
        assertEquals("200", m.group(6));
        assertEquals("[{\"id\":1}]", m.group(7));
    }

    @Test
    void failuresAreWarningsAndMissingInputIsShown() throws Exception {
        Path file = dir.resolve("calls.log");

        try (CallLog log = new CallLog(file)) {
            log.log("LIST", null, 500, "Internal server error: boom");
        }

        Matcher m = parse(lines(file).get(0));
        assertEquals("WARNING", m.group(2));
        assertEquals("(none)", m.group(5));
        assertEquals("500", m.group(6));
    }

    @Test
    void eachCallStaysOnOneLine() throws Exception {
        Path file = dir.resolve("calls.log");

        try (CallLog log = new CallLog(file)) {
            log.log("CREATE", "{\n  \"owner\": \"Alice\"\r\n}", 201, "{}");
        }

        List<String> lines = lines(file);
        assertEquals(1, lines.size());
        assertEquals("{\\n  \"owner\": \"Alice\"\\r\\n}", parse(lines.get(0)).group(5));
    }

    @Test
    void appendsAcrossRestartsAndCreatesFolders() throws Exception {
        Path file = dir.resolve("nested/logs/calls.log");

        try (CallLog log = new CallLog(file)) {
            log.log("CREATE", "{}", 201, "{}");
        }
        try (CallLog log = new CallLog(file)) {
            log.log("LIST", null, 200, "[]");
        }

        List<String> lines = lines(file);
        assertEquals(2, lines.size());
        assertEquals("CREATE", parse(lines.get(0)).group(4));
        assertEquals("LIST", parse(lines.get(1)).group(4));
    }

    @Test
    void handlerCallsAreLoggedWithHandlerClass() throws Exception {
        Path file = dir.resolve("calls.log");
        HttpExchange exchange = mock(HttpExchange.class);
        when(exchange.getRequestMethod()).thenReturn("GET");
        when(exchange.getRequestURI()).thenReturn(URI.create("/api/accounts/list"));
        when(exchange.getResponseHeaders()).thenReturn(new Headers());
        when(exchange.getResponseBody()).thenReturn(new ByteArrayOutputStream());

        Database db = TestDatabase.create();
        try (CallLog log = new CallLog(file)) {
            new AccountHandler(new AccountRepository(db), null, log, App.createMapper()).handle(exchange);
        } finally {
            TestDatabase.destroy(db);
        }

        Matcher m = parse(lines(file).get(0));
        assertEquals(AccountHandler.class.getName(), m.group(3), "the handler is the calling class");
        assertEquals("LIST", m.group(4));
        assertEquals("(none)", m.group(5));
        assertEquals("[]", m.group(7));
    }
}
