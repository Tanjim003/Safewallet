package com.wallet.safewallet.security;

import com.wallet.safewallet.controller.AdminController;
import com.wallet.safewallet.exception.GlobalExceptionHandler;
import com.wallet.safewallet.payment.PaymentRequest;
import com.wallet.safewallet.service.PaymentService;
import com.wallet.safewallet.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest
@ActiveProfiles("test")
class MethodSecurityTest {

    @Autowired private AdminController adminController;
    @MockitoBean private PaymentService paymentService;
    @MockitoBean private UserService userService;

    @Test
    @WithMockUser(roles = "USER")
    void user_cannotCallAdminMethod() {
        // Calls the bean directly, so the URL rule is bypassed: only @PreAuthorize can stop this
        assertThrows(AccessDeniedException.class,
                () -> adminController.topUp("01700000000", mock(PaymentRequest.class)));
        verify(paymentService, never()).topUp(any(), any());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void admin_canCallAdminMethod() {
        adminController.topUp("01700000000", mock(PaymentRequest.class));

        verify(paymentService).topUp(any(), any());
    }

    @Test
    void accessDenied_isHandledAs403_notByRuntimeHandler() {
        // Spring picks the closest matching @ExceptionHandler by exception type
        var resolver = new ExceptionHandlerMethodResolver(GlobalExceptionHandler.class);

        var method = resolver.resolveMethod(new AccessDeniedException("denied"));

        assertNotNull(method);
        assertEquals("handleAccessDenied", method.getName());
    }
}
