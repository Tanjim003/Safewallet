package com.wallet.safewallet;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Points Redis at a closed port to simulate a Redis outage.
 * Overall health goes DOWN, but liveness and readiness stay UP.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.data.redis.url=redis://localhost:1")
@ActiveProfiles("test")
class HealthProbesTest {

    @LocalServerPort private int port;

    private final HttpClient client = HttpClient.newHttpClient();

    private HttpResponse<String> get(String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void redisDown_overallHealthIsDown() throws Exception {
        HttpResponse<String> res = get("/actuator/health");

        assertEquals(503, res.statusCode(), "body: " + res.body());
        assertTrue(res.body().contains("redis"), "body: " + res.body());
    }

    @Test
    void redisDown_readinessStaysUpAndChecksDb() throws Exception {
        HttpResponse<String> res = get("/actuator/health/readiness");

        assertEquals(200, res.statusCode(), "body: " + res.body());
        assertTrue(res.body().contains("\"db\""), "readiness should check Postgres: " + res.body());
        assertFalse(res.body().contains("redis"), "readiness must not check Redis: " + res.body());
    }

    @Test
    void redisDown_livenessStaysUpWithNoExternalChecks() throws Exception {
        HttpResponse<String> res = get("/actuator/health/liveness");

        assertEquals(200, res.statusCode(), "body: " + res.body());
        assertFalse(res.body().contains("redis"), "body: " + res.body());
        assertFalse(res.body().contains("\"db\""), "body: " + res.body());
    }
}
