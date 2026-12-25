package com.tomato.location;

import com.tomato.common.ApiException;
import com.tomato.common.ErrorCode;
import com.tomato.identity.ActorPort;
import com.tomato.identity.ActorRole;
import com.tomato.identity.ActorSummary;
import com.tomato.identity.CurrentActor;
import com.tomato.location.LocationDtos.RiderLocationRequest;
import com.tomato.location.LocationDtos.RiderLocationResponse;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands.GeoLocation;
import org.springframework.data.redis.connection.RedisGeoCommands.GeoSearchCommandArgs;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class RiderLocationService implements LocationPort {

    public static final String RIDERS_GEO_KEY = "riders:geo";
    public static final String RIDERS_LAST_SEEN_KEY = "riders:last_seen";

    private final StringRedisTemplate redisTemplate;
    private final ActorPort actorPort;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;
    private final long offlineThresholdMs;

    public RiderLocationService(
            StringRedisTemplate redisTemplate,
            ActorPort actorPort,
            ApplicationEventPublisher eventPublisher,
            Clock clock,
            @Value("${tomato.location.offline-threshold-seconds:60}") long offlineThresholdSeconds) {
        this.redisTemplate = redisTemplate;
        this.actorPort = actorPort;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
        this.offlineThresholdMs = offlineThresholdSeconds * 1000L;
    }

    public RiderLocationResponse recordPing(UUID riderId, RiderLocationRequest request) {
        CurrentActor caller = actorPort.currentActor();
        boolean isOwnerRider = caller.role() == ActorRole.RIDER && caller.id().equals(riderId);
        boolean isAdmin = caller.role() == ActorRole.ADMIN;
        if (!isOwnerRider && !isAdmin) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN,
                    "Only the rider or an admin can update this location");
        }

        if (isAdmin) {
            ActorSummary target = actorPort.findActor(riderId)
                    .filter(a -> a.role() == ActorRole.RIDER)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, "Rider not found"));
            riderId = target.id();
        }

        Instant now = Instant.now(clock);
        String member = riderId.toString();
        // Redis GEO expects (longitude, latitude) as (x, y).
        redisTemplate.opsForGeo().add(RIDERS_GEO_KEY, new Point(request.lng(), request.lat()), member);
        redisTemplate.opsForZSet().add(RIDERS_LAST_SEEN_KEY, member, (double) now.toEpochMilli());
        actorPort.setRiderOnline(riderId, true);
        eventPublisher.publishEvent(new RiderLocationUpdatedEvent(riderId, request.lat(), request.lng(), now));

        return new RiderLocationResponse(riderId, request.lat(), request.lng(), now);
    }

    @Override
    public List<NearbyRider> findNearestOnlineRiders(double lat, double lng, double radiusKm, int limit) {
        if (limit <= 0) {
            return List.of();
        }

        int fetchCount = Math.max(limit * 3, 50);
        GeoResults<GeoLocation<String>> results = redisTemplate.opsForGeo().search(
                RIDERS_GEO_KEY,
                GeoReference.fromCoordinate(lng, lat),
                new Distance(radiusKm, Metrics.KILOMETERS),
                GeoSearchCommandArgs.newGeoSearchArgs()
                        .includeDistance()
                        .includeCoordinates()
                        .sortAscending()
                        .limit(fetchCount));
        if (results == null || results.getContent().isEmpty()) {
            return List.of();
        }

        List<GeoResult<GeoLocation<String>>> content = results.getContent();
        Object[] members = content.stream()
                .map(r -> r.getContent().getName())
                .toArray();
        List<Double> lastSeenScores = redisTemplate.opsForZSet().score(RIDERS_LAST_SEEN_KEY, members);

        long cutoffMs = Instant.now(clock).toEpochMilli() - offlineThresholdMs;
        List<NearbyRider> online = new ArrayList<>();
        for (int i = 0; i < content.size() && online.size() < limit; i++) {
            Double lastSeen = lastSeenScores != null && i < lastSeenScores.size() ? lastSeenScores.get(i) : null;
            if (lastSeen == null || lastSeen.longValue() < cutoffMs) {
                continue;
            }
            GeoResult<GeoLocation<String>> result = content.get(i);
            String memberName = result.getContent().getName();
            Point point = result.getContent().getPoint();
            double distanceKm = result.getDistance() != null ? result.getDistance().getValue() : 0.0;
            online.add(new NearbyRider(UUID.fromString(memberName), distanceKm, point.getY(), point.getX()));
        }
        return online;
    }

    @Override
    public Optional<RiderCoordinate> getRiderLocation(UUID riderId) {
        List<Point> points = redisTemplate.opsForGeo().position(RIDERS_GEO_KEY, riderId.toString());
        if (points == null || points.isEmpty() || points.get(0) == null) {
            return Optional.empty();
        }
        Point point = points.get(0);
        return Optional.of(new RiderCoordinate(riderId, point.getY(), point.getX()));
    }

    @Override
    public boolean isRiderOnline(UUID riderId) {
        Double lastSeen = redisTemplate.opsForZSet().score(RIDERS_LAST_SEEN_KEY, riderId.toString());
        if (lastSeen == null) {
            return false;
        }
        long cutoffMs = Instant.now(clock).toEpochMilli() - offlineThresholdMs;
        return lastSeen.longValue() >= cutoffMs && getRiderLocation(riderId).isPresent();
    }

    @Override
    public int evictOfflineRiders() {
        long cutoffMs = Instant.now(clock).toEpochMilli() - offlineThresholdMs;
        Set<String> staleMembers = redisTemplate.opsForZSet()
                .rangeByScore(RIDERS_LAST_SEEN_KEY, Double.NEGATIVE_INFINITY, (double) cutoffMs);
        if (staleMembers == null || staleMembers.isEmpty()) {
            return 0;
        }

        Object[] members = staleMembers.toArray();
        redisTemplate.opsForZSet().remove(RIDERS_LAST_SEEN_KEY, members);
        redisTemplate.opsForGeo().remove(RIDERS_GEO_KEY, staleMembers.toArray(String[]::new));

        List<UUID> staleIds = new ArrayList<>(staleMembers.size());
        for (String member : staleMembers) {
            try {
                staleIds.add(UUID.fromString(member));
            } catch (IllegalArgumentException ignored) {
                // Skip unexpected non-UUID keys if ever written externally.
            }
        }
        if (!staleIds.isEmpty()) {
            actorPort.markRidersOffline(staleIds);
        }
        return staleIds.size();
    }
}
