package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

class OrderLifecycleIT extends TestcontainersBase {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @SuppressWarnings("unchecked")
    void createOrderReturnsPlacedWithPaiseTotalAndHistory() {
        Map<String, Object> actors = seedActors(0, 1, 1);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);

        HttpHeaders headers = bearer((String) customer.get("token"));
        headers.set("Idempotency-Key", "key-" + UUID.randomUUID());

        Map<String, Object> payload = Map.of(
                "restaurant_id", restaurant.get("id"),
                "items", List.of(
                        Map.of("name", "Masala Dosa", "quantity", 2, "unit_price", 15000),
                        Map.of("name", "Filter Coffee", "quantity", 1, "unit_price", 6000)),
                "delivery_location", Map.of("lat", 12.9780, "lng", 77.6010)
        );

        ResponseEntity<Map> res = restTemplate.postForEntity(
                "/api/orders", new HttpEntity<>(payload, headers), Map.class);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Map<String, Object> body = res.getBody();
        assertThat(body).isNotNull();
        UUID orderId = UUID.fromString((String) body.get("id"));
        assertThat(body.get("status")).isEqualTo("PLACED");
        assertThat(((Number) body.get("total")).longValue()).isEqualTo(36000L);
        assertThat(body.get("payment_status")).isEqualTo("PENDING");
        assertThat(Instant.parse((String) body.get("created_at"))).isNotNull();

        Integer historyCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM order_status_history WHERE order_id = ? AND to_status = 'PLACED'",
                Integer.class, orderId);
        assertThat(historyCount).isEqualTo(1);

        String paymentStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM payments WHERE order_id = ?",
                String.class, orderId);
        assertThat(paymentStatus).isEqualTo("PENDING");
    }

    @Test
    @SuppressWarnings("unchecked")
    void getOrderEnforcesOwnershipAndNotFound() {
        Map<String, Object> actors = seedActors(0, 1, 2);
        List<Map<String, Object>> customers = (List<Map<String, Object>>) actors.get("customers");
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);

        String c1Token = (String) customers.get(0).get("token");
        String c2Token = (String) customers.get(1).get("token");
        String r1Token = (String) restaurant.get("token");

        HttpHeaders headers = bearer(c1Token);
        headers.set("Idempotency-Key", "key-" + UUID.randomUUID());
        Map<String, Object> payload = Map.of(
                "restaurant_id", restaurant.get("id"),
                "items", List.of(Map.of("name", "Idli", "quantity", 1, "unit_price", 5000)),
                "delivery_location", Map.of("lat", 12.9780, "lng", 77.6010)
        );
        ResponseEntity<Map> created = restTemplate.postForEntity(
                "/api/orders", new HttpEntity<>(payload, headers), Map.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String orderId = (String) created.getBody().get("id");

        assertThat(restTemplate.exchange(
                "/api/orders/" + orderId, HttpMethod.GET, new HttpEntity<>(bearer(c1Token)), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(restTemplate.exchange(
                "/api/orders/" + orderId, HttpMethod.GET, new HttpEntity<>(bearer(r1Token)), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> forbidden = restTemplate.exchange(
                "/api/orders/" + orderId, HttpMethod.GET, new HttpEntity<>(bearer(c2Token)), Map.class);
        assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(forbidden.getBody().get("code")).isEqualTo("FORBIDDEN");

        ResponseEntity<Map> notFound = restTemplate.exchange(
                "/api/orders/" + UUID.randomUUID(), HttpMethod.GET, new HttpEntity<>(bearer(c1Token)), Map.class);
        assertThat(notFound.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notFound.getBody().get("code")).isEqualTo("NOT_FOUND");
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
