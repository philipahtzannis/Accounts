package org.example.accounts;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.logging.FileHandler;
import java.util.logging.Formatter;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Writes one line per API call to a log file, for example:
 * <pre>
 * 2026-12-14T13:45:12.345+01:00 INFO    [org.example.accounts.AccountHandler] TRANSFER input={"fromAccountId":1,"toAccountId":2,"amount":25.5} result=200 [{"id":1,...},{"id":2,...}]
 * </pre>
 * The class name is that of the code that called {@link #log}, found from the call stack.
 * Calls that fail (status 400 and up) are logged as WARNING, others as INFO.
 * The file is appended to, so it keeps its history across restarts.
 */
public class CallLog implements AutoCloseable {

    /** Default location, relative to the folder the server is started from. */
    public static final String DEFAULT_FILE = "logs/accounts.log";

    private static final StackWalker STACK = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private final Logger logger;
    private final FileHandler file;

    public CallLog(Path path) {
        try {
            Path parent = path.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            file = new FileHandler(path.toString(), true);  // append
            file.setEncoding("UTF-8");
        } catch (IOException e) {
            throw new UncheckedIOException("Could not open log file " + path, e);
        }
        file.setFormatter(new LineFormatter());

        // A private logger, so lines go only to this file and not to the console
        logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.ALL);
        logger.addHandler(file);
    }

    /**
     * Logs one call.
     *
     * @param call   the call's name, such as CREATE, LIST or TRANSFER
     * @param input  the values it was called with, or null if none
     * @param status the HTTP status of the result
     * @param result the response body, or the error
     */
    public void log(String call, String input, int status, String result) {
        Class<?> caller = STACK.walk(frames -> frames
                .map(StackWalker.StackFrame::getDeclaringClass)
                .filter(c -> c != CallLog.class)
                .findFirst()
                .orElse(CallLog.class));

        LogRecord record = new LogRecord(status >= 400 ? Level.WARNING : Level.INFO,
                call + " input=" + oneLine(input == null ? "(none)" : input)
                        + " result=" + status + " " + oneLine(result));
        record.setSourceClassName(caller.getName());
        record.setLoggerName(logger.getName());
        logger.log(record);
        file.flush();
    }

    @Override
    public void close() {
        file.close();
    }

    /** Keeps each call on one line, so the file can be read and searched line by line. */
    private static String oneLine(String s) {
        return s == null ? "" : s.replace("\r", "\\r").replace("\n", "\\n");
    }

    /** Formats each record as: timestamp LEVEL [class] message */
    static final class LineFormatter extends Formatter {

        private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX");

        @Override
        public String format(LogRecord r) {
            String time = OffsetDateTime.ofInstant(r.getInstant(), ZoneId.systemDefault()).format(TIME);
            return String.format("%s %-7s [%s] %s%n", time, r.getLevel().getName(), r.getSourceClassName(),
                    r.getMessage());
        }
    }
}
