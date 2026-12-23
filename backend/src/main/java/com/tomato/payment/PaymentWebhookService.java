package com.tomato.payment;

import com.tomato.common.ApiException;
import com.tomato.common.ErrorCode;
import com.tomato.order.OrderDtos.OrderPaymentSnapshot;
import com.tomato.order.OrderPaymentPort;
import com.tomato.order.PaymentStatus;
import com.tomato.payment.PaymentWebhookDtos.PaymentWebhookAck;
import com.tomato.payment.PaymentWebhookDtos.PaymentWebhookRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentWebhookService {

    private final OrderPaymentPort orderPaymentPort;
    private final JdbcTemplate jdbcTemplate;

    public PaymentWebhookService(OrderPaymentPort orderPaymentPort, JdbcTemplate jdbcTemplate) {
        this.orderPaymentPort = orderPaymentPort;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public PaymentWebhookAck processEvent(PaymentWebhookRequest event) {
        UUID orderId = event.data().orderId();
        OrderPaymentSnapshot snapshot = orderPaymentPort.findPaymentSnapshotForUpdate(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Order not found"));

        // Deduplicate by webhook event ID before mutating payment state.
        int inserted = jdbcTemplate.update(
                "INSERT INTO payment_webhook_events (event_id, event_type, order_id, processed_at) "
                        + "VALUES (?, ?, ?, now()) ON CONFLICT (event_id) DO NOTHING",
                event.id(), event.type(), orderId);
        if (inserted == 0) {
            return new PaymentWebhookAck(true, true);
        }

        if ("payment.succeeded".equals(event.type())) {
            if (event.data().amount() != snapshot.totalMinor()) {
                // Throw so transaction rolls back the dedup row and leaves payment PENDING.
                throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                        "Payment amount does not match order total");
            }
            jdbcTemplate.update(
                    "UPDATE payments SET status = 'SUCCEEDED', provider_event_id = ?, updated_at = now() "
                            + "WHERE order_id = ?",
                    event.id(), orderId);
            orderPaymentPort.markPaymentStatus(orderId, PaymentStatus.SUCCEEDED);
        } else if ("payment.failed".equals(event.type())) {
            jdbcTemplate.update(
                    "UPDATE payments SET status = 'FAILED', provider_event_id = ?, updated_at = now() "
                            + "WHERE order_id = ?",
                    event.id(), orderId);
            orderPaymentPort.markPaymentStatus(orderId, PaymentStatus.FAILED);
        } else {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                    "Unsupported payment webhook event type: " + event.type());
        }

        return new PaymentWebhookAck(true, false);
    }
}
