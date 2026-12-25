package com.tomato.support;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class SupportDtos {

    private SupportDtos() {
    }

    public record SupportAskRequest(
            @JsonProperty("order_id") UUID orderId,
            @NotBlank @Size(max = 500) String question
    ) {
    }

    public record SupportToolCall(
            String tool,
            Map<String, Object> output
    ) {
    }

    public record SupportAskResponse(
            String answer,
            @JsonProperty("order_id") UUID orderId,
            boolean grounded,
            @JsonProperty("delay_reason") DelayReason delayReason,
            @JsonProperty("tool_calls") List<SupportToolCall> toolCalls,
            String provider
    ) {
    }
}
