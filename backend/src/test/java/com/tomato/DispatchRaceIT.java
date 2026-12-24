package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tomato.dispatch.DispatchService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

class DispatchRaceIT extends TestcontainersBase {

    private static final double REST_LAT = 12.9716;
    private static final double REST_LNG = 77.5946;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private DispatchService dispatchService;

    @BeforeEach
    @AfterEach
    void clearGeoState() {
        redisTemplate.delete(List.of("riders:geo", "riders:last_seen"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void concurrentAcceptSameOfferWinsExactlyOnce() throws Exception {
        Map<String, Object> actors = seedActors(1, 1, 1, 2);
        Map<String, Object> rider = ((List<Map<String, Object>>) actors.get("riders")).get(0);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);

        UUID riderId = UUID.fromString((String) rider.get("id"));
        UUID orderId = createReadyOrder(customer, restaurant);
        UUID offerId = insertOffer(orderId, riderId, 1, 30);

        int threads = 8;
        List<ResponseEntity<Map>> responses = runConcurrently(threads, i -> acceptOffer(rider, offerId));

        long successes = responses.stream().filter(r -> r.getStatusCode() == HttpStatus.OK).count();
        long conflicts = responses.stream()
                .filter(r -> r.getStatusCode() == HttpStatus.CONFLICT
                        && "OFFER_NOT_PENDING".equals(r.getBody().get("code")))
                .count();

        assertThat(successes).isEqualTo(1);
        assertThat(conflicts).isEqualTo(threads - 1);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT active_order_count FROM actors WHERE id = ?", Integer.class, riderId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM dispatch_offers WHERE order_id = ? AND status = 'ACCEPTED'",
                Integer.class, orderId)).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void concurrentAcceptExceedingRiderCapacityAllowsOnlyOne() throws Exception {
        Map<String, Object> actors = seedActors(1, 1, 1, 1);
        Map<String, Object> rider = ((List<Map<String, Object>>) actors.get("riders")).get(0);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);

        UUID riderId = UUID.fromString((String) rider.get("id"));
        UUID order1 = createReadyOrder(customer, restaurant);
        UUID order2 = createReadyOrder(customer, restaurant);
        UUID offer1 = insertOffer(order1, riderId, 1, 30);
        UUID offer2 = insertOffer(order2, riderId, 1, 30);

        List<UUID> offers = List.of(offer1, offer2);
        List<ResponseEntity<Map>> responses = runConcurrently(2, i -> acceptOffer(rider, offers.get(i)));

        long successes = responses.stream().filter(r -> r.getStatusCode() == HttpStatus.OK).count();
        long capacityRejected = responses.stream()
                .filter(r -> r.getStatusCode() == HttpStatus.CONFLICT
                        && "CAPACITY_EXCEEDED".equals(r.getBody().get("code")))
                .count();

        assertThat(successes).isEqualTo(1);
        assertThat(capacityRejected).isEqualTo(1);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT active_order_count FROM actors WHERE id = ?", Integer.class, riderId)).isEqualTo(1);
        Integer assignedCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM orders WHERE id IN (?, ?) AND assigned_rider_id IS NOT NULL",
                Integer.class, order1, order2);
        assertThat(assignedCount).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void parallelWorkersAndSecondAcceptNeverDoubleAssign() throws Exception {
        Map<String, Object> actors = seedActors(2, 1, 1, 2);
        List<Map<String, Object>> riders = (List<Map<String, Object>>) actors.get("riders");
        Map<String, Object> rider1 = riders.get(0);
        Map<String, Object> rider2 = riders.get(1);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);

        UUID rider2Id = UUID.fromString((String) rider2.get("id"));
        pingRider(rider1, 12.9718, 77.5948);
        UUID orderId = createReadyOrder(customer, restaurant);

        // 4 parallel dispatch workers race to offer the same order
        runConcurrently(4, i -> dispatchService.tryCreateOffer(orderId, 1));

        Integer pendingCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM dispatch_offers WHERE order_id = ? AND status = 'PENDING'",
                Integer.class, orderId);
        assertThat(pendingCount).isEqualTo(1);

        UUID winningOfferId = jdbcTemplate.queryForObject(
                "SELECT id FROM dispatch_offers WHERE order_id = ? AND status = 'PENDING'",
                UUID.class, orderId);
        UUID winningRiderId = jdbcTemplate.queryForObject(
                "SELECT rider_id FROM dispatch_offers WHERE id = ?", UUID.class, winningOfferId);
        Map<String, Object> winningRider = winningRiderId.toString().equals(rider1.get("id")) ? rider1 : rider2;

        ResponseEntity<Map> accepted = acceptOffer(winningRider, winningOfferId);
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.OK);

        // Even if a rogue second PENDING offer exists, app lock rejects with 409 ORDER_ALREADY_ASSIGNED
        UUID secondOfferId = insertOffer(orderId, rider2Id, 2, 30);
        ResponseEntity<Map> doubleAccept = acceptOffer(rider2, secondOfferId);
        assertThat(doubleAccept.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(doubleAccept.getBody().get("code")).isEqualTo("ORDER_ALREADY_ASSIGNED");

        // And the DB partial unique index itself blocks a second ACCEPTED row
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE dispatch_offers SET status = 'ACCEPTED' WHERE id = ?", secondOfferId))
                .isInstanceOf(DuplicateKeyException.class);
    }

    private <T> List<T> runConcurrently(int threads, IntFunctionWithException<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                Callable<T> callable = () -> {
                    ready.countDown();
                    start.await();
                    return task.apply(idx);
                };
                futures.add(pool.submit(callable));
            }
            ready.await();
            start.countDown();

            List<T> results = new ArrayList<>(threads);
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface IntFunctionWithException<T> {
        T apply(int index) throws Exception;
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
        cHeaders.set("Idempotency-Key", "race-" + UUID.randomUUID());
        Map<String, Object> created = restTemplate.postForEntity(
                "/api/orders",
                new HttpEntity<>(Map.of(
                        "restaurant_id", restaurant.get("id"),
                        "items", List.of(Map.of("name", "Dosa", "quantity", 1, "unit_price", 15000)),
                        "restaurant_location", Map.of("lat", REST_LAT, "lng", REST_LNG),
                        "delivery_location", Map.of("lat", 12.9780, "lng", 77.6010)
                ), cHeaders),
                Map.class).getBody();
        UUID orderId = UUID.fromString((String) created.get("id"));
        jdbcTemplate.update("UPDATE orders SET payment_status = 'SUCCEEDED' WHERE id = ?", orderId);
        jdbcTemplate.update("UPDATE payments SET status = 'SUCCEEDED' WHERE order_id = ?", orderId);

        HttpHeaders rHeaders = bearer((String) restaurant.get("token"));
        restTemplate.postForEntity(
                "/api/orders/" + orderId + "/status",
                new HttpEntity<>(Map.of("status", "ACCEPTED"), rHeaders),
                Map.class);
        ResponseEntity<Map> ready = restTemplate.postForEntity(
                "/api/orders/" + orderId + "/status",
                new HttpEntity<>(Map.of("status", "READY"), rHeaders),
                Map.class);
        assertThat(ready.getStatusCode()).isEqualTo(HttpStatus.OK);
        return orderId;
    }

    private void pingRider(Map<String, Object> rider, double lat, double lng) {
        ResponseEntity<Map> res = restTemplate.postForEntity(
                "/api/riders/" + rider.get("id") + "/location",
                new HttpEntity<>(Map.of("lat", lat, "lng", lng), bearer((String) rider.get("token"))),
                Map.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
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
