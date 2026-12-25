package com.tomato.order;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.common.ApiException;
import com.tomato.common.ErrorCode;
import com.tomato.identity.ActorPort;
import com.tomato.identity.ActorRole;
import com.tomato.identity.ActorSummary;
import com.tomato.identity.CurrentActor;
import com.tomato.order.OrderDtos.CreateOrderRequest;
import com.tomato.order.OrderDtos.LatLng;
import com.tomato.order.OrderDtos.OrderItem;
import com.tomato.order.OrderDtos.OrderPaymentSnapshot;
import com.tomato.order.OrderDtos.OrderResponse;
import com.tomato.order.OrderDtos.UpdateOrderStatusRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class OrderService implements OrderPaymentPort, OrderDispatchPort, OrderTrackingPort, OrderSupportPort {

    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository historyRepository;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final OrderStateMachine stateMachine;
    private final DispatchStreamPublisher dispatchStreamPublisher;
    private final ActorPort actorPort;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;
    private final TransactionTemplate txTemplate;

    public OrderService(
            OrderRepository orderRepository,
            OrderStatusHistoryRepository historyRepository,
            IdempotencyKeyRepository idempotencyKeyRepository,
            OrderStateMachine stateMachine,
            DispatchStreamPublisher dispatchStreamPublisher,
            ActorPort actorPort,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            ApplicationEventPublisher eventPublisher,
            Clock clock,
            PlatformTransactionManager txManager) {
        this.orderRepository = orderRepository;
        this.historyRepository = historyRepository;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.stateMachine = stateMachine;
        this.dispatchStreamPublisher = dispatchStreamPublisher;
        this.actorPort = actorPort;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
        this.txTemplate = new TransactionTemplate(txManager);
    }

    public CreateResult createOrder(String idempotencyKey, CreateOrderRequest request) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                    "Idempotency-Key header is required");
        }
        CurrentActor caller = actorPort.currentActor();
        if (caller.role() != ActorRole.CUSTOMER && caller.role() != ActorRole.ADMIN) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN,
                    "Only customers can place orders");
        }

        String requestHash = hashRequest(request);
        try {
            return txTemplate.execute(status -> createOrReplay(caller.id(), idempotencyKey, requestHash, request));
        } catch (DataIntegrityViolationException race) {
            // Concurrent retry won the UNIQUE(customer_id, idempotency_key) race — re-read cleanly.
            return txTemplate.execute(status -> replayExistingOrConflict(caller.id(), idempotencyKey, requestHash));
        }
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrder(UUID orderId) {
        CurrentActor caller = actorPort.currentActor();
        OrderEntity order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Order not found"));

        boolean allowed = caller.role() == ActorRole.ADMIN
                || order.getCustomerId().equals(caller.id())
                || order.getRestaurantId().equals(caller.id())
                || (order.getAssignedRiderId() != null && order.getAssignedRiderId().equals(caller.id()));
        if (!allowed) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "Access denied");
        }
        return toResponse(order);
    }

    @Transactional
    public OrderResponse updateStatus(UUID orderId, UpdateOrderStatusRequest request) {
        CurrentActor caller = actorPort.currentActor();
        OrderEntity order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Order not found"));

        OrderStatus previous = order.getStatus();
        OrderStatus target = request.status();
        stateMachine.validateTransition(order, target, caller);

        Instant now = Instant.now(clock);
        UUID assignedRider = order.getAssignedRiderId();
        order.transitionTo(target, now);

        if (target == OrderStatus.DELIVERED && assignedRider != null) {
            actorPort.decrementActiveOrderCount(assignedRider);
        } else if (target == OrderStatus.CANCELLED && assignedRider != null) {
            jdbcTemplate.update(
                    "UPDATE dispatch_offers SET status = 'CANCELLED', responded_at = now() "
                            + "WHERE order_id = ? AND status IN ('PENDING', 'ACCEPTED')",
                    orderId);
            order.clearAssignedRider(now);
            actorPort.decrementActiveOrderCount(assignedRider);
        }

        orderRepository.save(order);
        historyRepository.save(new OrderStatusHistoryEntity(
                orderId, previous.name(), target.name(), caller.id(), request.reason(), now));

        if (target == OrderStatus.READY) {
            dispatchStreamPublisher.publishReadyAfterCommit(orderId, 1);
        }
        eventPublisher.publishEvent(new OrderStatusChangedEvent(orderId, target, order.getAssignedRiderId(), now));
        return toResponse(order);
    }

    @Override
    public Optional<OrderPaymentSnapshot> findPaymentSnapshotForUpdate(UUID orderId) {
        return orderRepository.findByIdForUpdate(orderId)
                .map(o -> new OrderPaymentSnapshot(o.getId(), o.getTotalMinor(), o.getPaymentStatus()));
    }

    @Override
    public void markPaymentStatus(UUID orderId, PaymentStatus status) {
        OrderEntity order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Order not found"));
        order.updatePaymentStatus(status, Instant.now(clock));
        orderRepository.save(order);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<DispatchOrderSnapshot> findDispatchSnapshot(UUID orderId) {
        return orderRepository.findById(orderId)
                .map(o -> new DispatchOrderSnapshot(
                        o.getId(), o.getStatus(), o.getAssignedRiderId(),
                        o.getRestaurantLat(), o.getRestaurantLng()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TrackingOrderSnapshot> findTrackingSnapshot(UUID orderId) {
        return orderRepository.findById(orderId)
                .map(o -> new TrackingOrderSnapshot(
                        o.getId(), o.getCustomerId(), o.getRestaurantId(), o.getAssignedRiderId(),
                        o.getStatus(), o.getRestaurantLat(), o.getRestaurantLng(),
                        o.getDeliveryLat(), o.getDeliveryLng()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<TrackingOrderSnapshot> findActiveOrdersByRider(UUID riderId) {
        return jdbcTemplate.query(
                "SELECT id, customer_id, restaurant_id, assigned_rider_id, status, "
                        + "restaurant_lat, restaurant_lng, delivery_lat, delivery_lng "
                        + "FROM orders WHERE assigned_rider_id = ? AND status IN ('READY', 'PICKED_UP')",
                (rs, rowNum) -> new TrackingOrderSnapshot(
                        rs.getObject("id", UUID.class),
                        rs.getObject("customer_id", UUID.class),
                        rs.getObject("restaurant_id", UUID.class),
                        rs.getObject("assigned_rider_id", UUID.class),
                        OrderStatus.valueOf(rs.getString("status")),
                        rs.getDouble("restaurant_lat"),
                        rs.getDouble("restaurant_lng"),
                        rs.getDouble("delivery_lat"),
                        rs.getDouble("delivery_lng")),
                riderId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SupportOrderSnapshot> findSupportSnapshot(UUID orderId) {
        return orderRepository.findById(orderId)
                .map(o -> new SupportOrderSnapshot(
                        o.getId(), o.getCustomerId(), o.getRestaurantId(), o.getAssignedRiderId(),
                        o.getStatus(), o.getPaymentStatus(), o.getTotalMinor(),
                        o.getRestaurantLat(), o.getRestaurantLng(),
                        o.getDeliveryLat(), o.getDeliveryLng(),
                        o.getCreatedAt(), o.getUpdatedAt(),
                        o.getReadyAt(), o.getPickedUpAt(), o.getDeliveredAt()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<OrderTimelineEntry> findOrderTimeline(UUID orderId) {
        return historyRepository.findByOrderIdOrderByCreatedAtAsc(orderId).stream()
                .map(h -> new OrderTimelineEntry(
                        h.getFromStatus(), h.getToStatus(), h.getReason(), h.getCreatedAt()))
                .toList();
    }

    private CreateResult createOrReplay(
            UUID customerId, String idempotencyKey, String requestHash, CreateOrderRequest request) {
        Optional<IdempotencyKeyEntity> existing =
                idempotencyKeyRepository.findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey);
        if (existing.isPresent()) {
            return verifyHashAndLoad(existing.get(), requestHash);
        }

        ActorSummary restaurant = actorPort.findActor(request.restaurantId())
                .filter(a -> a.role() == ActorRole.RESTAURANT)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Restaurant not found"));

        double restLat = request.restaurantLocation() != null
                ? request.restaurantLocation().lat()
                : (restaurant.homeLat() != null ? restaurant.homeLat() : 0.0);
        double restLng = request.restaurantLocation() != null
                ? request.restaurantLocation().lng()
                : (restaurant.homeLng() != null ? restaurant.homeLng() : 0.0);

        long totalMinor = calculateTotalMinor(request.items());
        String itemsJson = serializeItems(request.items());
        Instant now = Instant.now(clock);
        UUID orderId = UUID.randomUUID();

        OrderEntity order = new OrderEntity(
                orderId, customerId, restaurant.id(), totalMinor, itemsJson,
                restLat, restLng, request.deliveryLocation().lat(), request.deliveryLocation().lng(), now);
        orderRepository.save(order);
        historyRepository.save(new OrderStatusHistoryEntity(
                orderId, null, OrderStatus.PLACED.name(), customerId, "Order placed", now));
        // Initial PENDING payment row created atomically; payment module owns webhook mutations.
        jdbcTemplate.update(
                "INSERT INTO payments (id, order_id, amount_minor, status, updated_at) VALUES (?, ?, ?, 'PENDING', now())",
                UUID.randomUUID(), orderId, totalMinor);
        idempotencyKeyRepository.saveAndFlush(new IdempotencyKeyEntity(
                customerId, idempotencyKey, requestHash, orderId, now));

        return new CreateResult(toResponse(order), true);
    }

    private CreateResult replayExistingOrConflict(UUID customerId, String idempotencyKey, String requestHash) {
        IdempotencyKeyEntity existing = idempotencyKeyRepository
                .findByCustomerIdAndIdempotencyKey(customerId, idempotencyKey)
                .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR,
                        "Idempotency lookup failed after conflict"));
        return verifyHashAndLoad(existing, requestHash);
    }

    private CreateResult verifyHashAndLoad(IdempotencyKeyEntity record, String requestHash) {
        if (!record.getRequestHash().equals(requestHash)) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCode.IDEMPOTENCY_CONFLICT,
                    "Idempotency-Key was already used with a different request payload");
        }
        OrderEntity original = orderRepository.findById(record.getOrderId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Order not found"));
        return new CreateResult(toResponse(original), false);
    }

    private long calculateTotalMinor(List<OrderItem> items) {
        long total = 0L;
        for (OrderItem item : items) {
            long line = Math.multiplyExact(item.unitPrice(), item.quantity().longValue());
            total = Math.addExact(total, line);
        }
        return total;
    }

    private String hashRequest(CreateOrderRequest request) {
        try {
            byte[] canonical = objectMapper.writeValueAsBytes(request);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical);
            return HexFormat.of().formatHex(digest);
        } catch (JsonProcessingException | NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Failed to hash order request", ex);
        }
    }

    private String serializeItems(List<OrderItem> items) {
        try {
            return objectMapper.writeValueAsString(items);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize order items", ex);
        }
    }

    private List<OrderItem> deserializeItems(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize order items", ex);
        }
    }

    private OrderResponse toResponse(OrderEntity order) {
        return new OrderResponse(
                order.getId(),
                order.getStatus(),
                order.getTotalMinor(),
                order.getPaymentStatus(),
                order.getCustomerId(),
                order.getRestaurantId(),
                order.getAssignedRiderId(),
                deserializeItems(order.getItemsJson()),
                new LatLng(order.getRestaurantLat(), order.getRestaurantLng()),
                new LatLng(order.getDeliveryLat(), order.getDeliveryLng()),
                order.getCreatedAt(),
                order.getUpdatedAt());
    }

    public record CreateResult(OrderResponse order, boolean created) {
    }
}
