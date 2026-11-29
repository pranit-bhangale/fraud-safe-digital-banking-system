package com.banking.helpdesk.guardrail.validator;

import com.banking.helpdesk.guardrail.model.GuardrailResult;
import com.banking.helpdesk.guardrail.model.ValidationPhase;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Output guardrail validator that automatically masks sensitive PII (credit card PANs, SSNs)
 * from LLM outputs and MCP tool responses to prevent accidental data exposure.
 */
@Component
public class PiiMaskingGuardrailValidator implements GuardrailValidator {

    private static final Pattern CARD_PATTERN = Pattern.compile("\\b(?:4[0-9]{12}(?:[0-9]{3})?|5[1-5][0-9]{14}|6(?:011|5[0-9]{2})[0-9]{12}|3[47][0-9]{13})\\b");
    private static final Pattern SSN_PATTERN = Pattern.compile("\\b(?!000|666|9\\d{2})\\d{3}-(?!00)\\d{2}-(?!0000)\\d{4}\\b");

    @Override
    public boolean supports(ValidationPhase phase) {
        return phase == ValidationPhase.OUTPUT;
    }

    @Override
    public GuardrailResult validate(String text, ValidationPhase phase) {
        if (text == null || text.isBlank()) return GuardrailResult.success(text);
        String maskedText = maskSensitivePii(text);
        return GuardrailResult.success(maskedText);
    }

    /**
     * Replaces 16-digit payment card numbers with masked values (e.g., 4111-****-****-1234).
     */
    public static String maskSensitivePii(String input) {
        if (input == null || input.isBlank()) return input;
        Matcher cardMatcher = CARD_PATTERN.matcher(input);
        StringBuilder sb = new StringBuilder();
        while (cardMatcher.find()) {
            String card = cardMatcher.group();
            String masked = card.substring(0, 4) + "-****-****-" + card.substring(card.length() - 4);
            cardMatcher.appendReplacement(sb, Matcher.quoteReplacement(masked));
        }
        cardMatcher.appendTail(sb);
        String result = sb.toString();
        Matcher ssnMatcher = SSN_PATTERN.matcher(result);
        sb = new StringBuilder();
        while (ssnMatcher.find()) {
            String ssn = ssnMatcher.group();
            String masked = "***-**-" + ssn.substring(ssn.length() - 4);
            ssnMatcher.appendReplacement(sb, Matcher.quoteReplacement(masked));
        }
        ssnMatcher.appendTail(sb);
        return sb.toString();
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE - 200;
    }
}
