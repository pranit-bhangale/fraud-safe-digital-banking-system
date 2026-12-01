package com.banking.transaction.service;

import com.banking.transaction.client.AccountClient;
import com.banking.transaction.client.AccountDto;
import com.banking.transaction.dto.TransactionRequest;
import com.banking.transaction.entity.Transaction;
import com.banking.transaction.exception.TransactionException;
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
                .senderAccountNo("ACC-1111")
                .receiverAccountNo("ACC-2222")
                .amount(new BigDecimal("100.00"))
                .transactionType(TransactionType.TRANSFER)
                .build();

        when(accountClient.getAccount("ACC-1111")).thenThrow(new RuntimeException("Connection refused"));

        TransactionException ex = assertThrows(TransactionException.class,
                () -> transactionService.createNewTransaction(request));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        verify(transactionRepository, never()).save(any());
    }

    @Test
    void rejectsTransactionOnAccountOwnedByAnotherUser() {
        TransactionRequest request = TransactionRequest.builder()
                .senderAccountNo("ACC-OTHER")
                .receiverAccountNo("ACC-2222")
                .amount(new BigDecimal("100.00"))
                .transactionType(TransactionType.TRANSFER)
                .build();

        when(accountClient.getAccount("ACC-OTHER"))
                .thenReturn(new AccountDto(new AccountDto.AccountInformationDto(UUID.randomUUID(), "ACTIVE")));

        TransactionException ex = assertThrows(TransactionException.class,
                () -> transactionService.createNewTransaction(request));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        verify(transactionRepository, never()).save(any());
    }

    @Test
    void rejectsReadingAnotherUsersTransaction() {
        Transaction txn = Transaction.builder()
                .id(UUID.randomUUID())
                .userId(UUID.randomUUID())
                .referenceNo("TXN-OTHER")
                .accountNo("ACC-OTHER")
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
}
