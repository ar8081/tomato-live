package com.tomato.order;

import com.tomato.order.OrderDtos.OrderPaymentSnapshot;
import java.util.Optional;
import java.util.UUID;

public interface OrderPaymentPort {

    Optional<OrderPaymentSnapshot> findPaymentSnapshotForUpdate(UUID orderId);

    void markPaymentStatus(UUID orderId, PaymentStatus status);
}
