package com.banking.account.controller;

import com.banking.account.dto.AccountCreationRequest;
import com.banking.account.dto.AccountDetail;
import com.banking.account.dto.AccountStatusResponse;
import com.banking.account.dto.BalanceOperationRequest;
import com.banking.account.dto.BalanceOperationResponse;
import com.banking.account.service.AccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/accounts")
@RequiredArgsConstructor
@Validated
@Tag(name = "Account Management", description = "Endpoints for creating customer bank accounts, querying ledgers, and executing Saga balance locks/adjustments")
public class AccountController {

    private final AccountService accountService;

    @PostMapping(version = "v1")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'MANAGER', 'ADMIN')")
    @Operation(summary = "Create New Bank Account", description = "Creates a new SAVING, CURRENT, BUSINESS, SALARY, or FIXED_DEPOSIT bank account for a validated customer.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Account created successfully", content = @Content(schema = @Schema(example = "{\"success\":true,\"message\":\"Account Created Successfully.\",\"accountNo\":10000000000001}"))),
            @ApiResponse(responseCode = "400", description = "Initial balance below minimum required or invalid type", content = @Content),
            @ApiResponse(responseCode = "404", description = "User ID does not exist in User Service", content = @Content)
    })
    public ResponseEntity<Map<String, Object>> createNewAccount(@Valid @RequestBody AccountCreationRequest request) {
        Long accountNo = this.accountService.createNewAccount(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "success", true,
                "message", "Account Created Successfully.",
                "accountNo", accountNo
        ));
    }

    @GetMapping(value = "/{accountNo}", version = "v1")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'MANAGER', 'ADMIN')")
    @Operation(summary = "Get Account Details & Ledger", description = "Fetches account balance, status, owner demographic info, and paginated transaction ledger.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Account details found", content = @Content(schema = @Schema(implementation = AccountDetail.class))),
            @ApiResponse(responseCode = "404", description = "Account number not found", content = @Content)
    })
    public ResponseEntity<AccountDetail> getAccountDetail(
            @Parameter(description = "14-digit numeric account number (e.g. 10000000000001)", required = true)
            @PathVariable Long accountNo,
            @Parameter(description = "Page number (0-indexed)")
            @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size")
            @RequestParam(defaultValue = "20") int size
    ) {
        return ResponseEntity.ok(this.accountService.fetchAccountDetail(accountNo, page, size));
    }

    @GetMapping(value = "/{accountNo}/status", version = "v1")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER') or @internalSecurityEvaluator.isInternalRequest()")
    @Operation(summary = "Get Account Operational Status (Internal)", description = "Lightweight check returning account type and operational status without exposing customer demographics or balances.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Account status found", content = @Content(schema = @Schema(implementation = AccountStatusResponse.class))),
            @ApiResponse(responseCode = "404", description = "Account number not found", content = @Content)
    })
    public ResponseEntity<AccountStatusResponse> getAccountStatus(
            @Parameter(description = "14-digit numeric account number (e.g. 10000000000001)", required = true)
            @PathVariable Long accountNo
    ) {
        return ResponseEntity.ok(this.accountService.fetchAccountStatus(accountNo));
    }

    @PostMapping(value = "/{accountNo}/balance/reserve", version = "v1")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER') or @internalSecurityEvaluator.isInternalRequest()")
    @Operation(summary = "Reserve Balance (Saga Hold)", description = "Places a temporary hold on available account funds prior to fraud evaluation.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Reservation processed", content = @Content(schema = @Schema(implementation = BalanceOperationResponse.class)))
    })
    public ResponseEntity<BalanceOperationResponse> reserveBalance(
            @Parameter(description = "14-digit numeric account number", required = true)
            @PathVariable Long accountNo,
            @Valid @RequestBody BalanceOperationRequest request
    ) {
        return ResponseEntity.ok(this.accountService.reserveBalance(accountNo, request));
    }

    @PostMapping(value = "/{accountNo}/balance/release", version = "v1")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER') or @internalSecurityEvaluator.isInternalRequest()")
    @Operation(summary = "Release Reserved Balance (Saga Compensation)", description = "Releases held funds when a transaction is rejected, fails, or times out.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Reservation released", content = @Content(schema = @Schema(implementation = BalanceOperationResponse.class)))
    })
    public ResponseEntity<BalanceOperationResponse> releaseBalance(
            @Parameter(description = "14-digit numeric account number", required = true)
            @PathVariable Long accountNo,
            @Valid @RequestBody BalanceOperationRequest request
    ) {
        return ResponseEntity.ok(this.accountService.releaseBalance(accountNo, request));
    }

    @PostMapping(value = "/{accountNo}/balance/debit", version = "v1")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER') or @internalSecurityEvaluator.isInternalRequest()")
    @Operation(summary = "Debit Balance (Saga Forward)", description = "Deducts settled transaction amount from sender account ledger.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Account debited", content = @Content(schema = @Schema(implementation = BalanceOperationResponse.class)))
    })
    public ResponseEntity<BalanceOperationResponse> debitBalance(
            @Parameter(description = "14-digit numeric account number", required = true)
            @PathVariable Long accountNo,
            @Valid @RequestBody BalanceOperationRequest request
    ) {
        return ResponseEntity.ok(this.accountService.debitBalance(accountNo, request));
    }

    @PostMapping(value = "/{accountNo}/balance/credit", version = "v1")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER') or @internalSecurityEvaluator.isInternalRequest()")
    @Operation(summary = "Credit Balance (Saga Final / Refund)", description = "Credits incoming transaction amount to receiver account ledger.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Account credited", content = @Content(schema = @Schema(implementation = BalanceOperationResponse.class)))
    })
    public ResponseEntity<BalanceOperationResponse> creditBalance(
            @Parameter(description = "14-digit numeric account number", required = true)
            @PathVariable Long accountNo,
            @Valid @RequestBody BalanceOperationRequest request
    ) {
        return ResponseEntity.ok(this.accountService.creditBalance(accountNo, request));
    }
}
