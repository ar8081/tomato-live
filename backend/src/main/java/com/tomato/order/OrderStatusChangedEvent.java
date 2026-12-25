package com.tomato.order;

import java.time.Instant;
import java.util.UUID;

public record OrderStatusChangedEvent(UUID orderId, OrderStatus status, UUID assignedRiderId, Instant timestamp) {
}
