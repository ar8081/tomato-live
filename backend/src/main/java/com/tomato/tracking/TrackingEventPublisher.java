package com.tomato.tracking;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.location.LocationPort;
import com.tomato.location.LocationPort.RiderCoordinate;
import com.tomato.location.RiderLocationUpdatedEvent;
import com.tomato.order.OrderStatusChangedEvent;
import com.tomato.order.OrderTrackingPort;
import com.tomato.order.OrderTrackingPort.TrackingOrderSnapshot;
import com.tomato.tracking.TrackingDtos.LatLng;
import com.tomato.tracking.TrackingDtos.TrackingEvent;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class TrackingEventPublisher {

    public static final String CHANNEL_PREFIX = "order:events:";

    private final OrderTrackingPort orderTrackingPort;
    private final LocationPort locationPort;
    private final EtaCalculator etaCalculator;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public TrackingEventPublisher(
            OrderTrackingPort orderTrackingPort,
            LocationPort locationPort,
            EtaCalculator etaCalculator,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper) {
        this.orderTrackingPort = orderTrackingPort;
        this.locationPort = locationPort;
        this.etaCalculator = etaCalculator;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderStatusChanged(OrderStatusChangedEvent event) {
        Optional<TrackingOrderSnapshot> snapshotOpt = orderTrackingPort.findTrackingSnapshot(event.orderId());
        if (snapshotOpt.isEmpty()) {
            return;
        }
        TrackingOrderSnapshot order = snapshotOpt.get();
        LatLng riderLoc = null;
        Integer etaSeconds = null;
        if (order.assignedRiderId() != null) {
            Optional<RiderCoordinate> coordOpt = locationPort.getRiderLocation(order.assignedRiderId());
            if (coordOpt.isPresent()) {
                RiderCoordinate c = coordOpt.get();
                riderLoc = new LatLng(c.lat(), c.lng());
                etaSeconds = etaCalculator.computeEtaSeconds(
                        order.status(), c.lat(), c.lng(),
                        order.restaurantLat(), order.restaurantLng(),
                        order.deliveryLat(), order.deliveryLng());
            }
        }
        publish(order.id(), new TrackingEvent(
                "status_updated", order.id(), order.status().name(),
                order.assignedRiderId(), riderLoc, etaSeconds, event.timestamp()));
    }

    @EventListener
    public void onRiderLocationUpdated(RiderLocationUpdatedEvent event) {
        List<TrackingOrderSnapshot> activeOrders = orderTrackingPort.findActiveOrdersByRider(event.riderId());
        if (activeOrders.isEmpty()) {
            return;
        }
        LatLng riderLoc = new LatLng(event.lat(), event.lng());
        for (TrackingOrderSnapshot order : activeOrders) {
            Integer etaSeconds = etaCalculator.computeEtaSeconds(
                    order.status(), event.lat(), event.lng(),
                    order.restaurantLat(), order.restaurantLng(),
                    order.deliveryLat(), order.deliveryLng());
            publish(order.id(), new TrackingEvent(
                    "rider_location", order.id(), order.status().name(),
                    order.assignedRiderId(), riderLoc, etaSeconds, event.recordedAt()));
        }
    }

    public void publish(UUID orderId, TrackingEvent event) {
        try {
            String json = objectMapper.writeValueAsString(event);
            redisTemplate.convertAndSend(CHANNEL_PREFIX + orderId, json);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize tracking event", ex);
        }
    }
}
