package com.banking.notification.event;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Builder;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record NotificationEvent(

        @NotBlank(message = "Event ID is required")
        String eventId,

        UUID userId,

        @NotBlank(message = "Notification type is required")
        String type,

        @NotBlank(message = "Source is required")
        String source,

        @Email(message = "Recipient email must be valid")
        String email,

        Map<String, Object> data

) {

    public NotificationEvent {
        data = data != null ? Collections.unmodifiableMap(new LinkedHashMap<>(data)) : Map.of();
    }

    public static NotificationEvent of(
            final String eventId, final UUID userId, final String type, final String source,
            final String email, final Map<String, Object> data
    ) {
        return NotificationEvent.builder()
                .eventId(eventId)
                .userId(userId)
                .type(type)
                .source(source)
                .email(email)
                .data(data)
                .build();
    }
}
