package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.dispatch.DispatchService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

class DispatchLifecycleIT extends TestcontainersBase {

    private static final double REST_LAT = 12.9716;
    private static final double REST_LNG = 77.5946;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private RedisConnectionFactory redisConnectionFactory;

    @Autowired
    private DispatchService dispatchService;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    @AfterEach
    void clearGeoState() {
        redisTemplate.delete(List.of("riders:geo", "riders:last_seen"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void readyOrderCreatesAsyncOfferForNearestFreeRider() throws Exception {
        Map<String, Object> actors = seedActors(2, 1, 1, 2);
        List<Map<String, Object>> riders = (List<Map<String, Object>>) actors.get("riders");
        Map<String, Object> closeRider = riders.get(0);
        Map<String, Object> farRider = riders.get(1);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);

        pingRider(closeRider, 12.9720, 77.5950); // ~0.06 km
        pingRider(farRider, 12.9900, 77.6050);   // ~2.3 km

        UUID orderId = createReadyOrder(customer, restaurant);

        List<Map<String, Object>> offers = waitForOffers(closeRider, Duration.ofSeconds(6));
        assertThat(offers).anySatisfy(o -> assertThat(o.get("order_id")).isEqualTo(orderId.toString()));

        List<Map<String, Object>> farOffers = getOffers(farRider);
        assertThat(farOffers).noneMatch(o -> orderId.toString().equals(o.get("order_id")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void listOffersFiltersExpiredByDbClockAndEnforcesAuth() {
        Map<String, Object> actors = seedActors(2, 1, 1, 2);
        List<Map<String, Object>> riders = (List<Map<String, Object>>) actors.get("riders");
        Map<String, Object> rider1 = riders.get(0);
        Map<String, Object> rider2 = riders.get(1);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);

        UUID rider1Id = UUID.fromString((String) rider1.get("id"));
        UUID freshOrderId = createReadyOrder(customer, restaurant);
        UUID expiredOrderId = createReadyOrder(customer, restaurant);

        UUID freshOfferId = insertOffer(freshOrderId, rider1Id, 1, 30);
        insertOffer(expiredOrderId, rider1Id, 1, -5);

        ResponseEntity<Map> ok = restTemplate.exchange(
                "/api/riders/" + rider1Id + "/offers",
                HttpMethod.GET,
                new HttpEntity<>(bearer((String) rider1.get("token"))),
                Map.class);
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> offers = (List<Map<String, Object>>) ok.getBody().get("offers");
        assertThat(offers).hasSize(1);
        assertThat(offers.get(0).get("offer_id")).isEqualTo(freshOfferId.toString());
        assertThat(offers.get(0).get("order_id")).isEqualTo(freshOrderId.toString());

        ResponseEntity<Map> unauth = restTemplate.exchange(
                "/api/riders/" + rider1Id + "/offers", HttpMethod.GET, HttpEntity.EMPTY, Map.class);
        assertThat(unauth.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(unauth.getBody().get("code")).isEqualTo("UNAUTHORIZED");

        for (Map<String, Object> forbiddenActor : List.of(rider2, customer, restaurant)) {
            ResponseEntity<Map> forbidden = restTemplate.exchange(
                    "/api/riders/" + rider1Id + "/offers",
                    HttpMethod.GET,
                    new HttpEntity<>(bearer((String) forbiddenActor.get("token"))),
                    Map.class);
            assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(forbidden.getBody().get("code")).isEqualTo("FORBIDDEN");
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void acceptOfferAssignsOrderIncrementsCapacityAndPublishesEvent() throws Exception {
        Map<String, Object> actors = seedActors(1, 1, 1, 2);
        Map<String, Object> rider = ((List<Map<String, Object>>) actors.get("riders")).get(0);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);

        UUID riderId = UUID.fromString((String) rider.get("id"));
        UUID orderId = createReadyOrder(customer, restaurant);
        UUID offerId = insertOffer(orderId, riderId, 1, 30);

        CompletableFuture<String> eventFuture = new CompletableFuture<>();
        String channel = "order:events:" + orderId;
        MessageListener listener = (message, pattern) ->
                eventFuture.complete(new String(message.getBody(), StandardCharsets.UTF_8));

        try (RedisConnection subConn = redisConnectionFactory.getConnection()) {
            subConn.subscribe(listener, channel.getBytes(StandardCharsets.UTF_8));
            Thread.sleep(150);

            ResponseEntity<Map> res = acceptOffer(rider, offerId);
            assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
            Map<String, Object> body = res.getBody();
            assertThat(body.get("offer_id")).isEqualTo(offerId.toString());
            assertThat(body.get("order_id")).isEqualTo(orderId.toString());
            assertThat(body.get("rider_id")).isEqualTo(riderId.toString());
            assertThat(body.get("status")).isEqualTo("ACCEPTED");

            String payload = eventFuture.get(5, TimeUnit.SECONDS);
            Map<String, Object> event = objectMapper.readValue(payload, Map.class);
            assertThat(event.get("event")).isEqualTo("rider_assigned");
            assertThat(event.get("order_id")).isEqualTo(orderId.toString());
            assertThat(event.get("assigned_rider_id")).isEqualTo(riderId.toString());
            assertThat(event.get("status")).isEqualTo("READY");
            assertThat(Instant.parse((String) event.get("timestamp"))).isNotNull();
        }

        String offerStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM dispatch_offers WHERE id = ?", String.class, offerId);
        assertThat(offerStatus).isEqualTo("ACCEPTED");

        UUID assigned = jdbcTemplate.queryForObject(
                "SELECT assigned_rider_id FROM orders WHERE id = ?", UUID.class, orderId);
        assertThat(assigned).isEqualTo(riderId);

        Integer activeCount = jdbcTemplate.queryForObject(
                "SELECT active_order_count FROM actors WHERE id = ?", Integer.class, riderId);
        assertThat(activeCount).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void lateAcceptAfterExpiryReturns409OfferExpired() {
        Map<String, Object> actors = seedActors(1, 1, 1, 2);
        Map<String, Object> rider = ((List<Map<String, Object>>) actors.get("riders")).get(0);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);

        UUID riderId = UUID.fromString((String) rider.get("id"));
        UUID orderId = createReadyOrder(customer, restaurant);
        UUID offerId = insertOffer(orderId, riderId, 1, -2); // Expired in DB, sweeper has NOT run

        ResponseEntity<Map> res = acceptOffer(rider, offerId);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(res.getBody().get("code")).isEqualTo("OFFER_EXPIRED");

        UUID assigned = jdbcTemplate.queryForObject(
                "SELECT assigned_rider_id FROM orders WHERE id = ?", UUID.class, orderId);
        assertThat(assigned).isNull();
        Integer activeCount = jdbcTemplate.queryForObject(
                "SELECT active_order_count FROM actors WHERE id = ?", Integer.class, riderId);
        assertThat(activeCount).isEqualTo(0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void timeoutSweeperExpiresAndRedispatchesNextRider() throws Exception {
        Map<String, Object> actors = seedActors(2, 1, 1, 2);
        List<Map<String, Object>> riders = (List<Map<String, Object>>) actors.get("riders");
        Map<String, Object> riderA = riders.get(0);
        Map<String, Object> riderB = riders.get(1);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);

        UUID riderAId = UUID.fromString((String) riderA.get("id"));
        UUID orderId = createReadyOrder(customer, restaurant);
        UUID expiredOfferId = insertOffer(orderId, riderAId, 1, -5);

        pingRider(riderA, 12.9718, 77.5948); // Closest, already offered
        pingRider(riderB, 12.9800, 77.5990); // Next nearest free rider

        int swept = dispatchService.sweepExpiredOffers();
        assertThat(swept).isGreaterThanOrEqualTo(1);

        String oldStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM dispatch_offers WHERE id = ?", String.class, expiredOfferId);
        assertThat(oldStatus).isEqualTo("EXPIRED");

        List<Map<String, Object>> riderBOffers = waitForOffers(riderB, Duration.ofSeconds(6));
        assertThat(riderBOffers).anySatisfy(o -> assertThat(o.get("order_id")).isEqualTo(orderId.toString()));
        assertThat(getOffers(riderA)).noneMatch(o -> orderId.toString().equals(o.get("order_id")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void expandingRadiusFindsFartherRiderAndHandlesNoRiders() {
        Map<String, Object> actors = seedActors(1, 1, 1, 2);
        Map<String, Object> rider = ((List<Map<String, Object>>) actors.get("riders")).get(0);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);

        UUID riderId = UUID.fromString((String) rider.get("id"));
        // Create READY order before pinging rider so the background stream consumer cannot beat the direct call.
        UUID orderId = createReadyOrder(customer, restaurant);
        // ~5.0 km north of restaurant (outside 3 km, inside 6 km)
        pingRider(rider, 13.0165, 77.5946);

        boolean offered = dispatchService.tryCreateOffer(orderId, 1);
        assertThat(offered).isTrue();

        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM dispatch_offers WHERE order_id = ? AND rider_id = ? AND status = 'PENDING'",
                Integer.class, orderId, riderId);
        assertThat(count).isEqualTo(1);

        // No riders anywhere -> graceful false, zero offers created
        clearGeoState();
        UUID unservedOrderId = createReadyOrder(customer, restaurant);
        assertThat(dispatchService.tryCreateOffer(unservedOrderId, 1)).isFalse();
        Integer noneCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM dispatch_offers WHERE order_id = ?", Integer.class, unservedOrderId);
        assertThat(noneCount).isEqualTo(0);
    }

    private UUID insertOffer(UUID orderId, UUID riderId, int attempt, int expiresInSeconds) {
        UUID offerId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO dispatch_offers (id, order_id, rider_id, status, attempt_number, expires_at, created_at) "
                        + "VALUES (?, ?, ?, 'PENDING', ?, now() + make_interval(secs => ?), now())",
                offerId, orderId, riderId, attempt, expiresInSeconds);
        return offerId;
    }

    private UUID createReadyOrder(Map<String, Object> customer, Map<String, Object> restaurant) {
        HttpHeaders cHeaders = bearer((String) customer.get("token"));
        cHeaders.set("Idempotency-Key", "disp-" + UUID.randomUUID());
        Map<String, Object> created = restTemplate.postForEntity(
                "/api/orders",
                new HttpEntity<>(Map.of(
                        "restaurant_id", restaurant.get("id"),
                        "items", List.of(Map.of("name", "Biryani", "quantity", 1, "unit_price", 25000)),
                        "restaurant_location", Map.of("lat", REST_LAT, "lng", REST_LNG),
                        "delivery_location", Map.of("lat", 12.9780, "lng", 77.6010)
                ), cHeaders),
                Map.class).getBody();
        UUID orderId = UUID.fromString((String) created.get("id"));
        jdbcTemplate.update("UPDATE orders SET payment_status = 'SUCCEEDED' WHERE id = ?", orderId);
        jdbcTemplate.update("UPDATE payments SET status = 'SUCCEEDED' WHERE order_id = ?", orderId);

        HttpHeaders rHeaders = bearer((String) restaurant.get("token"));
        assertThat(restTemplate.postForEntity(
                "/api/orders/" + orderId + "/status",
                new HttpEntity<>(Map.of("status", "ACCEPTED"), rHeaders),
                Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<Map> ready = restTemplate.postForEntity(
                "/api/orders/" + orderId + "/status",
                new HttpEntity<>(Map.of("status", "READY"), rHeaders),
                Map.class);
        assertThat(ready.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ready.getBody().get("assigned_rider_id")).isNull();
        return orderId;
    }

    private void pingRider(Map<String, Object> rider, double lat, double lng) {
        ResponseEntity<Map> res = restTemplate.postForEntity(
                "/api/riders/" + rider.get("id") + "/location",
                new HttpEntity<>(Map.of("lat", lat, "lng", lng), bearer((String) rider.get("token"))),
                Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> getOffers(Map<String, Object> rider) {
        ResponseEntity<Map> res = restTemplate.exchange(
                "/api/riders/" + rider.get("id") + "/offers",
                HttpMethod.GET,
                new HttpEntity<>(bearer((String) rider.get("token"))),
                Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (List<Map<String, Object>>) res.getBody().get("offers");
    }

    private List<Map<String, Object>> waitForOffers(Map<String, Object> rider, Duration timeout)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        while (System.currentTimeMillis() < deadline) {
            List<Map<String, Object>> offers = getOffers(rider);
            if (!offers.isEmpty()) {
                return offers;
            }
            Thread.sleep(100);
        }
        return getOffers(rider);
    }

    private ResponseEntity<Map> acceptOffer(Map<String, Object> rider, UUID offerId) {
        return restTemplate.postForEntity(
                "/api/riders/" + rider.get("id") + "/offers/" + offerId + "/accept",
                new HttpEntity<>(bearer((String) rider.get("token"))),
                Map.class);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> seedActors(int riders, int restaurants, int customers, int capacity) {
        return restTemplate.postForEntity("/api/eval/actors", Map.of(
                "riders", riders,
                "restaurants", restaurants,
                "customers", customers,
                "near", Map.of("lat", REST_LAT, "lng", REST_LNG),
                "rider_capacity", capacity
        ), Map.class).getBody();
    }

    private static HttpHeaders bearer(String token) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        return h;
    }
}
