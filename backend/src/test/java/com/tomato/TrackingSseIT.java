package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.order.OrderStatus;
import com.tomato.tracking.EtaCalculator;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

class TrackingSseIT extends TestcontainersBase {

    private static final double REST_LAT = 12.9716;
    private static final double REST_LNG = 77.5946;
    private static final double DELIV_LAT = 12.9900;
    private static final double DELIV_LNG = 77.6100;

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private EtaCalculator etaCalculator;

    @Autowired
    private ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @BeforeEach
    @AfterEach
    void clearGeoState() {
        redisTemplate.delete(List.of("riders:geo", "riders:last_seen"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void trackEmitsInitialSnapshotAndClosesForTerminalOrder() throws Exception {
        Map<String, Object> actors = seedActors(1, 1, 1);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);
        UUID orderId = createReadyOrder(customer, restaurant);

        // Cancel order to make it terminal.
        ResponseEntity<Map> cancelled = restTemplate.postForEntity(
                "/api/orders/" + orderId + "/status",
                new HttpEntity<>(Map.of("status", "CANCELLED"), bearer((String) customer.get("token"))),
                Map.class);
        assertThat(cancelled.getStatusCode()).isEqualTo(HttpStatus.OK);

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/orders/" + orderId + "/track"))
                .header("Authorization", "Bearer " + customer.get("token"))
                .header("Accept", "text/event-stream")
                .timeout(Duration.ofSeconds(6))
                .GET()
                .build();

        HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("Content-Type").orElse("")).contains("text/event-stream");

        String body = res.body();
        assertThat(body).contains("snapshot");
        String dataJson = extractFirstDataLine(body);
        assertThat(dataJson).isNotNull();

        Map<String, Object> event = objectMapper.readValue(dataJson, Map.class);
        assertThat(event.get("event")).isEqualTo("snapshot");
        assertThat(event.get("order_id")).isEqualTo(orderId.toString());
        assertThat(event.get("status")).isEqualTo("CANCELLED");
        assertThat(event.get("eta_seconds")).isNull();
        assertThat(Instant.parse((String) event.get("timestamp"))).isNotNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void trackEnforcesAuthOwnershipAndNotFound() throws Exception {
        Map<String, Object> actors = seedActors(1, 1, 2);
        List<Map<String, Object>> customers = (List<Map<String, Object>>) actors.get("customers");
        Map<String, Object> customer1 = customers.get(0);
        Map<String, Object> customer2 = customers.get(1);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);
        UUID orderId = createReadyOrder(customer1, restaurant);

        // Unauthenticated -> 401
        HttpResponse<String> unauth = httpClient.send(HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/orders/" + orderId + "/track"))
                .header("Accept", "text/event-stream")
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(unauth.statusCode()).isEqualTo(401);
        assertThat(objectMapper.readValue(unauth.body(), Map.class).get("code")).isEqualTo("UNAUTHORIZED");

        // Unrelated customer -> 403
        HttpResponse<String> forbidden = httpClient.send(HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/orders/" + orderId + "/track"))
                .header("Authorization", "Bearer " + customer2.get("token"))
                .header("Accept", "text/event-stream")
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(forbidden.statusCode()).isEqualTo(403);
        assertThat(objectMapper.readValue(forbidden.body(), Map.class).get("code")).isEqualTo("FORBIDDEN");

        // Unknown order -> 404
        HttpResponse<String> notFound = httpClient.send(HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/orders/" + UUID.randomUUID() + "/track"))
                .header("Authorization", "Bearer " + customer1.get("token"))
                .header("Accept", "text/event-stream")
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(notFound.statusCode()).isEqualTo(404);
        assertThat(objectMapper.readValue(notFound.body(), Map.class).get("code")).isEqualTo("NOT_FOUND");
    }

    @Test
    @SuppressWarnings("unchecked")
    void trackStreamsLiveStatusAndRiderLocationEvents() throws Exception {
        Map<String, Object> actors = seedActors(1, 1, 1);
        Map<String, Object> rider = ((List<Map<String, Object>>) actors.get("riders")).get(0);
        Map<String, Object> customer = ((List<Map<String, Object>>) actors.get("customers")).get(0);
        Map<String, Object> restaurant = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);

        UUID riderId = UUID.fromString((String) rider.get("id"));
        UUID orderId = createReadyOrder(customer, restaurant);
        UUID offerId = insertOffer(orderId, riderId);
        pingRider(rider, 12.9650, 77.5900);

        ResponseEntity<Map> accepted = restTemplate.postForEntity(
                "/api/riders/" + riderId + "/offers/" + offerId + "/accept",
                new HttpEntity<>(bearer((String) rider.get("token"))),
                Map.class);
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.OK);

        BlockingQueue<Map<String, Object>> events = new LinkedBlockingQueue<>();
        CompletableFuture<Void> streamDone = new CompletableFuture<>();

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/orders/" + orderId + "/track"))
                .header("Authorization", "Bearer " + customer.get("token"))
                .header("Accept", "text/event-stream")
                .GET()
                .build();

        HttpResponse<InputStream> response = httpClient.send(req, HttpResponse.BodyHandlers.ofInputStream());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("text/event-stream");

        Thread reader = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.startsWith("data:")) {
                        String json = line.substring(5).trim();
                        if (!json.isEmpty()) {
                            events.offer(objectMapper.readValue(json, Map.class));
                        }
                    }
                }
                streamDone.complete(null);
            } catch (Exception ex) {
                streamDone.completeExceptionally(ex);
            }
        });
        reader.setDaemon(true);
        reader.start();

        // 1. Initial snapshot
        Map<String, Object> snapshot = events.poll(5, TimeUnit.SECONDS);
        assertThat(snapshot).isNotNull();
        assertThat(snapshot.get("event")).isEqualTo("snapshot");
        assertThat(snapshot.get("status")).isEqualTo("READY");
        assertThat(snapshot.get("assigned_rider_id")).isEqualTo(riderId.toString());

        // 2. Rider GPS ping emits rider_location with non-null ETA
        pingRider(rider, 12.9710, 77.5940);
        Map<String, Object> locEvent = pollMatching(events, "rider_location", 5);
        assertThat(locEvent).isNotNull();
        assertThat(locEvent.get("rider_location")).isInstanceOf(Map.class);
        assertThat(((Number) locEvent.get("eta_seconds")).intValue()).isGreaterThanOrEqualTo(0);

        // 3. Status transitions emit status_updated and DELIVERED closes stream
        assertThat(restTemplate.postForEntity(
                "/api/orders/" + orderId + "/status",
                new HttpEntity<>(Map.of("status", "PICKED_UP"), bearer((String) rider.get("token"))),
                Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> pickedUp = pollMatching(events, "status_updated", 5);
        assertThat(pickedUp).isNotNull();
        assertThat(pickedUp.get("status")).isEqualTo("PICKED_UP");

        assertThat(restTemplate.postForEntity(
                "/api/orders/" + orderId + "/status",
                new HttpEntity<>(Map.of("status", "DELIVERED"), bearer((String) rider.get("token"))),
                Map.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> delivered = pollMatching(events, "status_updated", 5);
        assertThat(delivered).isNotNull();
        assertThat(delivered.get("status")).isEqualTo("DELIVERED");

        streamDone.get(5, TimeUnit.SECONDS);
    }

    @Test
    void etaCalculatorComputesAndDecreasesEtaAsRiderApproaches() {
        Integer readyFar = etaCalculator.computeEtaSeconds(
                OrderStatus.READY, 12.9500, 77.5800, REST_LAT, REST_LNG, DELIV_LAT, DELIV_LNG);
        Integer readyClose = etaCalculator.computeEtaSeconds(
                OrderStatus.READY, 12.9710, 77.5940, REST_LAT, REST_LNG, DELIV_LAT, DELIV_LNG);
        assertThat(readyFar).isNotNull().isPositive();
        assertThat(readyClose).isNotNull().isPositive();
        assertThat(readyFar).isGreaterThan(readyClose);

        Integer pickedUpFar = etaCalculator.computeEtaSeconds(
                OrderStatus.PICKED_UP, 12.9716, 77.5946, REST_LAT, REST_LNG, DELIV_LAT, DELIV_LNG);
        Integer pickedUpClose = etaCalculator.computeEtaSeconds(
                OrderStatus.PICKED_UP, 12.9880, 77.6080, REST_LAT, REST_LNG, DELIV_LAT, DELIV_LNG);
        assertThat(pickedUpFar).isNotNull().isGreaterThan(pickedUpClose);

        assertThat(etaCalculator.computeEtaSeconds(
                OrderStatus.PLACED, 12.9716, 77.5946, REST_LAT, REST_LNG, DELIV_LAT, DELIV_LNG)).isNull();
        assertThat(etaCalculator.computeEtaSeconds(
                OrderStatus.DELIVERED, 12.9900, 77.6100, REST_LAT, REST_LNG, DELIV_LAT, DELIV_LNG)).isNull();
    }

    private static Map<String, Object> pollMatching(
            BlockingQueue<Map<String, Object>> queue, String expectedEvent, long timeoutSeconds)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(timeoutSeconds);
        while (System.currentTimeMillis() < deadline) {
            long remaining = Math.max(50, deadline - System.currentTimeMillis());
            Map<String, Object> event = queue.poll(remaining, TimeUnit.MILLISECONDS);
            if (event != null && expectedEvent.equals(event.get("event"))) {
                return event;
            }
        }
        return null;
    }

    private static String extractFirstDataLine(String sseBody) {
        for (String line : sseBody.split("\\R")) {
            if (line.startsWith("data:")) {
                return line.substring(5).trim();
            }
        }
        return null;
    }

    private UUID insertOffer(UUID orderId, UUID riderId) {
        UUID offerId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO dispatch_offers (id, order_id, rider_id, status, attempt_number, expires_at, created_at) "
                        + "VALUES (?, ?, ?, 'PENDING', 1, now() + interval '30 seconds', now())",
                offerId, orderId, riderId);
        return offerId;
    }

    private UUID createReadyOrder(Map<String, Object> customer, Map<String, Object> restaurant) {
        HttpHeaders cHeaders = bearer((String) customer.get("token"));
        cHeaders.set("Idempotency-Key", "sse-" + UUID.randomUUID());
        Map<String, Object> created = restTemplate.postForEntity(
                "/api/orders",
                new HttpEntity<>(Map.of(
                        "restaurant_id", restaurant.get("id"),
                        "items", List.of(Map.of("name", "Samosa", "quantity", 2, "unit_price", 4000)),
                        "restaurant_location", Map.of("lat", REST_LAT, "lng", REST_LNG),
                        "delivery_location", Map.of("lat", DELIV_LAT, "lng", DELIV_LNG)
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
