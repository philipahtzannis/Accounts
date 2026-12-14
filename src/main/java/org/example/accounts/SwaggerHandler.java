package org.example.accounts;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * Serves the API documentation:
 *   GET /swagger        Swagger UI page (its scripts load from the unpkg CDN)
 *   GET /openapi.yaml   the OpenAPI document from src/main/resources
 */
public class SwaggerHandler implements HttpHandler {

    private static final String SWAGGER_UI = "https://unpkg.com/swagger-ui-dist@5";

    private static final String PAGE = """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="utf-8">
              <title>Accounts API</title>
              <link rel="stylesheet" href="%1$s/swagger-ui.css">
            </head>
            <body>
              <div id="swagger-ui"></div>
              <script src="%1$s/swagger-ui-bundle.js"></script>
              <script>
                SwaggerUIBundle({ url: "/openapi.yaml", dom_id: "#swagger-ui" });
              </script>
            </body>
            </html>
            """.formatted(SWAGGER_UI);

    private final byte[] spec;

    public SwaggerHandler() {
        try (InputStream in = SwaggerHandler.class.getResourceAsStream("/openapi.yaml")) {
            if (in == null) throw new IllegalStateException("openapi.yaml not found on the classpath");
            spec = in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String path = ex.getRequestURI().getPath().replaceAll("/+$", "");
            if (!ex.getRequestMethod().equals("GET")) {
                send(ex, 405, "text/plain", "Method not allowed".getBytes(StandardCharsets.UTF_8));
            } else if (path.equals("/swagger")) {
                send(ex, 200, "text/html; charset=utf-8", PAGE.getBytes(StandardCharsets.UTF_8));
            } else if (path.equals("/openapi.yaml")) {
                send(ex, 200, "application/yaml; charset=utf-8", spec);
            } else {
                send(ex, 404, "text/plain", "Not found".getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    private static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(status, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }
}
