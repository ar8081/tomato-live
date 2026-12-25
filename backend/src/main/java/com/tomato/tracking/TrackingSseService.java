package com.tomato.tracking;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.common.ApiException;
import com.tomato.common.ErrorCode;
import com.tomato.identity.ActorPort;
import com.tomato.identity.ActorRole;
import com.tomato.identity.CurrentActor;
import com.tomato.location.LocationPort;
import com.tomato.location.LocationPort.RiderCoordinate;
import com.tomato.order.OrderStatus;
import com.tomato.order.OrderTrackingPort;
import com.tomato.order.OrderTrackingPort.TrackingOrderSnapshot;
import com.tomato.tracking.TrackingDtos.LatLng;
import com.tomato.tracking.TrackingDtos.TrackingEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class TrackingSseService {

    private static final Logger log = LoggerFactory.getLogger(TrackingSseService.class);

    private final OrderTrackingPort orderTrackingPort;
    private final ActorPort actorPort;
    private final LocationPort locationPort;
    private final EtaCalculator etaCalculator;
    private final RedisMessageListenerContainer listenerContainer;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final long emitterTimeoutMs;
    private final Set<SseEmitter> activeEmitters = ConcurrentHashMap.newKeySet();

    public TrackingSseService(
            OrderTrackingPort orderTrackingPort,
            ActorPort actorPort,
            LocationPort locationPort,
            EtaCalculator etaCalculator,
            RedisMessageListenerContainer listenerContainer,
            ObjectMapper objectMapper,
            Clock clock,
            @Value("${tomato.tracking.sse-timeout-ms:300000}") long emitterTimeoutMs) {
        this.orderTrackingPort = orderTrackingPort;
        this.actorPort = actorPort;
        this.locationPort = locationPort;
        this.etaCalculator = etaCalculator;
        this.listenerContainer = listenerContainer;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.emitterTimeoutMs = emitterTimeoutMs;
    }

    public SseEmitter subscribe(UUID orderId) {
        CurrentActor caller = actorPort.currentActor();
        TrackingOrderSnapshot order = orderTrackingPort.findTrackingSnapshot(orderId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Order not found"));

        boolean allowed = caller.role() == ActorRole.ADMIN
                || order.customerId().equals(caller.id())
                || order.restaurantId().equals(caller.id())
                || (order.assignedRiderId() != null && order.assignedRiderId().equals(caller.id()));
        if (!allowed) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "Access denied");
        }

        SseEmitter emitter = new SseEmitter(emitterTimeoutMs);
        TrackingEvent snapshot = buildSnapshot(order);
        sendEvent(emitter, "snapshot", snapshot);

        if (isTerminal(order.status())) {
            emitter.complete();
            return emitter;
        }

        ChannelTopic topic = new ChannelTopic(TrackingEventPublisher.CHANNEL_PREFIX + orderId);
        MessageListener listener = (message, pattern) -> handlePubSubMessage(emitter, message.getBody());

        Runnable cleanup = () -> {
            activeEmitters.remove(emitter);
            listenerContainer.removeMessageListener(listener, topic);
        };
        activeEmitters.add(emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> {
            cleanup.run();
            emitter.complete();
        });
        emitter.onError(ex -> cleanup.run());

        listenerContainer.addMessageListener(listener, topic);
        return emitter;
    }

    @Scheduled(fixedDelayString = "${tomato.tracking.heartbeat-interval-ms:15000}")
    public void sendHeartbeats() {
        for (SseEmitter emitter : activeEmitters) {
            try {
                emitter.send(SseEmitter.event().comment("heartbeat"));
            } catch (IOException ex) {
                activeEmitters.remove(emitter);
                emitter.completeWithError(ex);
            }
        }
    }

    private TrackingEvent buildSnapshot(TrackingOrderSnapshot order) {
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
        return new TrackingEvent(
                "snapshot", order.id(), order.status().name(),
                order.assignedRiderId(), riderLoc, etaSeconds, Instant.now(clock));
    }

    private void handlePubSubMessage(SseEmitter emitter, byte[] body) {
        String json = new String(body, StandardCharsets.UTF_8);
        try {
            JsonNode node = objectMapper.readTree(json);
            String eventName = node.hasNonNull("event") ? node.get("event").asText() : "status_updated";
            String status = node.hasNonNull("status") ? node.get("status").asText() : "";
            emitter.send(SseEmitter.event().name(eventName).data(json, MediaType.APPLICATION_JSON));
            if ("status_updated".equals(eventName) && isTerminal(status)) {
                emitter.complete();
            }
        } catch (IOException ex) {
            activeEmitters.remove(emitter);
            emitter.completeWithError(ex);
        } catch (Exception ex) {
            log.warn("Failed forwarding tracking event: {}", ex.getMessage());
        }
    }

    private void sendEvent(SseEmitter emitter, String eventName, Object payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            emitter.send(SseEmitter.event().name(eventName).data(json, MediaType.APPLICATION_JSON));
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to emit SSE snapshot", ex);
        }
    }

    private static boolean isTerminal(OrderStatus status) {
        return status == OrderStatus.DELIVERED || status == OrderStatus.CANCELLED;
    }

    private static boolean isTerminal(String status) {
        return OrderStatus.DELIVERED.name().equals(status) || OrderStatus.CANCELLED.name().equals(status);
    }
}
