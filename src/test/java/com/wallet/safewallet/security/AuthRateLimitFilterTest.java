package com.wallet.safewallet.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.*;

/** Real Tomcat: proves the filter is registered, ordered, and scoped to auth endpoints. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"ratelimit.auth.capacity=2", "ratelimit.auth.refill-period-seconds=60"})
@ActiveProfiles("test")
class AuthRateLimitFilterTest {

    @LocalServerPort private int port;

    private final HttpClient client = HttpClient.newHttpClient();

    private HttpResponse<String> post(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}")) // invalid body: never reaches the DB
                .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void loginIsLimitedPerIp_with429AndRetryAfter() throws Exception {
        assertNotEquals(429, post("/api/auth/login").statusCode());
        assertNotEquals(429, post("/api/auth/login").statusCode());

        HttpResponse<String> limited = post("/api/auth/login");

        assertEquals(429, limited.statusCode(), "body: " + limited.body());
        assertTrue(limited.headers().firstValue("Retry-After").isPresent());
        assertTrue(limited.body().contains("\"success\":false"), "body: " + limited.body());
    }

    @Test
    void transfersAreNeverRateLimited() throws Exception {
        for (int i = 0; i < 5; i++) {
            // No token, so 401, but never 429: the benchmark path is not limited
            assertEquals(401, post("/api/wallet/send").statusCode());
        }
    }
}
