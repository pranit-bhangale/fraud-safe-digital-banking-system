package com.banking.transaction.saga;

import com.banking.transaction.client.AccountClient;
import com.banking.transaction.dto.BalanceOperationRequest;
import com.banking.transaction.dto.BalanceOperationResponse;
import com.banking.transaction.dto.SagaContext;
import com.banking.transaction.exception.UpdateBalanceException;
import com.banking.transaction.model.TransactionType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UpdateBalanceTest {

    @Mock
    private AccountClient accountClient;

    @InjectMocks
    private UpdateBalance updateBalance;

    @Test
    @DisplayName("Forward Flow: Debits sender and credits receiver on fraud approval")
    void shouldDebitSenderAndCreditReceiver() {
        SagaContext context = SagaContext.builder()
                .transactionId(UUID.randomUUID())
                .sagaId(UUID.randomUUID())
                .referenceNo("TXN-12345")
                .senderAccountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .amount(new BigDecimal("500.00"))
                .transactionType(TransactionType.TRANSFER)
                .build();

        when(accountClient.debitBalance(eq(10_000_000_000_001L), any(BalanceOperationRequest.class)))
                .thenReturn(BalanceOperationResponse.success(
                        context.transactionId(), context.sagaId(), 10_000_000_000_001L,
                        new BigDecimal("500.00"), "Debit OK"
                ));

        when(accountClient.creditBalance(eq(10_000_000_000_002L), any(BalanceOperationRequest.class)))
                .thenReturn(BalanceOperationResponse.success(
                        context.transactionId(), context.sagaId(), 10_000_000_000_002L,
                        new BigDecimal("500.00"), "Credit OK"
                ));

        BigDecimal balanceAfter = updateBalance.execute(context);

        assertEquals(new BigDecimal("500.00"), balanceAfter);
        verify(accountClient).debitBalance(eq(10_000_000_000_001L), any(BalanceOperationRequest.class));
        verify(accountClient).creditBalance(eq(10_000_000_000_002L), any(BalanceOperationRequest.class));
    }

    @Test
    @DisplayName("Deposit/Credit Flow: Credits target account without debiting")
    void shouldCreditAccountOnDepositAndCredit() {
        SagaContext context = SagaContext.builder()
                .transactionId(UUID.randomUUID())
                .sagaId(UUID.randomUUID())
                .referenceNo("TXN-DEP-1")
                .senderAccountNo(10_000_000_000_001L)
                .amount(new BigDecimal("300.00"))
                .transactionType(TransactionType.DEPOSIT)
                .build();

        when(accountClient.creditBalance(eq(10_000_000_000_001L), any(BalanceOperationRequest.class)))
                .thenReturn(BalanceOperationResponse.success(
                        context.transactionId(), context.sagaId(), 10_000_000_000_001L,
                        new BigDecimal("1300.00"), "Credit OK"
                ));

        BigDecimal balanceAfter = updateBalance.execute(context);

        assertEquals(new BigDecimal("1300.00"), balanceAfter);
        verify(accountClient).creditBalance(eq(10_000_000_000_001L), any(BalanceOperationRequest.class));
        verify(accountClient, never()).debitBalance(any(), any());
    }

    @Test
    @DisplayName("Withdrawal/Debit Flow: Debits target account without crediting")
    void shouldDebitAccountOnWithdrawalAndDebit() {
        SagaContext context = SagaContext.builder()
                .transactionId(UUID.randomUUID())
                .sagaId(UUID.randomUUID())
                .referenceNo("TXN-WDR-1")
                .senderAccountNo(10_000_000_000_001L)
                .amount(new BigDecimal("200.00"))
                .transactionType(TransactionType.WITHDRAWAL)
                .build();

        when(accountClient.debitBalance(eq(10_000_000_000_001L), any(BalanceOperationRequest.class)))
                .thenReturn(BalanceOperationResponse.success(
                        context.transactionId(), context.sagaId(), 10_000_000_000_001L,
                        new BigDecimal("800.00"), "Debit OK"
                ));

        BigDecimal balanceAfter = updateBalance.execute(context);

        assertEquals(new BigDecimal("800.00"), balanceAfter);
        verify(accountClient).debitBalance(eq(10_000_000_000_001L), any(BalanceOperationRequest.class));
        verify(accountClient, never()).creditBalance(any(), any());
    }

    @Test
    @DisplayName("Compensation Flow: Automatically refunds sender if receiver credit fails")
    void shouldCompensateSenderWhenReceiverFails() {
        SagaContext context = SagaContext.builder()
                .transactionId(UUID.randomUUID())
                .sagaId(UUID.randomUUID())
                .referenceNo("TXN-12345")
                .senderAccountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .amount(new BigDecimal("500.00"))
                .transactionType(TransactionType.TRANSFER)
                .build();

        when(accountClient.debitBalance(eq(10_000_000_000_001L), any(BalanceOperationRequest.class)))
                .thenReturn(BalanceOperationResponse.success(
                        context.transactionId(), context.sagaId(), 10_000_000_000_001L,
                        new BigDecimal("500.00"), "Debit OK"
                ));

        // Receiver credit fails
        when(accountClient.creditBalance(eq(10_000_000_000_002L), any(BalanceOperationRequest.class)))
                .thenReturn(BalanceOperationResponse.failure(
                        context.transactionId(), context.sagaId(), 10_000_000_000_002L,
                        BigDecimal.ZERO, "Account frozen"
                ));

        // Compensating refund succeeds
        when(accountClient.creditBalance(eq(10_000_000_000_001L), any(BalanceOperationRequest.class)))
                .thenReturn(BalanceOperationResponse.success(
                        context.transactionId(), context.sagaId(), 10_000_000_000_001L,
                        new BigDecimal("1000.00"), "Refund OK"
                ));

        assertThrows(UpdateBalanceException.class,
                () -> updateBalance.execute(context));

        // Verify compensation refund was dispatched to sender
        verify(accountClient).creditBalance(eq(10_000_000_000_001L), any(BalanceOperationRequest.class));
    }

    @Test
    @DisplayName("Release Flow: Releases reservation when debit fails")
    void shouldReleaseReservationWhenDebitFails() {
        SagaContext context = SagaContext.builder()
                .transactionId(UUID.randomUUID())
                .sagaId(UUID.randomUUID())
                .referenceNo("TXN-DEBIT-FAIL")
                .senderAccountNo(10_000_000_000_001L)
                .amount(new BigDecimal("200.00"))
                .transactionType(TransactionType.WITHDRAWAL)
                .build();

        when(accountClient.debitBalance(eq(10_000_000_000_001L), any(BalanceOperationRequest.class)))
                .thenReturn(BalanceOperationResponse.failure(
                        context.transactionId(), context.sagaId(), 10_000_000_000_001L,
                        BigDecimal.ZERO, "Account frozen"
                ));
        when(accountClient.releaseBalance(eq(10_000_000_000_001L), any(BalanceOperationRequest.class)))
                .thenReturn(BalanceOperationResponse.success(
                        context.transactionId(), context.sagaId(), 10_000_000_000_001L,
                        new BigDecimal("1000.00"), "Released"
                ));

        assertThrows(UpdateBalanceException.class, () -> updateBalance.execute(context));

        verify(accountClient).releaseBalance(eq(10_000_000_000_001L), any(BalanceOperationRequest.class));
    }
}
