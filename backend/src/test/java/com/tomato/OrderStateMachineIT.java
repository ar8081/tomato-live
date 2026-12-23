package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

class OrderStateMachineIT extends TestcontainersBase {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Test
    void acceptRequiresSucceededPayment() {
        TestOrder o = createOrder();

        ResponseEntity<Map> blocked = postStatus(o.orderId, o.restaurantToken, "ACCEPTED");
        assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(blocked.getBody().get("code")).isEqualTo("PAYMENT_REQUIRED");

        markPaid(o.orderId);

        ResponseEntity<Map> accepted = postStatus(o.orderId, o.restaurantToken, "ACCEPTED");
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(accepted.getBody().get("status")).isEqualTo("ACCEPTED");
    }

    @Test
    void readyTransitionPublishesToDispatchStreamWithoutInlineAssign() {
        TestOrder o = createOrder();
        markPaid(o.orderId);
        assertThat(postStatus(o.orderId, o.restaurantToken, "ACCEPTED").getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> ready = postStatus(o.orderId, o.restaurantToken, "READY");
        assertThat(ready.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ready.getBody().get("status")).isEqualTo("READY");
        assertThat(ready.getBody().get("assigned_rider_id")).isNull();

        List<MapRecord<String, Object, Object>> entries =
                redisTemplate.opsForStream().read(StreamOffset.fromStart("stream:dispatch"));
        assertThat(entries).isNotNull();
        boolean found = entries.stream()
                .anyMatch(e -> o.orderId.equals(String.valueOf(e.getValue().get("orderId"))));
        assertThat(found).isTrue();
    }

    @Test
    void legalLifecycleAndIllegalTransitions() {
        TestOrder o = createOrder();
        markPaid(o.orderId);

        // Skip PLACED -> READY forbidden
        ResponseEntity<Map> skip = postStatus(o.orderId, o.restaurantToken, "READY");
        assertThat(skip.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(skip.getBody().get("code")).isEqualTo("INVALID_STATE_TRANSITION");

        // Customer cannot accept order
        assertThat(postStatus(o.orderId, o.customerToken, "ACCEPTED").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(postStatus(o.orderId, o.restaurantToken, "ACCEPTED").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(postStatus(o.orderId, o.restaurantToken, "READY").getStatusCode()).isEqualTo(HttpStatus.OK);

        // Simulate rider assignment for pickup/delivery transition test
        jdbcTemplate.update(
                "UPDATE orders SET assigned_rider_id = ?::uuid WHERE id = ?::uuid",
                o.riderId, o.orderId);
        jdbcTemplate.update(
                "UPDATE actors SET active_order_count = 1 WHERE id = ?::uuid",
                o.riderId);

        assertThat(postStatus(o.orderId, o.riderToken, "PICKED_UP").getStatusCode()).isEqualTo(HttpStatus.OK);

        // Cannot cancel after PICKED_UP
        ResponseEntity<Map> cancelLate = postStatus(o.orderId, o.customerToken, "CANCELLED");
        assertThat(cancelLate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(cancelLate.getBody().get("code")).isEqualTo("INVALID_STATE_TRANSITION");

        assertThat(postStatus(o.orderId, o.riderToken, "DELIVERED").getStatusCode()).isEqualTo(HttpStatus.OK);

        Integer activeCount = jdbcTemplate.queryForObject(
                "SELECT active_order_count FROM actors WHERE id = ?::uuid", Integer.class, o.riderId);
        assertThat(activeCount).isEqualTo(0);

        Integer historyRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM order_status_history WHERE order_id = ?::uuid", Integer.class, o.orderId);
        assertThat(historyRows).isEqualTo(5);

        // Cancellation from PLACED is allowed
        TestOrder cancelOrder = createOrder();
        ResponseEntity<Map> cancelled = postStatus(cancelOrder.orderId, cancelOrder.customerToken, "CANCELLED");
        assertThat(cancelled.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(cancelled.getBody().get("status")).isEqualTo("CANCELLED");
    }

    private void markPaid(String orderId) {
        jdbcTemplate.update("UPDATE orders SET payment_status = 'SUCCEEDED' WHERE id = ?::uuid", orderId);
        jdbcTemplate.update("UPDATE payments SET status = 'SUCCEEDED' WHERE order_id = ?::uuid", orderId);
    }

    private ResponseEntity<Map> postStatus(String orderId, String token, String status) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        return restTemplate.postForEntity(
                "/api/orders/" + orderId + "/status",
                new HttpEntity<>(Map.of("status", status), h),
                Map.class);
    }

    @SuppressWarnings("unchecked")
    private TestOrder createOrder() {
        Map<String, Object> actors = restTemplate.postForEntity("/api/eval/actors", Map.of(
                "riders", 1, "restaurants", 1, "customers", 1,
                "near", Map.of("lat", 12.9716, "lng", 77.5946), "rider_capacity", 2
        ), Map.class).getBody();
        Map<String, Object> r = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);
        Map<String, Object> c = ((List<Map<String, Object>>) actors.get("customers")).get(0);
        Map<String, Object> rider = ((List<Map<String, Object>>) actors.get("riders")).get(0);

        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth((String) c.get("token"));
        h.set("Idempotency-Key", "sm-" + UUID.randomUUID());

        Map<String, Object> body = restTemplate.postForEntity(
                "/api/orders",
                new HttpEntity<>(Map.of(
                        "restaurant_id", r.get("id"),
                        "items", List.of(Map.of("name", "Paneer", "quantity", 1, "unit_price", 20000)),
                        "delivery_location", Map.of("lat", 12.9780, "lng", 77.6010)
                ), h),
                Map.class).getBody();
        return new TestOrder(
                (String) body.get("id"),
                (String) r.get("token"),
                (String) c.get("token"),
                (String) rider.get("id"),
                (String) rider.get("token"));
    }

    private record TestOrder(
            String orderId, String restaurantToken, String customerToken, String riderId, String riderToken) {
    }
}
