package com.tomato.order;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderTrackingPort {

    Optional<TrackingOrderSnapshot> findTrackingSnapshot(UUID orderId);

    List<TrackingOrderSnapshot> findActiveOrdersByRider(UUID riderId);

    record TrackingOrderSnapshot(
            UUID id,
            UUID customerId,
            UUID restaurantId,
            UUID assignedRiderId,
            OrderStatus status,
            double restaurantLat,
            double restaurantLng,
            double deliveryLat,
            double deliveryLng
    ) {
    }
}
