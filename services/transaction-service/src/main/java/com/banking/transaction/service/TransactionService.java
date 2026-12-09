package com.banking.transaction.service;

import com.banking.transaction.dto.TransactionRequest;
import com.banking.transaction.dto.TransactionResponse;

import java.util.UUID;

public interface TransactionService {

    default TransactionResponse createNewTransaction(TransactionRequest request) {
        return createNewTransaction(request, null);
    }

    TransactionResponse createNewTransaction(TransactionRequest request, String idempotencyKey);

    TransactionResponse getTransactionByReference(String referenceNo);

    TransactionResponse getTransactionById(UUID id);
}
