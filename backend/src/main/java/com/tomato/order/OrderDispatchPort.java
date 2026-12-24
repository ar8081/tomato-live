package com.tomato.order;

import java.util.Optional;
import java.util.UUID;

public interface OrderDispatchPort {

    Optional<DispatchOrderSnapshot> findDispatchSnapshot(UUID orderId);

    record DispatchOrderSnapshot(
            UUID id,
            OrderStatus status,
            UUID assignedRiderId,
            double restaurantLat,
            double restaurantLng
    ) {
    }
}
