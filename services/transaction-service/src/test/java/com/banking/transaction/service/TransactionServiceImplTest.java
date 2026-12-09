package com.banking.transaction.service;

import com.banking.transaction.client.AccountClient;
import com.banking.transaction.client.AccountDto;
import com.banking.transaction.dto.TransactionRequest;
import com.banking.transaction.dto.TransactionResponse;
import com.banking.transaction.entity.Saga;
import com.banking.transaction.entity.Transaction;
import com.banking.transaction.exception.InvalidTransactionException;
import com.banking.transaction.exception.TransactionException;
import com.banking.transaction.model.SagaState;
import com.banking.transaction.model.TransactionStatus;
import com.banking.transaction.model.TransactionType;
import com.banking.transaction.repository.TransactionRepository;
import com.banking.transaction.saga.TransactionSagaOrchestrator;
import com.banking.transaction.security.InternalSecurityEvaluator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransactionServiceImplTest {

    @Mock
    private TransactionRepository transactionRepository;

    @Mock
    private AccountClient accountClient;

    @Mock
    private TransactionSagaOrchestrator sagaOrchestrator;

    @Mock
    private InternalSecurityEvaluator internalSecurityEvaluator;

    @InjectMocks
    private TransactionServiceImpl transactionService;

    private UUID userId;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject(userId.toString())
                .claim("username", "johndoe")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")))
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void failsClosedWhenAccountServiceIsUnavailable() {
        TransactionRequest request = TransactionRequest.builder()
                .senderAccountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .amount(new BigDecimal("100.00"))
                .transactionType(TransactionType.TRANSFER)
                .build();

        when(accountClient.getAccount(10_000_000_000_001L)).thenThrow(new RuntimeException("Connection refused"));

        TransactionException ex = assertThrows(TransactionException.class,
                () -> transactionService.createNewTransaction(request));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        verify(sagaOrchestrator, never()).persistTransactionAndSaga(any());
    }

    @Test
    void rejectsTransactionOnAccountOwnedByAnotherUser() {
        TransactionRequest request = TransactionRequest.builder()
                .senderAccountNo(10_000_000_000_999L)
                .receiverAccountNo(10_000_000_000_002L)
                .amount(new BigDecimal("100.00"))
                .transactionType(TransactionType.TRANSFER)
                .build();

        when(accountClient.getAccount(10_000_000_000_999L))
                .thenReturn(new AccountDto(new AccountDto.AccountInformationDto(UUID.randomUUID(), "ACTIVE")));

        TransactionException ex = assertThrows(TransactionException.class,
                () -> transactionService.createNewTransaction(request));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        verify(sagaOrchestrator, never()).persistTransactionAndSaga(any());
    }

    @Test
    void rejectsReadingAnotherUsersTransaction() {
        Transaction txn = Transaction.builder()
                .id(UUID.randomUUID())
                .userId(UUID.randomUUID())
                .referenceNo("TXN-OTHER")
                .accountNo(10_000_000_000_999L)
                .type(TransactionType.TRANSFER)
                .status(TransactionStatus.COMPLETED)
                .amount(new BigDecimal("100.00"))
                .transactionDate(Instant.now())
                .build();

        when(transactionRepository.findByReferenceNo("TXN-OTHER")).thenReturn(Optional.of(txn));
        when(internalSecurityEvaluator.isInternalReadAllowed()).thenReturn(false);

        TransactionException ex = assertThrows(TransactionException.class,
                () -> transactionService.getTransactionByReference("TXN-OTHER"));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
    }

    @Test
    void returnsCompletedResultAfterSagaFinishes() {
        TransactionRequest request = TransactionRequest.builder()
                .senderAccountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .amount(new BigDecimal("250.00"))
                .transactionType(TransactionType.TRANSFER)
                .description("Monthly rent payment")
                .build();

        UUID txnUuid = UUID.randomUUID();
        UUID sagaUuid = UUID.randomUUID();

        when(accountClient.getAccount(10_000_000_000_001L))
                .thenReturn(new AccountDto(new AccountDto.AccountInformationDto(userId, "SAVING", "ACTIVE")));
        when(accountClient.getAccountStatus(10_000_000_000_002L))
                .thenReturn(new AccountDto.AccountInformationDto(null, "CURRENT", "ACTIVE"));
        when(sagaOrchestrator.persistTransactionAndSaga(any(Transaction.class))).thenAnswer(inv -> {
            Transaction t = inv.getArgument(0);
            t.setId(txnUuid);
            return t;
        });
        Transaction completedTxn = Transaction.builder()
                .id(txnUuid)
                .userId(userId)
                .referenceNo("TXN-COMPLETED-1")
                .accountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .accountType("SAVING")
                .type(TransactionType.TRANSFER)
                .status(TransactionStatus.COMPLETED)
                .amount(new BigDecimal("250.00"))
                .balanceAfter(new BigDecimal("750.00"))
                .fraudScore(0)
                .description("Monthly rent payment")
                .transactionDate(Instant.now())
                .build();
        when(transactionRepository.findByReferenceNo(any(String.class))).thenReturn(Optional.of(completedTxn));
        when(sagaOrchestrator.findSaga(completedTxn)).thenReturn(Optional.of(
                Saga.builder().id(sagaUuid).transaction(completedTxn).sagaState(SagaState.COMPLETED).build()
        ));

        TransactionResponse response = transactionService.createNewTransaction(request);

        verify(sagaOrchestrator).startSaga(any(Transaction.class));
        verify(sagaOrchestrator).awaitCompletion(any(String.class));
        assertEquals(TransactionStatus.COMPLETED, response.transactionStatus());
        assertEquals("SAVING", response.accountType());
        assertEquals(sagaUuid, response.sagaId());
        assertEquals(SagaState.COMPLETED, response.sagaState());
        assertEquals(new BigDecimal("750.00"), response.balanceAfter());
        assertEquals(0, response.fraudScore());
        assertEquals("Transaction completed successfully", response.message());
    }

    @Test
    void rejectsTransferWhenReceiverAccountMissing() {
        TransactionRequest request = TransactionRequest.builder()
                .senderAccountNo(10_000_000_000_001L)
                .amount(new BigDecimal("100.00"))
                .transactionType(TransactionType.TRANSFER)
                .build();

        assertThrows(InvalidTransactionException.class, () -> transactionService.createNewTransaction(request));
        verify(sagaOrchestrator, never()).persistTransactionAndSaga(any());
    }

    @Test
    void rejectsTransferFromFixedDepositAccount() {
        TransactionRequest request = TransactionRequest.builder()
                .senderAccountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .amount(new BigDecimal("100.00"))
                .transactionType(TransactionType.TRANSFER)
                .build();

        when(accountClient.getAccount(10_000_000_000_001L))
                .thenReturn(new AccountDto(new AccountDto.AccountInformationDto(userId, "FIXED_DEPOSIT", "ACTIVE")));

        assertThrows(InvalidTransactionException.class, () -> transactionService.createNewTransaction(request));
        verify(sagaOrchestrator, never()).persistTransactionAndSaga(any());
    }

    @Test
    void rejectsWhenAvailableBalanceIsInsufficient() {
        TransactionRequest request = TransactionRequest.builder()
                .senderAccountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .amount(new BigDecimal("500.00"))
                .transactionType(TransactionType.TRANSFER)
                .build();

        when(accountClient.getAccount(10_000_000_000_001L))
                .thenReturn(new AccountDto(new AccountDto.AccountInformationDto(
                        userId, "SAVING", "ACTIVE",
                        new BigDecimal("600.00"), new BigDecimal("300.00"),
                        new BigDecimal("300.00"), new BigDecimal("25000.00")
                )));

        assertThrows(InvalidTransactionException.class, () -> transactionService.createNewTransaction(request));
        verify(sagaOrchestrator, never()).persistTransactionAndSaga(any());
    }

    @Test
    void rejectsWhenDailyTransferLimitExceeded() {
        TransactionRequest request = TransactionRequest.builder()
                .senderAccountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .amount(new BigDecimal("6000.00"))
                .transactionType(TransactionType.TRANSFER)
                .build();

        when(accountClient.getAccount(10_000_000_000_001L))
                .thenReturn(new AccountDto(new AccountDto.AccountInformationDto(
                        userId, "SAVING", "ACTIVE",
                        new BigDecimal("50000.00"), BigDecimal.ZERO,
                        new BigDecimal("50000.00"), new BigDecimal("25000.00")
                )));
        when(transactionRepository.sumOutgoingAmountSince(any(), any(), any(), any()))
                .thenReturn(new BigDecimal("20000.00"));

        assertThrows(InvalidTransactionException.class, () -> transactionService.createNewTransaction(request));
        verify(sagaOrchestrator, never()).persistTransactionAndSaga(any());
    }

    @Test
    void replaysExistingTransactionWhenIdempotencyKeyMatches() {
        TransactionRequest request = TransactionRequest.builder()
                .senderAccountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .amount(new BigDecimal("250.00"))
                .transactionType(TransactionType.TRANSFER)
                .build();

        Transaction existing = Transaction.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .referenceNo("TXN-IDEM-1")
                .idempotencyKey("idem-key-123")
                .accountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .accountType("SAVING")
                .type(TransactionType.TRANSFER)
                .status(TransactionStatus.COMPLETED)
                .amount(new BigDecimal("250.00"))
                .balanceAfter(new BigDecimal("750.00"))
                .transactionDate(Instant.now())
                .build();

        when(transactionRepository.findByUserIdAndIdempotencyKey(userId, "idem-key-123"))
                .thenReturn(Optional.of(existing));

        TransactionResponse response = transactionService.createNewTransaction(request, "idem-key-123");

        assertEquals("TXN-IDEM-1", response.referenceNo());
        assertEquals(TransactionStatus.COMPLETED, response.transactionStatus());
        verify(accountClient, never()).getAccount(any());
        verify(sagaOrchestrator, never()).persistTransactionAndSaga(any());
    }

    @Test
    void rejectsConflictingPayloadForSameIdempotencyKey() {
        TransactionRequest differentAmount = TransactionRequest.builder()
                .senderAccountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .amount(new BigDecimal("999.00"))
                .transactionType(TransactionType.TRANSFER)
                .build();

        Transaction existing = Transaction.builder()
                .id(UUID.randomUUID())
                .userId(userId)
                .referenceNo("TXN-IDEM-1")
                .idempotencyKey("idem-key-123")
                .accountNo(10_000_000_000_001L)
                .receiverAccountNo(10_000_000_000_002L)
                .type(TransactionType.TRANSFER)
                .status(TransactionStatus.COMPLETED)
                .amount(new BigDecimal("250.00"))
                .transactionDate(Instant.now())
                .build();

        when(transactionRepository.findByUserIdAndIdempotencyKey(userId, "idem-key-123"))
                .thenReturn(Optional.of(existing));

        TransactionException ex = assertThrows(TransactionException.class,
                () -> transactionService.createNewTransaction(differentAmount, "idem-key-123"));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        assertEquals("IDEMPOTENCY_CONFLICT", ex.getErrorCode());
    }
}
