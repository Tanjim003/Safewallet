package com.wallet.safewallet.security;

import com.wallet.safewallet.entity.User;
import com.wallet.safewallet.repository.UserRepository;
import com.wallet.safewallet.util.JwtUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class JwtAuthFilterTest {

    private static final String TOKEN = "valid.jwt.token";
    private static final String PHONE = "01700000000";

    @Mock private JwtUtil jwtUtil;
    @Mock private UserRepository userRepository;
    @Mock private AuthenticationEntryPoint authenticationEntryPoint;

    @InjectMocks
    private JwtAuthFilter jwtAuthFilter;

    private MockHttpServletRequest request;
    private MockHttpServletResponse response;
    private MockFilterChain chain;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        request = new MockHttpServletRequest("GET", "/api/wallet/balance");
        request.addHeader("Authorization", "Bearer " + TOKEN);
        response = new MockHttpServletResponse();
        chain = new MockFilterChain();

        when(jwtUtil.isTokenValid(TOKEN)).thenReturn(true);
        when(jwtUtil.extractPhone(TOKEN)).thenReturn(PHONE);
    }

    @AfterEach
    void tearDown() {
        // SecurityContextHolder is ThreadLocal: do not leak auth into other tests
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Valid token for a deleted user goes to the 401 entry point and stops the chain")
    void missingUser_delegatesToEntryPoint() throws Exception {
        when(userRepository.findByPhone(PHONE)).thenReturn(Optional.empty());

        jwtAuthFilter.doFilter(request, response, chain);

        verify(authenticationEntryPoint).commence(eq(request), eq(response), any(AuthenticationException.class));
        assertNull(chain.getRequest(), "filter chain must not continue");
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    @DisplayName("Valid token for an existing user authenticates with the DB role")
    void existingUser_authenticatedWithDbRole() throws Exception {
        User admin = User.builder().phone(PHONE).role("ADMIN").build();
        when(userRepository.findByPhone(PHONE)).thenReturn(Optional.of(admin));

        jwtAuthFilter.doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        assertNotNull(chain.getRequest(), "filter chain must continue");
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertNotNull(auth);
        assertEquals(PHONE, auth.getPrincipal());
        assertTrue(auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_ADMIN"::equals));
    }
}
