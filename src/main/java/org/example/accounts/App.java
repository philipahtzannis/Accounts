package org.example.accounts;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.util.concurrent.Executors;

public class App {

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        String dbUrl = System.getenv().getOrDefault("DB_URL", Database.DEFAULT_URL);

        Database db = new Database(dbUrl);
        AccountRepository accounts = new AccountRepository(db);
        TransferService transfers = new TransferService(db, accounts, new TransactionRepository(db));
        String logFile = System.getenv().getOrDefault("LOG_FILE", CallLog.DEFAULT_FILE);
        CallLog callLog = new CallLog(Path.of(logFile));

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api/accounts", new AccountHandler(accounts, transfers, callLog, createMapper()));
        server.createContext(HealthHandler.PATH, new HealthHandler(createMapper(), Clock.systemUTC()));
        SwaggerHandler swagger = new SwaggerHandler();
        server.createContext("/swagger", swagger);
        server.createContext("/openapi.yaml", swagger);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(1);
            db.close();
            callLog.close();
        }));

        System.out.println("Database: " + dbUrl);
        System.out.println("Call log: " + Path.of(logFile).toAbsolutePath());
        System.out.println("Accounts API listening on http://localhost:" + port + "/api/accounts");
        System.out.println("Health check: http://localhost:" + port + HealthHandler.PATH);
        System.out.println("Swagger UI: http://localhost:" + port + "/swagger");
    }

    /** The JSON setup shared by the server and the tests. */
    public static ObjectMapper createMapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())                       // java.time support
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)    // ISO-8601 dates
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES) // tolerate extra fields
                .setSerializationInclusion(JsonInclude.Include.NON_NULL)
                .enable(SerializationFeature.INDENT_OUTPUT);
    }
}
