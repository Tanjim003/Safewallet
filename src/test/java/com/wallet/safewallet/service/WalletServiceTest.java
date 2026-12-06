package com.wallet.safewallet.service;

import com.wallet.safewallet.dto.SendMoneyRequest;
import com.wallet.safewallet.dto.TransferResponse;
import com.wallet.safewallet.entity.Transaction;
import com.wallet.safewallet.entity.User;
import com.wallet.safewallet.entity.Wallet;
import com.wallet.safewallet.repository.TransactionRepository;
import com.wallet.safewallet.repository.UserRepository;
import com.wallet.safewallet.repository.WalletRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WalletServiceTest {

    private static final String LOW_PHONE = "01700000001";
    private static final String HIGH_PHONE = "01700000002";

    @Mock private WalletRepository walletRepository;
    @Mock private UserRepository userRepository;
    @Mock private TransactionRepository transactionRepository;
    @Mock private FraudDetectionService fraudDetectionService;

    private WalletService walletService;

    private User lowUser;
    private User highUser;

    @BeforeEach
    void setUp() {
        // Real metrics: MetricsService exposes public final fields that a mock would leave null
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        walletService = new WalletService(walletRepository, userRepository, transactionRepository,
                fraudDetectionService, new MetricsService(registry), registry);

        lowUser = User.builder().id(1L).phone(LOW_PHONE).build();
        highUser = User.builder().id(2L).phone(HIGH_PHONE).build();
    }

    private void stubUsersAndWallets() {
        when(userRepository.findByPhone(LOW_PHONE)).thenReturn(Optional.of(lowUser));
        when(userRepository.findByPhone(HIGH_PHONE)).thenReturn(Optional.of(highUser));
        when(walletRepository.findByUserIdWithLock(1L)).thenReturn(Optional.of(wallet(10L, 1L)));
        when(walletRepository.findByUserIdWithLock(2L)).thenReturn(Optional.of(wallet(20L, 2L)));
        // Like JPA with an IDENTITY id: save returns the entity with its generated id
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> {
            Transaction t = inv.getArgument(0);
            t.setId(99L);
            return t;
        });
    }

    private static Wallet wallet(Long id, Long userId) {
        return Wallet.builder().id(id).userId(userId)
                .balance(new BigDecimal("1000.00")).isFrozen(false).build();
    }

    private static SendMoneyRequest request(String recipientPhone) {
        SendMoneyRequest r = new SendMoneyRequest();
        r.setRecipientPhone(recipientPhone);
        r.setAmount(new BigDecimal("100.00"));
        return r;
    }

    @Test
    @DisplayName("Low id -> high id transfer locks the lower user id first")
    void lowToHigh_locksLowerIdFirst() {
        stubUsersAndWallets();

        walletService.sendMoney(LOW_PHONE, request(HIGH_PHONE));

        InOrder order = inOrder(walletRepository);
        order.verify(walletRepository).findByUserIdWithLock(1L);
        order.verify(walletRepository).findByUserIdWithLock(2L);
    }

    @Test
    @DisplayName("High id -> low id transfer still locks the lower user id first")
    void highToLow_locksLowerIdFirst() {
        stubUsersAndWallets();

        walletService.sendMoney(HIGH_PHONE, request(LOW_PHONE));

        InOrder order = inOrder(walletRepository);
        order.verify(walletRepository).findByUserIdWithLock(1L);
        order.verify(walletRepository).findByUserIdWithLock(2L);
    }

    @Test
    @DisplayName("Balances move by the amount in the correct direction")
    void transfer_movesMoney() {
        stubUsersAndWallets();
        Wallet high = wallet(20L, 2L);
        Wallet low = wallet(10L, 1L);
        when(walletRepository.findByUserIdWithLock(2L)).thenReturn(Optional.of(high));
        when(walletRepository.findByUserIdWithLock(1L)).thenReturn(Optional.of(low));

        walletService.sendMoney(HIGH_PHONE, request(LOW_PHONE));

        assertEquals(new BigDecimal("900.00"), high.getBalance());
        assertEquals(new BigDecimal("1100.00"), low.getBalance());
    }

    @Test
    @DisplayName("Transfer returns a TransferResponse with id, recipient and new balance")
    void transfer_returnsResponse() {
        stubUsersAndWallets();

        TransferResponse res = walletService.sendMoney(LOW_PHONE, request(HIGH_PHONE));

        assertEquals(99L, res.transactionId());
        assertEquals(HIGH_PHONE, res.recipientPhone());
        assertEquals(new BigDecimal("100.00"), res.amount());
        assertEquals(new BigDecimal("900.00"), res.balanceAfter());
        assertEquals("SUCCESS", res.status());
        assertNotNull(res.createdAt());
    }

    @Test
    @DisplayName("Self transfer is rejected before any wallet is locked")
    void selfTransfer_rejectedBeforeLocking() {
        when(userRepository.findByPhone(LOW_PHONE)).thenReturn(Optional.of(lowUser));

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> walletService.sendMoney(LOW_PHONE, request(LOW_PHONE)));

        assertEquals("Cannot transfer to yourself !", ex.getMessage());
        verify(walletRepository, never()).findByUserIdWithLock(anyLong());
    }
}
