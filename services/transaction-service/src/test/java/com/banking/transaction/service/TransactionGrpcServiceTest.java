package com.banking.transaction.service;

import com.banking.transaction.entity.Transaction;
import com.banking.transaction.grpc.CreateInitialTransactionRequest;
import com.banking.transaction.grpc.CreateInitialTransactionResponse;
import com.banking.transaction.model.TransactionStatus;
import com.banking.transaction.model.TransactionType;
import com.banking.transaction.repository.TransactionRepository;
import com.google.protobuf.Timestamp;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransactionGrpcServiceTest {

    @Mock
    private TransactionRepository repository;

    @InjectMocks
    private TransactionGrpcService grpcService;

    @Test
    void allowsZeroOpeningBalanceForSalaryAccounts() {
        UUID userId = UUID.randomUUID();
        Long accountNo = 10_000_000_000_777L;
        Instant now = Instant.now();

        when(repository.findFirstByAccountNoAndType(accountNo, TransactionType.OPENING))
                .thenReturn(Optional.empty());
        when(repository.save(any(Transaction.class))).thenAnswer(inv -> inv.getArgument(0));

        CreateInitialTransactionRequest request = CreateInitialTransactionRequest.newBuilder()
                .setUserId(userId.toString())
                .setAccountNo(accountNo)
                .setAccountType("SALARY")
                .setBalance("0.00")
                .setDescription("Opening SALARY account")
                .setTransactionDate(Timestamp.newBuilder()
                        .setSeconds(now.getEpochSecond())
                        .setNanos(now.getNano())
                        .build())
                .build();

        final CreateInitialTransactionResponse[] holder = new CreateInitialTransactionResponse[1];
        grpcService.createInitialTransaction(request, new StreamObserver<>() {
            @Override
            public void onNext(CreateInitialTransactionResponse value) {
                holder[0] = value;
            }

            @Override
            public void onError(Throwable t) {
                throw new AssertionError("Did not expect gRPC error", t);
            }

            @Override
            public void onCompleted() {
            }
        });

        ArgumentCaptor<Transaction> savedCaptor = ArgumentCaptor.forClass(Transaction.class);
        verify(repository).save(savedCaptor.capture());
        Transaction saved = savedCaptor.getValue();
        assertEquals(TransactionType.OPENING, saved.getType());
        assertEquals(TransactionStatus.COMPLETED, saved.getStatus());
        assertEquals(new BigDecimal("0.00"), saved.getAmount());
        assertEquals(new BigDecimal("0.00"), saved.getBalanceAfter());
        assertTrue(holder[0].getSuccess());
    }
}
