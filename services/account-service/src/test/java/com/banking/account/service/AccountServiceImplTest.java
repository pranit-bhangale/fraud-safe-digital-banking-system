package com.banking.account.service;

import com.banking.account.client.TransactionGrpcClient;
import com.banking.account.client.UserClient;
import com.banking.account.dto.AccountCreationRequest;
import com.banking.account.dto.BalanceOperationRequest;
import com.banking.account.dto.BalanceOperationResponse;
import com.banking.account.entity.Account;
import com.banking.account.exception.AccountException;
import com.banking.account.model.AccountStatus;
import com.banking.account.model.AccountType;
import com.banking.account.model.BalanceOperationType;
import com.banking.account.repository.AccountRepository;
import com.banking.account.repository.ProcessedTransactionRepository;
import com.banking.account.security.InternalSecurityEvaluator;
import com.banking.transaction.grpc.CreateInitialTransactionResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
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
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccountServiceImplTest {

    @Mock
    private AccountRepository repository;

    @Mock
    private UserClient userClient;

    @Mock
    private TransactionGrpcClient transactionGrpcClient;

    @Mock
    private ProcessedTransactionRepository processedTransactionRepository;

    @Mock
    private InternalSecurityEvaluator internalSecurityEvaluator;

    @InjectMocks
    private AccountServiceImpl accountService;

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
    @DisplayName("Edge Case 1: Rejects account creation when initial deposit is below minimum required balance")
    void shouldRejectWhenDepositBelowMinimum() {
        // SAVING requires min $100.00
        AccountCreationRequest request = AccountCreationRequest.builder()
                .type(AccountType.SAVING)
                .balance(new BigDecimal("50.00")) // Below min $100
                .build();

        AccountException ex = assertThrows(AccountException.class, () -> accountService.createNewAccount(request));
        assertEquals("INSUFFICIENT_INITIAL_DEPOSIT", ex.getErrorCode());
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("Edge Case 2: Successfully creates account and activates after gRPC transaction confirms")
    void shouldCreateAccountSuccessfully() {
        AccountCreationRequest request = AccountCreationRequest.builder()
                .type(AccountType.SAVING)
                .balance(new BigDecimal("250.00"))
                .build();

        when(userClient.existsByUserId(userId)).thenReturn(true);
        when(repository.existsByAccountNo(any())).thenReturn(false);
        when(repository.save(any(Account.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(transactionGrpcClient.createInitialTransaction(any(Account.class)))
                .thenReturn(CompletableFuture.completedFuture(
                        CreateInitialTransactionResponse.newBuilder().setSuccess(true).build()
                ));

        Long accountNo = accountService.createNewAccount(request);

        assertNotNull(accountNo);
        assertTrue(accountNo >= 10_000_000_000_000L && accountNo <= 99_999_999_999_999L,
                "Account number must be strictly 14 digits: " + accountNo);
        verify(repository, times(2)).save(any(Account.class));
        verify(transactionGrpcClient).createInitialTransaction(any(Account.class));
    }

    @Test
    @DisplayName("Account Number Format: Always generates strict 14-digit numeric account numbers")
    void shouldAlwaysGenerateStrict14DigitAccountNumbers() {
        for (int i = 0; i < 100; i++) {
            Long accountNo = AccountServiceImpl.generateAccountNumber();
            assertNotNull(accountNo);
            assertTrue(accountNo >= 10_000_000_000_000L && accountNo <= 99_999_999_999_999L,
                    "Expected 14 digits but got: " + accountNo);
        }
    }

    @Test
    @DisplayName("IDOR Protection: Rejects customer reading another user's account details")
    void shouldRejectReadingAnotherUsersAccount() {
        Long otherAccountNo = 10_000_000_000_999L;
        Account otherAccount = Account.builder()
                .id(UUID.randomUUID())
                .accountNo(otherAccountNo)
                .userId(UUID.randomUUID())
                .accountType(AccountType.SAVING)
                .accountStatus(AccountStatus.ACTIVE)
                .balance(new BigDecimal("500.00"))
                .build();

        when(repository.findByAccountNo(otherAccountNo)).thenReturn(Optional.of(otherAccount));
        when(internalSecurityEvaluator.isInternalReadAllowed()).thenReturn(false);

        AccountException ex = assertThrows(AccountException.class,
                () -> accountService.fetchAccountDetail(otherAccountNo, 0, 20));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
    }

    @Test
    @DisplayName("Balance Reserve: Holds available funds and rejects over-limit reserves")
    void shouldReserveAndReleaseAvailableBalance() {
        Long accountNo = 10_000_000_000_001L;
        Account account = Account.builder()
                .id(UUID.randomUUID())
                .accountNo(accountNo)
                .userId(userId)
                .accountType(AccountType.SAVING)
                .accountStatus(AccountStatus.ACTIVE)
                .balance(new BigDecimal("1000.00"))
                .reservedBalance(BigDecimal.ZERO)
                .build();

        BalanceOperationRequest reserveReq = BalanceOperationRequest.builder()
                .transactionId(UUID.randomUUID())
                .sagaId(UUID.randomUUID())
                .amount(new BigDecimal("400.00"))
                .build();

        when(processedTransactionRepository.existsByTransactionIdAndSagaIdAndOperationType(any(), any(), any()))
                .thenReturn(false);
        when(repository.findByAccountNo(accountNo)).thenReturn(Optional.of(account));
        when(repository.save(any(Account.class))).thenAnswer(inv -> inv.getArgument(0));

        BalanceOperationResponse reserveResp = accountService.reserveBalance(accountNo, reserveReq);
        assertTrue(reserveResp.success());
        assertEquals(new BigDecimal("400.00"), account.getReservedBalance());
        assertEquals(new BigDecimal("600.00"), reserveResp.newBalance());

        BalanceOperationRequest overReserveReq = BalanceOperationRequest.builder()
                .transactionId(UUID.randomUUID())
                .sagaId(UUID.randomUUID())
                .amount(new BigDecimal("700.00"))
                .build();
        BalanceOperationResponse overResp = accountService.reserveBalance(accountNo, overReserveReq);
        assertEquals(false, overResp.success());
        assertEquals(new BigDecimal("400.00"), account.getReservedBalance());

        BalanceOperationRequest releaseReq = BalanceOperationRequest.builder()
                .transactionId(reserveReq.transactionId())
                .sagaId(reserveReq.sagaId())
                .amount(new BigDecimal("400.00"))
                .build();
        BalanceOperationResponse releaseResp = accountService.releaseBalance(accountNo, releaseReq);
        assertTrue(releaseResp.success());
        assertEquals(new BigDecimal("0.00"), account.getReservedBalance());
        assertEquals(new BigDecimal("1000.00"), releaseResp.newBalance());
    }
}
