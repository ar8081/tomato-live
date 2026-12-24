package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.tomato.location.LocationPort;
import com.tomato.location.LocationPort.NearbyRider;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

class RiderLocationIT extends TestcontainersBase {

    private static final String RIDERS_GEO_KEY = "riders:geo";
    private static final String RIDERS_LAST_SEEN_KEY = "riders:last_seen";

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private LocationPort locationPort;

    @BeforeEach
    void clearRedisKeys() {
        redisTemplate.delete(List.of(RIDERS_GEO_KEY, RIDERS_LAST_SEEN_KEY));
    }

    @Test
    @SuppressWarnings("unchecked")
    void validPingStoresGeoLastSeenAndMarksOnline() {
        Map<String, Object> actors = seedActors(1, 0, 0);
        Map<String, Object> rider = ((List<Map<String, Object>>) actors.get("riders")).get(0);
        UUID riderId = UUID.fromString((String) rider.get("id"));
        String token = (String) rider.get("token");

        double lat = 12.9716;
        double lng = 77.5946;
        ResponseEntity<Map> res = restTemplate.postForEntity(
                "/api/riders/" + riderId + "/location",
                new HttpEntity<>(Map.of("lat", lat, "lng", lng), bearer(token)),
                Map.class);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> body = res.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("rider_id")).isEqualTo(riderId.toString());
        assertThat(((Number) body.get("lat")).doubleValue()).isCloseTo(lat, within(1e-5));
        assertThat(((Number) body.get("lng")).doubleValue()).isCloseTo(lng, within(1e-5));
        assertThat(Instant.parse((String) body.get("recorded_at"))).isNotNull();

        List<Point> positions = redisTemplate.opsForGeo().position(RIDERS_GEO_KEY, riderId.toString());
        assertThat(positions).hasSize(1);
        assertThat(positions.get(0).getX()).isCloseTo(lng, within(1e-4));
        assertThat(positions.get(0).getY()).isCloseTo(lat, within(1e-4));

        Double lastSeen = redisTemplate.opsForZSet().score(RIDERS_LAST_SEEN_KEY, riderId.toString());
        assertThat(lastSeen).isNotNull();
        assertThat(lastSeen.longValue()).isGreaterThan(Instant.now().minusSeconds(10).toEpochMilli());

        Boolean isOnline = jdbcTemplate.queryForObject(
                "SELECT is_online FROM actors WHERE id = ?", Boolean.class, riderId);
        assertThat(isOnline).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void locationPingEnforcesAuthAndOwnership() {
        Map<String, Object> actors = seedActors(2, 1, 1);
        List<Map<String, Object>> riders = (List<Map<String, Object>>) actors.get("riders");
        Map<String, Object> rider1 = riders.get(0);
        Map<String, Object> rider2 = riders.get(1);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);

        String rider1Id = (String) rider1.get("id");
        Map<String, Object> payload = Map.of("lat", 12.9716, "lng", 77.5946);

        // No JWT -> 401
        ResponseEntity<Map> unauth = restTemplate.postForEntity(
                "/api/riders/" + rider1Id + "/location", payload, Map.class);
        assertThat(unauth.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(unauth.getBody().get("code")).isEqualTo("UNAUTHORIZED");

        // Another rider -> 403
        ResponseEntity<Map> otherRider = restTemplate.postForEntity(
                "/api/riders/" + rider1Id + "/location",
                new HttpEntity<>(payload, bearer((String) rider2.get("token"))),
                Map.class);
        assertThat(otherRider.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(otherRider.getBody().get("code")).isEqualTo("FORBIDDEN");

        // Customer -> 403
        ResponseEntity<Map> customerAttempt = restTemplate.postForEntity(
                "/api/riders/" + rider1Id + "/location",
                new HttpEntity<>(payload, bearer((String) customer.get("token"))),
                Map.class);
        assertThat(customerAttempt.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(customerAttempt.getBody().get("code")).isEqualTo("FORBIDDEN");

        // Restaurant -> 403
        ResponseEntity<Map> restaurantAttempt = restTemplate.postForEntity(
                "/api/riders/" + rider1Id + "/location",
                new HttpEntity<>(payload, bearer((String) restaurant.get("token"))),
                Map.class);
        assertThat(restaurantAttempt.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(restaurantAttempt.getBody().get("code")).isEqualTo("FORBIDDEN");
    }

    @Test
    @SuppressWarnings("unchecked")
    void invalidCoordinatesReturn400ValidationError() {
        Map<String, Object> actors = seedActors(1, 0, 0);
        Map<String, Object> rider = ((List<Map<String, Object>>) actors.get("riders")).get(0);
        String riderId = (String) rider.get("id");
        String token = (String) rider.get("token");

        ResponseEntity<Map> badLat = restTemplate.postForEntity(
                "/api/riders/" + riderId + "/location",
                new HttpEntity<>(Map.of("lat", 95.0, "lng", 77.5946), bearer(token)),
                Map.class);
        assertThat(badLat.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badLat.getBody().get("code")).isEqualTo("VALIDATION_ERROR");

        ResponseEntity<Map> badLng = restTemplate.postForEntity(
                "/api/riders/" + riderId + "/location",
                new HttpEntity<>(Map.of("lat", 12.9716, "lng", -190.0), bearer(token)),
                Map.class);
        assertThat(badLng.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badLng.getBody().get("code")).isEqualTo("VALIDATION_ERROR");

        ResponseEntity<Map> missingField = restTemplate.postForEntity(
                "/api/riders/" + riderId + "/location",
                new HttpEntity<>(Map.of("lat", 12.9716), bearer(token)),
                Map.class);
        assertThat(missingField.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(missingField.getBody().get("code")).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    @SuppressWarnings("unchecked")
    void nearestOnlineRidersSortedAndFiltersStaleRiders() {
        Map<String, Object> actors = seedActors(4, 0, 0);
        List<Map<String, Object>> riders = (List<Map<String, Object>>) actors.get("riders");

        UUID closeId = UUID.fromString((String) riders.get(0).get("id"));
        UUID midId = UUID.fromString((String) riders.get(1).get("id"));
        UUID staleId = UUID.fromString((String) riders.get(2).get("id"));
        UUID farId = UUID.fromString((String) riders.get(3).get("id"));

        // Origin: MG Road Bengaluru (12.9716, 77.5946)
        ping(riders.get(0), 12.9750, 77.5960);  // ~0.4 km
        ping(riders.get(1), 12.9900, 77.6000);  // ~2.1 km
        ping(riders.get(2), 12.9720, 77.5950);  // ~0.06 km, but stale > 60s
        ping(riders.get(3), 13.0600, 77.6500);  // ~11.5 km (outside 3 km radius)

        long staleEpochMs = Instant.now().minusSeconds(120).toEpochMilli();
        redisTemplate.opsForZSet().add(RIDERS_LAST_SEEN_KEY, staleId.toString(), staleEpochMs);

        List<NearbyRider> found = locationPort.findNearestOnlineRiders(12.9716, 77.5946, 3.0, 10);
        assertThat(found).extracting(NearbyRider::riderId).containsExactly(closeId, midId);
        assertThat(found.get(0).distanceKm()).isLessThan(found.get(1).distanceKm());
        assertThat(found).extracting(NearbyRider::riderId).doesNotContain(staleId, farId);
    }

    @Test
    @SuppressWarnings("unchecked")
    void evictOfflineRidersRemovesStaleAndKeepsFresh() {
        Map<String, Object> actors = seedActors(2, 0, 0);
        List<Map<String, Object>> riders = (List<Map<String, Object>>) actors.get("riders");

        UUID freshId = UUID.fromString((String) riders.get(0).get("id"));
        UUID staleId = UUID.fromString((String) riders.get(1).get("id"));

        ping(riders.get(0), 12.9716, 77.5946);
        ping(riders.get(1), 12.9720, 77.5950);

        long staleEpochMs = Instant.now().minusSeconds(90).toEpochMilli();
        redisTemplate.opsForZSet().add(RIDERS_LAST_SEEN_KEY, staleId.toString(), staleEpochMs);

        int evicted = locationPort.evictOfflineRiders();
        assertThat(evicted).isEqualTo(1);

        assertThat(redisTemplate.opsForZSet().score(RIDERS_LAST_SEEN_KEY, staleId.toString())).isNull();
        assertThat(redisTemplate.opsForGeo().position(RIDERS_GEO_KEY, staleId.toString())).containsOnlyNulls();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT is_online FROM actors WHERE id = ?", Boolean.class, staleId)).isFalse();

        assertThat(redisTemplate.opsForZSet().score(RIDERS_LAST_SEEN_KEY, freshId.toString())).isNotNull();
        assertThat(redisTemplate.opsForGeo().position(RIDERS_GEO_KEY, freshId.toString())).hasSize(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT is_online FROM actors WHERE id = ?", Boolean.class, freshId)).isTrue();
    }

    private void ping(Map<String, Object> rider, double lat, double lng) {
        String riderId = (String) rider.get("id");
        String token = (String) rider.get("token");
        ResponseEntity<Map> res = restTemplate.postForEntity(
                "/api/riders/" + riderId + "/location",
                new HttpEntity<>(Map.of("lat", lat, "lng", lng), bearer(token)),
                Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> seedActors(int riders, int restaurants, int customers) {
        return restTemplate.postForEntity("/api/eval/actors", Map.of(
                "riders", riders,
                "restaurants", restaurants,
                "customers", customers,
                "near", Map.of("lat", 12.9716, "lng", 77.5946),
                "rider_capacity", 2
        ), Map.class).getBody();
    }

    private static HttpHeaders bearer(String token) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        return h;
    }
}
