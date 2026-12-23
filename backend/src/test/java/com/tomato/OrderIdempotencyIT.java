package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

class OrderIdempotencyIT extends TestcontainersBase {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @SuppressWarnings("unchecked")
    void sameKeySamePayloadReturnsOriginalOrder() {
        Map<String, Object> actors = seedActors();
        String customerToken = token(actors, "customers", 0);
        String restaurantId = id(actors, "restaurants", 0);
        String key = "idem-" + UUID.randomUUID();
        Map<String, Object> payload = orderPayload(restaurantId, 1, 12000);

        ResponseEntity<Map> first = restTemplate.postForEntity(
                "/api/orders", new HttpEntity<>(payload, headers(customerToken, key)), Map.class);
        ResponseEntity<Map> second = restTemplate.postForEntity(
                "/api/orders", new HttpEntity<>(payload, headers(customerToken, key)), Map.class);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody().get("id")).isEqualTo(first.getBody().get("id"));

        Integer rows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM idempotency_keys WHERE idempotency_key = ?", Integer.class, key);
        assertThat(rows).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void sameKeyDifferentPayloadReturns409Conflict() {
        Map<String, Object> actors = seedActors();
        String customerToken = token(actors, "customers", 0);
        String restaurantId = id(actors, "restaurants", 0);
        String key = "idem-conflict-" + UUID.randomUUID();

        ResponseEntity<Map> first = restTemplate.postForEntity(
                "/api/orders", new HttpEntity<>(orderPayload(restaurantId, 1, 12000), headers(customerToken, key)), Map.class);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<Map> conflict = restTemplate.postForEntity(
                "/api/orders", new HttpEntity<>(orderPayload(restaurantId, 2, 12000), headers(customerToken, key)), Map.class);

        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(conflict.getBody().get("code")).isEqualTo("IDEMPOTENCY_CONFLICT");
    }

    @Test
    @SuppressWarnings("unchecked")
    void parallelDuplicateCreateCreatesSingleOrder() throws Exception {
        Map<String, Object> actors = seedActors();
        String customerToken = token(actors, "customers", 0);
        String restaurantId = id(actors, "restaurants", 0);
        String key = "idem-race-" + UUID.randomUUID();
        Map<String, Object> payload = orderPayload(restaurantId, 1, 9900);

        int threads = 5;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<ResponseEntity<Map>>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Callable<ResponseEntity<Map>> task = () -> {
                start.await();
                return restTemplate.postForEntity(
                        "/api/orders", new HttpEntity<>(payload, headers(customerToken, key)), Map.class);
            };
            futures.add(pool.submit(task));
        }
        start.countDown();

        Set<String> ids = new HashSet<>();
        for (Future<ResponseEntity<Map>> f : futures) {
            ResponseEntity<Map> r = f.get();
            assertThat(r.getStatusCode()).isIn(HttpStatus.CREATED, HttpStatus.OK);
            ids.add((String) r.getBody().get("id"));
        }
        pool.shutdown();

        assertThat(ids).hasSize(1);
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM idempotency_keys WHERE idempotency_key = ?", Integer.class, key);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void missingIdempotencyKeyReturns400() {
        Map<String, Object> actors = seedActors();
        String customerToken = token(actors, "customers", 0);
        String restaurantId = id(actors, "restaurants", 0);

        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(customerToken);
        ResponseEntity<Map> res = restTemplate.postForEntity(
                "/api/orders", new HttpEntity<>(orderPayload(restaurantId, 1, 5000), h), Map.class);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody().get("code")).isEqualTo("VALIDATION_ERROR");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> seedActors() {
        return restTemplate.postForEntity("/api/eval/actors", Map.of(
                "riders", 0, "restaurants", 1, "customers", 1,
                "near", Map.of("lat", 12.9716, "lng", 77.5946), "rider_capacity", 2
        ), Map.class).getBody();
    }

    @SuppressWarnings("unchecked")
    private static String token(Map<String, Object> actors, String group, int idx) {
        return (String) ((List<Map<String, Object>>) actors.get(group)).get(idx).get("token");
    }

    @SuppressWarnings("unchecked")
    private static String id(Map<String, Object> actors, String group, int idx) {
        return (String) ((List<Map<String, Object>>) actors.get(group)).get(idx).get("id");
    }

    private static HttpHeaders headers(String token, String idempotencyKey) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        h.set("Idempotency-Key", idempotencyKey);
        return h;
    }

    private static Map<String, Object> orderPayload(String restaurantId, int qty, long unitPrice) {
        return Map.of(
                "restaurant_id", restaurantId,
                "items", List.of(Map.of("name", "Biryani", "quantity", qty, "unit_price", unitPrice)),
                "delivery_location", Map.of("lat", 12.9780, "lng", 77.6010)
        );
    }
}
