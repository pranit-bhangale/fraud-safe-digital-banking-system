package com.banking.account.service;

import com.banking.account.dto.AccountCreationRequest;
import com.banking.account.dto.AccountDetail;
import com.banking.account.dto.AccountStatusResponse;
import com.banking.account.dto.BalanceOperationRequest;
import com.banking.account.dto.BalanceOperationResponse;
import jakarta.validation.Valid;

public interface AccountService {

    Long createNewAccount(@Valid AccountCreationRequest request);

    AccountDetail fetchAccountDetail(Long accountNo, int page, int size);

    AccountStatusResponse fetchAccountStatus(Long accountNo);

    BalanceOperationResponse reserveBalance(Long accountNo, @Valid BalanceOperationRequest request);

    BalanceOperationResponse releaseBalance(Long accountNo, @Valid BalanceOperationRequest request);

    BalanceOperationResponse debitBalance(Long accountNo, @Valid BalanceOperationRequest request);

    BalanceOperationResponse creditBalance(Long accountNo, @Valid BalanceOperationRequest request);
}
