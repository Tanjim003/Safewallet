package com.wallet.safewallet.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Result of a successful transfer, returned to the sender.
 * Fraud flags are deliberately not exposed to the client.
 */
public record TransferResponse(
        Long transactionId,
        String recipientPhone,
        BigDecimal amount,
        BigDecimal balanceAfter,
        String status,
        LocalDateTime createdAt
) {
}
