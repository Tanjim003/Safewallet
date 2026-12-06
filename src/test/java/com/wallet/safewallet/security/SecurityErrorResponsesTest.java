package com.wallet.safewallet.security;

import com.wallet.safewallet.entity.User;
import com.wallet.safewallet.repository.UserRepository;
import com.wallet.safewallet.util.JwtUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/**
 * Runs a real embedded Tomcat, so error dispatch to /error behaves as in production
 * (MockMvc and mock responses skip it).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SecurityErrorResponsesTest {

    private static final String STALE_PHONE = "01799999999";
    private static final String USER_PHONE = "01788888888";

    @LocalServerPort private int port;
    @Autowired private JwtUtil jwtUtil;
    @MockitoBean private UserRepository userRepository;

    private final HttpClient client = HttpClient.newHttpClient();

    private HttpResponse<String> send(String method, String path, String token) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .method(method, method.equals("GET")
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString("{\"amount\": 10}"));
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void assertJsonError(HttpResponse<String> res) {
        assertTrue(res.headers().firstValue("Content-Type").orElse("").startsWith("application/json"),
                "expected JSON content type");
        assertTrue(res.body().contains("\"success\":false"), "body: " + res.body());
    }

    @Test
    void staleUserToken_returns401Json() throws Exception {
        when(userRepository.findByPhone(STALE_PHONE)).thenReturn(Optional.empty());

        HttpResponse<String> res = send("GET", "/api/wallet/balance", jwtUtil.generateToken(STALE_PHONE));

        assertEquals(401, res.statusCode(), "body: " + res.body());
        assertJsonError(res);
    }

    @Test
    void missingToken_returns401Json() throws Exception {
        HttpResponse<String> res = send("GET", "/api/wallet/balance", null);

        assertEquals(401, res.statusCode(), "body: " + res.body());
        assertJsonError(res);
    }

    @Test
    void invalidToken_returns401Json() throws Exception {
        HttpResponse<String> res = send("GET", "/api/wallet/balance", "not.a.jwt");

        assertEquals(401, res.statusCode(), "body: " + res.body());
        assertJsonError(res);
    }

    @Test
    void authenticatedUser_unknownPath_returns404NotAuthError() throws Exception {
        User user = User.builder().phone(USER_PHONE).role("USER").build();
        when(userRepository.findByPhone(USER_PHONE)).thenReturn(Optional.of(user));

        HttpResponse<String> res = send("GET", "/api/does-not-exist", jwtUtil.generateToken(USER_PHONE));

        assertEquals(404, res.statusCode(), "body: " + res.body());
    }

    @Test
    void benchPing_doesNotExistOutsideBenchProfile() throws Exception {
        assertEquals(404, send("GET", "/api/bench/ping", null).statusCode());
    }

    @Test
    void userCallingAdminEndpoint_returns403Json() throws Exception {
        User user = User.builder().phone(USER_PHONE).role("USER").build();
        when(userRepository.findByPhone(USER_PHONE)).thenReturn(Optional.of(user));

        HttpResponse<String> res = send("POST", "/api/admin/wallet/topUp?targetPhone=x",
                jwtUtil.generateToken(USER_PHONE));

        assertEquals(403, res.statusCode(), "body: " + res.body());
        assertJsonError(res);
    }
}
