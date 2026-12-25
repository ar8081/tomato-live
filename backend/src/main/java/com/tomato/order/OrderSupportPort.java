package com.tomato.order;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderSupportPort {

    Optional<SupportOrderSnapshot> findSupportSnapshot(UUID orderId);

    List<OrderTimelineEntry> findOrderTimeline(UUID orderId);

    record SupportOrderSnapshot(
            UUID id,
            UUID customerId,
            UUID restaurantId,
            UUID assignedRiderId,
            OrderStatus status,
            PaymentStatus paymentStatus,
            long totalMinor,
            double restaurantLat,
            double restaurantLng,
            double deliveryLat,
            double deliveryLng,
            Instant createdAt,
            Instant updatedAt,
            Instant readyAt,
            Instant pickedUpAt,
            Instant deliveredAt
    ) {
    }

    record OrderTimelineEntry(String fromStatus, String toStatus, String reason, Instant createdAt) {
    }
}
