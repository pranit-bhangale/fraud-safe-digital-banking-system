package com.banking.transaction.saga;

import com.banking.transaction.client.AccountClient;
import com.banking.transaction.dto.BalanceOperationRequest;
import com.banking.transaction.dto.BalanceOperationResponse;
import com.banking.transaction.dto.SagaContext;
import com.banking.transaction.exception.UpdateBalanceException;
import com.banking.transaction.model.TransactionType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * Step: Update balances after fraud approval in the Saga pipeline.
 * - CREDIT / DEPOSIT: credits the target account and returns the updated balance.
 * - DEBIT / WITHDRAWAL: debits the sender account and returns the updated balance.
 * - TRANSFER: debits sender, credits receiver, and runs compensating refund on failure.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UpdateBalance {

    private final AccountClient accountClient;

    public void reserve(SagaContext context) {
        log.info("[SagaStep:Reserve] [TxnId={}] [SagaId={}] [Account={}] [Amount={}] Reserving sender funds",
                context.referenceNo(), context.sagaId(), context.senderAccountNo(), context.amount());
        executeAccountOperation(context.senderAccountNo(), context, OperationKind.RESERVE, "reserve funds");
    }

    public void releaseQuietly(SagaContext context) {
        if (context == null || context.senderAccountNo() == null) {
            return;
        }
        try {
            log.info("[SagaStep:Release] [TxnId={}] [SagaId={}] [Account={}] [Amount={}] Releasing reserved funds",
                    context.referenceNo(), context.sagaId(), context.senderAccountNo(), context.amount());
            executeAccountOperation(context.senderAccountNo(), context, OperationKind.RELEASE, "release reserved funds");
        } catch (Exception ex) {
            log.error("[SagaStep:Release] [TxnId={}] Failed to release reserved funds for account {}: {}",
                    context.referenceNo(), context.senderAccountNo(), ex.getMessage());
        }
    }

    public BigDecimal execute(SagaContext context) {
        log.info("[SagaStep:UpdateBalance] [TxnId={}] [SagaId={}] [Type={}] [Amount={}] Executing balance operations",
                context.referenceNo(), context.sagaId(), context.transactionType(), context.amount());

        TransactionType type = context.transactionType() != null ? context.transactionType() : TransactionType.TRANSFER;
        BigDecimal balanceAfter = switch (type) {
            case CREDIT, DEPOSIT -> {
                Long targetAccount = context.receiverAccountNo() != null
                        ? context.receiverAccountNo()
                        : context.senderAccountNo();
                yield executeAccountOperation(targetAccount, context, OperationKind.CREDIT, "credit");
            }
            case DEBIT, WITHDRAWAL -> executeDebitWithRelease(context, "debit");
            case TRANSFER -> executeTransfer(context);
            case OPENING -> null;
        };

        log.info("[SagaStep:UpdateBalance] [TxnId={}] [SagaId={}] Balances successfully updated, balanceAfter={}",
                context.referenceNo(), context.sagaId(), balanceAfter);
        return balanceAfter;
    }

    private BigDecimal executeDebitWithRelease(SagaContext context, String actionLabel) {
        try {
            return executeAccountOperation(context.senderAccountNo(), context, OperationKind.DEBIT, actionLabel);
        } catch (RuntimeException ex) {
            releaseQuietly(context);
            throw ex;
        }
    }

    private BigDecimal executeTransfer(SagaContext context) {
        BigDecimal senderBalanceAfter = executeDebitWithRelease(context, "debit sender");
        if (context.receiverAccountNo() != null) {
            try {
                executeAccountOperation(context.receiverAccountNo(), context, OperationKind.CREDIT, "credit receiver");
            } catch (Exception ex) {
                log.error("[SagaStep:UpdateBalance] [TxnId={}] Receiver credit failed. Initiating compensating refund to sender {}: {}",
                        context.referenceNo(), context.senderAccountNo(), ex.getMessage());
                compensateDebit(context);
                throw new UpdateBalanceException("Receiver credit failed; sender balance has been refunded: " + ex.getMessage());
            }
        }
        return senderBalanceAfter;
    }

    private BigDecimal executeAccountOperation(Long accountNo, SagaContext context, OperationKind kind, String actionLabel) {
        BalanceOperationRequest request = BalanceOperationRequest.builder()
                .transactionId(context.transactionId())
                .sagaId(context.sagaId())
                .amount(context.amount())
                .build();

        BalanceOperationResponse response = switch (kind) {
            case RESERVE -> accountClient.reserveBalance(accountNo, request);
            case RELEASE -> accountClient.releaseBalance(accountNo, request);
            case DEBIT -> accountClient.debitBalance(accountNo, request);
            case CREDIT -> accountClient.creditBalance(accountNo, request);
        };

        if (response == null || !response.success()) {
            String reason = response != null && response.message() != null ? response.message() : "Unknown balance error";
            throw new UpdateBalanceException("Failed to " + actionLabel + ": " + reason);
        }

        log.info("[SagaStep:{}] [TxnId={}] [SagaId={}] [Account={}] Operation succeeded, newBalance={}",
                kind.name(), context.referenceNo(), context.sagaId(), accountNo, response.newBalance());
        return response.newBalance();
    }

    public void compensateDebit(SagaContext context) {
        log.warn("[SagaStep:Compensate] [TxnId={}] [SagaId={}] [Account={}] [Amount={}] Refunding sender balance",
                context.referenceNo(), context.sagaId(), context.senderAccountNo(), context.amount());
        try {
            executeAccountOperation(context.senderAccountNo(), context, OperationKind.CREDIT, "compensate sender debit");
        } catch (UpdateBalanceException ex) {
            log.error("[SagaStep:Compensate] CRITICAL SAGA FAILURE: Failed to refund sender {} for txnId={}: {}",
                    context.senderAccountNo(), context.referenceNo(), ex.getMessage());
            throw new UpdateBalanceException("Critical: " + ex.getMessage());
        }
    }

    private enum OperationKind {
        RESERVE, RELEASE, DEBIT, CREDIT
    }
}
