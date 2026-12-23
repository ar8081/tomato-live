package com.tomato.order;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class OrderDtos {

    private OrderDtos() {
    }

    public record LatLng(
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") Double lat,
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") Double lng) {
    }

    public record OrderItem(
            @NotBlank String name,
            @NotNull @Min(1) Integer quantity,
            @JsonProperty("unit_price") @NotNull @Min(0) Long unitPrice) {
    }

    public record CreateOrderRequest(
            @JsonProperty("restaurant_id") @NotNull UUID restaurantId,
            @NotEmpty @Valid List<OrderItem> items,
            @JsonProperty("delivery_location") @NotNull @Valid LatLng deliveryLocation,
            @JsonProperty("restaurant_location") @Valid LatLng restaurantLocation) {
    }

    public record UpdateOrderStatusRequest(
            @NotNull OrderStatus status,
            @Size(max = 256) String reason) {
    }

    public record OrderResponse(
            UUID id,
            OrderStatus status,
            long total,
            @JsonProperty("payment_status") PaymentStatus paymentStatus,
            @JsonProperty("customer_id") UUID customerId,
            @JsonProperty("restaurant_id") UUID restaurantId,
            @JsonProperty("assigned_rider_id") UUID assignedRiderId,
            List<OrderItem> items,
            @JsonProperty("restaurant_location") LatLng restaurantLocation,
            @JsonProperty("delivery_location") LatLng deliveryLocation,
            @JsonProperty("created_at") Instant createdAt,
            @JsonProperty("updated_at") Instant updatedAt) {
    }

    public record OrderPaymentSnapshot(UUID orderId, long totalMinor, PaymentStatus paymentStatus) {
    }
}
