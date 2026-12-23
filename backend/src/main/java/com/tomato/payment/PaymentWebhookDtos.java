package com.tomato.payment;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public final class PaymentWebhookDtos {

    private PaymentWebhookDtos() {
    }

    public record PaymentWebhookData(
            @JsonProperty("order_id") @NotNull UUID orderId,
            @NotNull @Min(0) Long amount) {
    }

    public record PaymentWebhookRequest(
            @NotBlank String id,
            @NotBlank String type,
            @NotNull @Valid PaymentWebhookData data) {
    }

    public record PaymentWebhookAck(boolean received, boolean duplicate) {
    }
}
