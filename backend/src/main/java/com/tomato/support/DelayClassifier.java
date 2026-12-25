package com.tomato.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.dispatch.DispatchHistoryPort;
import com.tomato.location.LocationPort;
import com.tomato.location.LocationPort.RiderCoordinate;
import com.tomato.order.OrderStatus;
import com.tomato.order.OrderSupportPort.SupportOrderSnapshot;
import com.tomato.order.PaymentStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class DelayClassifier {

    private static final double EARTH_RADIUS_KM = 6371.0;

    private final DispatchHistoryPort dispatchHistoryPort;
    private final LocationPort locationPort;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final long prepDelayMinutes;
    private final double distanceDelayKm;

    public DelayClassifier(
            DispatchHistoryPort dispatchHistoryPort,
            LocationPort locationPort,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            Clock clock,
            @Value("${tomato.support.prep-delay-minutes:15}") long prepDelayMinutes,
            @Value("${tomato.support.distance-delay-km:3.0}") double distanceDelayKm) {
        this.dispatchHistoryPort = dispatchHistoryPort;
        this.locationPort = locationPort;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.prepDelayMinutes = prepDelayMinutes;
        this.distanceDelayKm = distanceDelayKm;
    }

    public DelayAnalysis classifyAndPersist(SupportOrderSnapshot order) {
        Instant now = Instant.now(clock);
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("status", order.status().name());
        evidence.put("payment_status", order.paymentStatus().name());

        DelayReason reason = evaluate(order, now, evidence);

        String evidenceJson;
        try {
            evidenceJson = objectMapper.writeValueAsString(evidence);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize delay evidence", ex);
        }
        jdbcTemplate.update(
                "INSERT INTO delay_classifications (order_id, delay_reason, evidence_json, created_at) "
                        + "VALUES (?, ?, ?::jsonb, now())",
                order.id(), reason.name(), evidenceJson);

        return new DelayAnalysis(reason, evidence);
    }

    private DelayReason evaluate(SupportOrderSnapshot order, Instant now, Map<String, Object> evidence) {
        if (order.status() == OrderStatus.DELIVERED || order.status() == OrderStatus.CANCELLED) {
            return DelayReason.NONE;
        }
        if (order.status() == OrderStatus.PLACED && order.paymentStatus() != PaymentStatus.SUCCEEDED) {
            return DelayReason.PAYMENT_PENDING;
        }
        if (order.status() == OrderStatus.ACCEPTED) {
            long elapsedMinutes = Math.max(0L, Duration.between(order.updatedAt(), now).toMinutes());
            evidence.put("accepted_elapsed_minutes", elapsedMinutes);
            evidence.put("prep_threshold_minutes", prepDelayMinutes);
            if (elapsedMinutes >= prepDelayMinutes) {
                return DelayReason.RESTAURANT_PREP_DELAY;
            }
            return DelayReason.NONE;
        }
        if (order.status() == OrderStatus.READY && order.assignedRiderId() == null) {
            int expiredOffers = dispatchHistoryPort.countExpiredOffers(order.id());
            int totalOffers = dispatchHistoryPort.countTotalOffers(order.id());
            evidence.put("expired_offers", expiredOffers);
            evidence.put("total_offers", totalOffers);
            return expiredOffers > 0 ? DelayReason.DISPATCH_TIMEOUT_RETRY : DelayReason.NO_RIDER_AVAILABLE;
        }
        if ((order.status() == OrderStatus.READY || order.status() == OrderStatus.PICKED_UP)
                && order.assignedRiderId() != null) {
            boolean online = locationPort.isRiderOnline(order.assignedRiderId());
            evidence.put("rider_online", online);
            if (!online) {
                return DelayReason.RIDER_OFFLINE;
            }
            Optional<RiderCoordinate> coordOpt = locationPort.getRiderLocation(order.assignedRiderId());
            if (coordOpt.isPresent()) {
                RiderCoordinate c = coordOpt.get();
                double remainingKm = order.status() == OrderStatus.PICKED_UP
                        ? haversineKm(c.lat(), c.lng(), order.deliveryLat(), order.deliveryLng())
                        : haversineKm(c.lat(), c.lng(), order.restaurantLat(), order.restaurantLng())
                        + haversineKm(order.restaurantLat(), order.restaurantLng(), order.deliveryLat(), order.deliveryLng());
                evidence.put("remaining_distance_km", Math.round(remainingKm * 100.0) / 100.0);
                if (remainingKm > distanceDelayKm) {
                    return DelayReason.TRAFFIC_OR_DISTANCE;
                }
            }
        }
        return DelayReason.NONE;
    }

    private static double haversineKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return EARTH_RADIUS_KM * c;
    }

    public record DelayAnalysis(DelayReason reason, Map<String, Object> evidence) {
    }
}
