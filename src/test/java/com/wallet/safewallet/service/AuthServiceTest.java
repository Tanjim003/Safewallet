package com.wallet.safewallet.service;

import com.wallet.safewallet.dto.ApiResponseDTO;
import com.wallet.safewallet.dto.RegisterRequest;
import com.wallet.safewallet.entity.User;
import com.wallet.safewallet.entity.Wallet;
import com.wallet.safewallet.repository.UserRepository;
import com.wallet.safewallet.repository.WalletRepository;
import com.wallet.safewallet.util.JwtUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private WalletRepository walletRepository;
    @Mock private BCryptPasswordEncoder passwordEncoder;
    @Mock private JwtUtil jwtUtil;
    @Mock private OtpService otpService;
    @Mock private TransactionTemplate transactionTemplate;

    @InjectMocks
    private AuthService authService;

    private RegisterRequest request;

    @BeforeEach
    void setUp() {
        request = new RegisterRequest();
        request.setPhone("01712345678");
        request.setFullName("Test User");
        request.setPassword("secret123");

        // Fake transaction: just run the callback
        doAnswer(inv -> {
            Consumer<TransactionStatus> callback = inv.getArgument(0);
            callback.accept(mock(TransactionStatus.class));
            return null;
        }).when(transactionTemplate).executeWithoutResult(any());
    }

    private void stubSuccessfulSaves() {
        when(userRepository.existsByPhone(request.getPhone())).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenReturn("hashed");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(1L);
            return u;
        });
    }

    @Test
    @DisplayName("Redis failure should not undo registration")
    void registerShouldSucceedWhenRedisFails() {
        stubSuccessfulSaves();
        when(otpService.generateOtpandStore(request.getPhone()))
                .thenThrow(new RedisConnectionFailureException("Redis down"));

        ApiResponseDTO<Void> response = authService.register(request);

        assertTrue(response.isSuccess());
        assertTrue(response.getMessage().contains("OTP could not be sent"));
        verify(userRepository).save(any(User.class));
        verify(walletRepository).save(any(Wallet.class));
    }

    @Test
    @DisplayName("OTP is generated only after user and wallet are saved")
    void registerShouldGenerateOtpAfterTransaction() {
        stubSuccessfulSaves();
        when(otpService.generateOtpandStore(request.getPhone())).thenReturn("123456");

        ApiResponseDTO<Void> response = authService.register(request);

        assertTrue(response.isSuccess());
        assertEquals("Registration successful. Check your phone for OTP.", response.getMessage());

        InOrder order = inOrder(transactionTemplate, walletRepository, otpService);
        order.verify(transactionTemplate).executeWithoutResult(any());
        order.verify(walletRepository).save(any(Wallet.class));
        order.verify(otpService).generateOtpandStore(request.getPhone());
    }

    @Test
    @DisplayName("Duplicate phone should be rejected without saving or sending OTP")
    void registerShouldRejectDuplicatePhone() {
        when(userRepository.existsByPhone(request.getPhone())).thenReturn(true);

        assertThrows(RuntimeException.class, () -> authService.register(request));

        verify(userRepository, never()).save(any());
        verify(walletRepository, never()).save(any());
        verifyNoInteractions(otpService);
    }
}
