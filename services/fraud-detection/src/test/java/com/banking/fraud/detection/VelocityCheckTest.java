package com.banking.fraud.detection;

import com.banking.fraud.client.RedisLuaClient;
import com.banking.fraud.dto.RiskResult;
import com.banking.fraud.event.Event;
import com.banking.fraud.model.FraudStatus;
import com.banking.fraud.properties.FraudProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VelocityCheckTest {

    @Mock
    private RedisLuaClient luaClient;

    private VelocityCheck newCheck() {
        FraudProperties props = new FraudProperties(
                600_000L, 5, 60, new BigDecimal("100000"), 60,
                new FraudProperties.Weights(40, 40, 30, 30)
        );
        return new VelocityCheck(luaClient, props);
    }

    @Test
    void bypassesVelocityCheckForDepositAndCreditInflows() {
        VelocityCheck check = newCheck();
        Event.PaymentRequest deposit = Event.PaymentRequest.builder()
                .txnId("TXN-DEP-1")
                .senderAccountNo("10000000000001")
                .receiverAccountNo("N/A")
                .amount(new BigDecimal("500.00"))
                .accountType("SAVING")
                .transactionType("DEPOSIT")
                .build();

        RiskResult result = check.check(deposit);

        assertEquals(FraudStatus.SAFE, result.status());
        assertFalse(result.fraud());
        assertEquals(0, result.score());
        verifyNoInteractions(luaClient);
    }

    @Test
    @SuppressWarnings("unchecked")
    void avoidsNaLockCollisionForWithdrawals() {
        VelocityCheck check = newCheck();
        when(luaClient.executeForLongList(anyString(), anyList(), any(), any(), any(), any()))
                .thenReturn(List.of(0L, 0L, 0L));

        Event.PaymentRequest withdrawal = Event.PaymentRequest.builder()
                .txnId("TXN-WDR-99")
                .senderAccountNo("10000000000001")
                .receiverAccountNo("N/A")
                .amount(new BigDecimal("100.00"))
                .accountType("SAVING")
                .transactionType("WITHDRAWAL")
                .build();

        RiskResult result = check.check(withdrawal);

        assertEquals(FraudStatus.SAFE, result.status());
        ArgumentCaptor<List<String>> keysCaptor = ArgumentCaptor.forClass(List.class);
        verify(luaClient).executeForLongList(anyString(), keysCaptor.capture(), any(), any(), any(), any());
        List<String> keys = keysCaptor.getValue();
        assertEquals("fraud:lock:{10000000000001}:receiver:self:TXN-WDR-99", keys.get(1));
    }
}
