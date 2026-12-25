package com.tomato.dispatch;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.common.ApiException;
import com.tomato.common.ErrorCode;
import com.tomato.dispatch.DispatchDtos.AcceptOfferResponse;
import com.tomato.dispatch.DispatchDtos.OfferSummary;
import com.tomato.dispatch.DispatchDtos.RiderOffersResponse;
import com.tomato.dispatch.DispatchDtos.TrackingEventPayload;
import com.tomato.identity.ActorPort;
import com.tomato.identity.ActorRole;
import com.tomato.identity.CurrentActor;
import com.tomato.location.LocationPort;
import com.tomato.location.LocationPort.NearbyRider;
import com.tomato.order.OrderDispatchPort;
import com.tomato.order.OrderDispatchPort.DispatchOrderSnapshot;
import com.tomato.order.OrderStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class DispatchService implements DispatchHistoryPort {

    public static final String DISPATCH_STREAM = "stream:dispatch";
    public static final String ORDER_EVENTS_CHANNEL_PREFIX = "order:events:";

    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);

    private final JdbcTemplate jdbcTemplate;
    private final StringRedisTemplate redisTemplate;
    private final ActorPort actorPort;
    private final OrderDispatchPort orderDispatchPort;
    private final LocationPort locationPort;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final int offerTimeoutSeconds;
    private final List<Double> searchRadiiKm;

    public DispatchService(
            JdbcTemplate jdbcTemplate,
            StringRedisTemplate redisTemplate,
            ActorPort actorPort,
            OrderDispatchPort orderDispatchPort,
            LocationPort locationPort,
            ObjectMapper objectMapper,
            Clock clock,
            @Value("${tomato.dispatch.offer-timeout-seconds:30}") int offerTimeoutSeconds,
            @Value("${tomato.dispatch.search-radii-km:3,6,10}") String searchRadiiCsv) {
        this.jdbcTemplate = jdbcTemplate;
        this.redisTemplate = redisTemplate;
        this.actorPort = actorPort;
        this.orderDispatchPort = orderDispatchPort;
        this.locationPort = locationPort;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.offerTimeoutSeconds = offerTimeoutSeconds;
        this.searchRadiiKm = Arrays.stream(searchRadiiCsv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(Double::parseDouble)
                .toList();
    }

    @Transactional(readOnly = true)
    public RiderOffersResponse listActiveOffers(UUID riderId) {
        authorizeRiderOrAdmin(riderId);
        // Filter with PostgreSQL clock now() so expired offers never leak before the sweeper ticks.
        List<OfferSummary> offers = jdbcTemplate.query(
                "SELECT id, order_id FROM dispatch_offers "
                        + "WHERE rider_id = ? AND status = 'PENDING' AND expires_at > now() "
                        + "ORDER BY created_at ASC",
                (rs, rowNum) -> new OfferSummary(
                        rs.getObject("id", UUID.class),
                        rs.getObject("order_id", UUID.class)),
                riderId);
        return new RiderOffersResponse(offers);
    }

    @Transactional
    public AcceptOfferResponse acceptOffer(UUID riderId, UUID offerId) {
        authorizeRiderOrAdmin(riderId);

        // Deterministic lock order: dispatch_offers -> orders -> actors (prevents deadlocks).
        List<LockedOffer> lockedOffers = jdbcTemplate.query(
                "SELECT id, order_id, rider_id, status, (expires_at > now()) AS is_fresh "
                        + "FROM dispatch_offers WHERE id = ? FOR UPDATE",
                (rs, rowNum) -> new LockedOffer(
                        rs.getObject("id", UUID.class),
                        rs.getObject("order_id", UUID.class),
                        rs.getObject("rider_id", UUID.class),
                        rs.getString("status"),
                        rs.getBoolean("is_fresh")),
                offerId);
        if (lockedOffers.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Offer not found");
        }
        LockedOffer offer = lockedOffers.get(0);
        if (!offer.riderId().equals(riderId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "Offer belongs to another rider");
        }
        if (!"PENDING".equals(offer.status())) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.OFFER_NOT_PENDING, "Offer is no longer pending");
        }
        if (!offer.isFresh()) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.OFFER_EXPIRED, "Offer has expired");
        }

        List<LockedOrder> lockedOrders = jdbcTemplate.query(
                "SELECT id, status, assigned_rider_id FROM orders WHERE id = ? FOR UPDATE",
                (rs, rowNum) -> new LockedOrder(
                        rs.getObject("id", UUID.class),
                        rs.getString("status"),
                        rs.getObject("assigned_rider_id", UUID.class)),
                offer.orderId());
        if (lockedOrders.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Order not found");
        }
        LockedOrder order = lockedOrders.get(0);
        if (!OrderStatus.READY.name().equals(order.status())) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.INVALID_STATE_TRANSITION,
                    "Order is no longer READY for assignment");
        }
        if (order.assignedRiderId() != null) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.ORDER_ALREADY_ASSIGNED,
                    "Order is already assigned to another rider");
        }

        List<LockedRider> lockedRiders = jdbcTemplate.query(
                "SELECT id, capacity, active_order_count FROM actors WHERE id = ? FOR UPDATE",
                (rs, rowNum) -> new LockedRider(
                        rs.getObject("id", UUID.class),
                        rs.getInt("capacity"),
                        rs.getInt("active_order_count")),
                riderId);
        if (lockedRiders.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Rider not found");
        }
        LockedRider rider = lockedRiders.get(0);
        if (rider.activeOrderCount() >= rider.capacity()) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.CAPACITY_EXCEEDED,
                    "Rider has reached maximum active order capacity");
        }

        try {
            jdbcTemplate.update(
                    "UPDATE dispatch_offers SET status = 'ACCEPTED', responded_at = now() WHERE id = ?",
                    offerId);
        } catch (DuplicateKeyException ex) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.ORDER_ALREADY_ASSIGNED,
                    "Order is already assigned to another rider");
        }
        jdbcTemplate.update(
                "UPDATE orders SET assigned_rider_id = ?, updated_at = now() WHERE id = ?",
                riderId, order.id());
        jdbcTemplate.update(
                "UPDATE actors SET active_order_count = active_order_count + 1 WHERE id = ?",
                riderId);

        publishRiderAssignedAfterCommit(order.id(), riderId, order.status());
        return new AcceptOfferResponse(offerId, order.id(), riderId, "ACCEPTED");
    }

    public boolean tryCreateOffer(UUID orderId, int attempt) {
        Optional<DispatchOrderSnapshot> snapshotOpt = orderDispatchPort.findDispatchSnapshot(orderId);
        if (snapshotOpt.isEmpty()) {
            return false;
        }
        DispatchOrderSnapshot order = snapshotOpt.get();
        if (order.status() != OrderStatus.READY || order.assignedRiderId() != null) {
            return false;
        }

        Set<UUID> alreadyOffered = new HashSet<>(jdbcTemplate.query(
                "SELECT rider_id FROM dispatch_offers WHERE order_id = ?",
                (rs, rowNum) -> rs.getObject("rider_id", UUID.class),
                orderId));

        UUID chosenRiderId = findBestAvailableRider(order, alreadyOffered);
        if (chosenRiderId == null) {
            log.debug("No free online rider available for order {}", orderId);
            return false;
        }

        try {
            jdbcTemplate.update(
                    "INSERT INTO dispatch_offers "
                            + "(id, order_id, rider_id, status, attempt_number, expires_at, created_at) "
                            + "VALUES (?, ?, ?, 'PENDING', ?, now() + make_interval(secs => ?), now())",
                    UUID.randomUUID(), orderId, chosenRiderId, attempt, offerTimeoutSeconds);
            return true;
        } catch (DuplicateKeyException ex) {
            // Parallel worker already created the single active PENDING offer (uq_dispatch_one_pending_per_order).
            return false;
        }
    }

    @Transactional
    public int sweepExpiredOffers() {
        List<ExpiredOffer> expired = jdbcTemplate.query(
                "UPDATE dispatch_offers SET status = 'EXPIRED', responded_at = now() "
                        + "WHERE status = 'PENDING' AND expires_at <= now() "
                        + "RETURNING order_id, attempt_number",
                (rs, rowNum) -> new ExpiredOffer(
                        rs.getObject("order_id", UUID.class),
                        rs.getInt("attempt_number")));
        if (expired.isEmpty()) {
            return 0;
        }

        for (ExpiredOffer offer : expired) {
            Optional<DispatchOrderSnapshot> snapshotOpt = orderDispatchPort.findDispatchSnapshot(offer.orderId());
            if (snapshotOpt.isPresent()
                    && snapshotOpt.get().status() == OrderStatus.READY
                    && snapshotOpt.get().assignedRiderId() == null) {
                enqueueDispatchAfterCommit(offer.orderId(), offer.attemptNumber() + 1);
            }
        }
        return expired.size();
    }

    @Override
    @Transactional(readOnly = true)
    public int countExpiredOffers(UUID orderId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM dispatch_offers WHERE order_id = ? AND status = 'EXPIRED'",
                Integer.class, orderId);
        return count != null ? count : 0;
    }

    @Override
    @Transactional(readOnly = true)
    public int countTotalOffers(UUID orderId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM dispatch_offers WHERE order_id = ?",
                Integer.class, orderId);
        return count != null ? count : 0;
    }

    private UUID findBestAvailableRider(DispatchOrderSnapshot order, Set<UUID> alreadyOffered) {
        for (double radiusKm : searchRadiiKm) {
            List<NearbyRider> candidates = locationPort.findNearestOnlineRiders(
                    order.restaurantLat(), order.restaurantLng(), radiusKm, 50);
            List<UUID> filtered = candidates.stream()
                    .map(NearbyRider::riderId)
                    .filter(id -> !alreadyOffered.contains(id))
                    .toList();
            if (filtered.isEmpty()) {
                continue;
            }
            Set<UUID> available = new HashSet<>(actorPort.findAvailableRiderIds(filtered));
            for (UUID candidateId : filtered) {
                if (available.contains(candidateId)) {
                    return candidateId;
                }
            }
        }
        return null;
    }

    private void authorizeRiderOrAdmin(UUID riderId) {
        CurrentActor caller = actorPort.currentActor();
        boolean isOwnerRider = caller.role() == ActorRole.RIDER && caller.id().equals(riderId);
        if (!isOwnerRider && caller.role() != ActorRole.ADMIN) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN,
                    "Only the owning rider or an admin can access these offers");
        }
    }

    private void publishRiderAssignedAfterCommit(UUID orderId, UUID riderId, String status) {
        TrackingEventPayload payload = new TrackingEventPayload(
                "rider_assigned", orderId, status, riderId, Instant.now(clock));
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize rider_assigned event", ex);
        }
        runAfterCommit(() -> redisTemplate.convertAndSend(ORDER_EVENTS_CHANNEL_PREFIX + orderId, json));
    }

    private void enqueueDispatchAfterCommit(UUID orderId, int attempt) {
        runAfterCommit(() -> redisTemplate.opsForStream().add(
                StreamRecords.string(Map.of(
                                "orderId", orderId.toString(),
                                "attempt", String.valueOf(attempt)))
                        .withStreamKey(DISPATCH_STREAM)));
    }

    private static void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private record LockedOffer(UUID id, UUID orderId, UUID riderId, String status, boolean isFresh) {
    }

    private record LockedOrder(UUID id, String status, UUID assignedRiderId) {
    }

    private record LockedRider(UUID id, int capacity, int activeOrderCount) {
    }

    private record ExpiredOffer(UUID orderId, int attemptNumber) {
    }
}
