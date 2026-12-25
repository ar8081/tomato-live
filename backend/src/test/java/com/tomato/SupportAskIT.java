package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

class SupportAskIT extends TestcontainersBase {

    private static final double REST_LAT = 12.9716;
    private static final double REST_LNG = 77.5946;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @BeforeEach
    @AfterEach
    void clearGeoState() {
        redisTemplate.delete(List.of("riders:geo", "riders:last_seen"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void askReturnsGroundedAnswerAndToolCallsForExistingOrder() {
        Map<String, Object> actors = seedActors(0, 1, 1);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);
        UUID orderId = createPlacedOrder(customer, restaurant);

        ResponseEntity<Map> res = ask(customer, Map.of(
                "order_id", orderId.toString(),
                "question", "Where is my order?"));

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> body = res.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("grounded")).isEqualTo(true);
        assertThat(body.get("order_id")).isEqualTo(orderId.toString());
        assertThat(body.get("provider")).isEqualTo("deterministic-fallback");
        assertThat(body.get("delay_reason")).isEqualTo("PAYMENT_PENDING");
        assertThat((String) body.get("answer")).contains("PLACED");

        List<Map<String, Object>> toolCalls = (List<Map<String, Object>>) body.get("tool_calls");
        assertThat(toolCalls).extracting(tc -> (String) tc.get("tool"))
                .containsExactly("get_order_status", "get_order_timeline", "get_delay_analysis");
    }

    @Test
    @SuppressWarnings("unchecked")
    void askHandlesMissingOrderWithoutHallucinating() {
        Map<String, Object> actors = seedActors(0, 0, 1);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);
        UUID unknownId = UUID.randomUUID();

        ResponseEntity<Map> res = ask(customer, Map.of(
                "order_id", unknownId.toString(),
                "question", "Where is my order?"));

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> body = res.getBody();
        assertThat(body.get("grounded")).isEqualTo(true);
        assertThat(body.get("delay_reason")).isEqualTo("NONE");
        assertThat((String) body.get("answer")).containsIgnoringCase("not found");

        List<Map<String, Object>> toolCalls = (List<Map<String, Object>>) body.get("tool_calls");
        assertThat(toolCalls).isNotEmpty();
        assertThat(toolCalls.get(0).get("tool")).isEqualTo("get_order_status");
        Map<String, Object> output = (Map<String, Object>) toolCalls.get(0).get("output");
        assertThat(output.get("found")).isEqualTo(false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void askEnforcesAuthAndOwnershipBeforeToolsRun() {
        Map<String, Object> actors = seedActors(0, 1, 2);
        List<Map<String, Object>> customers = (List<Map<String, Object>>) actors.get("customers");
        Map<String, Object> customer1 = customers.get(0);
        Map<String, Object> customer2 = customers.get(1);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);
        UUID orderId = createPlacedOrder(customer1, restaurant);

        // Unauthenticated -> 401
        ResponseEntity<Map> unauth = restTemplate.postForEntity(
                "/api/support/ask",
                Map.of("order_id", orderId.toString(), "question", "Status?"),
                Map.class);
        assertThat(unauth.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(unauth.getBody().get("code")).isEqualTo("UNAUTHORIZED");

        // Customer 2 -> 403 and zero delay_classifications rows written
        ResponseEntity<Map> forbidden = ask(customer2, Map.of(
                "order_id", orderId.toString(),
                "question", "Status?"));
        assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(forbidden.getBody().get("code")).isEqualTo("FORBIDDEN");

        Integer persisted = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM delay_classifications WHERE order_id = ?", Integer.class, orderId);
        assertThat(persisted).isEqualTo(0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void delayClassifierIdentifiesAndPersistsAllReasons() {
        Map<String, Object> actors = seedActors(2, 1, 1);
        List<Map<String, Object>> riders = (List<Map<String, Object>>) actors.get("riders");
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);

        // 1. PAYMENT_PENDING
        UUID unpaid = createPlacedOrder(customer, restaurant);
        assertDelayReason(customer, unpaid, "PAYMENT_PENDING");

        // 2. RESTAURANT_PREP_DELAY
        UUID slowPrep = createAcceptedOrder(customer, restaurant);
        jdbcTemplate.update(
                "UPDATE orders SET updated_at = now() - interval '25 minutes', created_at = now() - interval '30 minutes' WHERE id = ?",
                slowPrep);
        assertDelayReason(customer, slowPrep, "RESTAURANT_PREP_DELAY");

        // 3. NO_RIDER_AVAILABLE
        UUID noRider = createReadyOrder(customer, restaurant);
        assertDelayReason(customer, noRider, "NO_RIDER_AVAILABLE");

        // 4. DISPATCH_TIMEOUT_RETRY
        UUID timedOut = createReadyOrder(customer, restaurant);
        UUID rider1Id = UUID.fromString((String) riders.get(0).get("id"));
        jdbcTemplate.update(
                "INSERT INTO dispatch_offers (id, order_id, rider_id, status, attempt_number, expires_at, created_at) "
                        + "VALUES (?, ?, ?, 'EXPIRED', 1, now() - interval '10 seconds', now() - interval '40 seconds')",
                UUID.randomUUID(), timedOut, rider1Id);
        assertDelayReason(customer, timedOut, "DISPATCH_TIMEOUT_RETRY");

        // 5. RIDER_OFFLINE (assigned rider has no live Redis GEO ping)
        UUID riderOffline = createReadyOrder(customer, restaurant);
        jdbcTemplate.update(
                "UPDATE orders SET status = 'PICKED_UP', assigned_rider_id = ? WHERE id = ?",
                rider1Id, riderOffline);
        assertDelayReason(customer, riderOffline, "RIDER_OFFLINE");

        // 6. TRAFFIC_OR_DISTANCE (online rider far from delivery location > 3 km)
        UUID rider2Id = UUID.fromString((String) riders.get(1).get("id"));
        pingRider(riders.get(1), 12.9000, 77.5000);
        UUID farAway = createReadyOrder(customer, restaurant);
        jdbcTemplate.update(
                "UPDATE orders SET status = 'PICKED_UP', assigned_rider_id = ? WHERE id = ?",
                rider2Id, farAway);
        assertDelayReason(customer, farAway, "TRAFFIC_OR_DISTANCE");

        // Verify all 6 persisted in delay_classifications
        for (UUID id : List.of(unpaid, slowPrep, noRider, timedOut, riderOffline, farAway)) {
            Integer rows = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM delay_classifications WHERE order_id = ?", Integer.class, id);
            assertThat(rows).isGreaterThanOrEqualTo(1);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void askValidatesQuestionAndHandlesNullOrderId() {
        Map<String, Object> actors = seedActors(0, 0, 1);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);

        ResponseEntity<Map> invalid = ask(customer, Map.of("question", "   "));
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(invalid.getBody().get("code")).isEqualTo("VALIDATION_ERROR");

        ResponseEntity<Map> general = ask(customer, Map.of("question", "How do I track my order?"));
        assertThat(general.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(general.getBody().get("grounded")).isEqualTo(true);
        assertThat(general.getBody().get("order_id")).isNull();
        assertThat(general.getBody().get("delay_reason")).isEqualTo("NONE");
        assertThat((List<?>) general.getBody().get("tool_calls")).isEmpty();
    }

    private void assertDelayReason(Map<String, Object> customer, UUID orderId, String expectedReason) {
        ResponseEntity<Map> res = ask(customer, Map.of(
                "order_id", orderId.toString(),
                "question", "Why is my order delayed?"));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody().get("delay_reason")).isEqualTo(expectedReason);
        assertThat(res.getBody().get("grounded")).isEqualTo(true);
    }

    private ResponseEntity<Map> ask(Map<String, Object> actor, Map<String, Object> body) {
        return restTemplate.postForEntity(
                "/api/support/ask",
                new HttpEntity<>(body, bearer((String) actor.get("token"))),
                Map.class);
    }

    private UUID createPlacedOrder(Map<String, Object> customer, Map<String, Object> restaurant) {
        HttpHeaders cHeaders = bearer((String) customer.get("token"));
        cHeaders.set("Idempotency-Key", "sup-" + UUID.randomUUID());
        Map<String, Object> created = restTemplate.postForEntity(
                "/api/orders",
                new HttpEntity<>(Map.of(
                        "restaurant_id", restaurant.get("id"),
                        "items", List.of(Map.of("name", "Thali", "quantity", 1, "unit_price", 22000)),
                        "restaurant_location", Map.of("lat", REST_LAT, "lng", REST_LNG),
                        "delivery_location", Map.of("lat", 12.9780, "lng", 77.6010)
                ), cHeaders),
                Map.class).getBody();
        return UUID.fromString((String) created.get("id"));
    }

    private UUID createAcceptedOrder(Map<String, Object> customer, Map<String, Object> restaurant) {
        UUID orderId = createPlacedOrder(customer, restaurant);
        jdbcTemplate.update("UPDATE orders SET payment_status = 'SUCCEEDED' WHERE id = ?", orderId);
        jdbcTemplate.update("UPDATE payments SET status = 'SUCCEEDED' WHERE order_id = ?", orderId);
        restTemplate.postForEntity(
                "/api/orders/" + orderId + "/status",
                new HttpEntity<>(Map.of("status", "ACCEPTED"), bearer((String) restaurant.get("token"))),
                Map.class);
        return orderId;
    }

    private UUID createReadyOrder(Map<String, Object> customer, Map<String, Object> restaurant) {
        UUID orderId = createAcceptedOrder(customer, restaurant);
        restTemplate.postForEntity(
                "/api/orders/" + orderId + "/status",
                new HttpEntity<>(Map.of("status", "READY"), bearer((String) restaurant.get("token"))),
                Map.class);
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
    private Map<String, Object> seedActors(int riders, int restaurants, int customers) {
        return restTemplate.postForEntity("/api/eval/actors", Map.of(
                "riders", riders,
                "restaurants", restaurants,
                "customers", customers,
                "near", Map.of("lat", REST_LAT, "lng", REST_LNG),
                "rider_capacity", 2
        ), Map.class).getBody();
    }

    private static HttpHeaders bearer(String token) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        return h;
    }
}
