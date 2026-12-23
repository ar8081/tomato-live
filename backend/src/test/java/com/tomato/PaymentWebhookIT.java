package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

class PaymentWebhookIT extends TestcontainersBase {

    private static final String TEST_SECRET = randomHexSecret();

    @DynamicPropertySource
    static void webhookProps(DynamicPropertyRegistry registry) {
        registry.add("tomato.payment.webhook-secret", () -> TEST_SECRET);
        registry.add("tomato.payment.replay-window-seconds", () -> "300");
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void validSignatureMarksOrderPaidAndUnlocksAccept() {
        TestOrder o = createOrder(25000L);
        String body = webhookJson("evt_" + UUID.randomUUID(), "payment.succeeded", o.orderId, 25000L);
        long now = Instant.now().getEpochSecond();

        ResponseEntity<Map> res = sendWebhook(body, sign(TEST_SECRET, now, body));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody().get("received")).isEqualTo(true);
        assertThat(res.getBody().get("duplicate")).isEqualTo(false);

        ResponseEntity<Map> accepted = postStatus(o.orderId, o.restaurantToken, "ACCEPTED");
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(accepted.getBody().get("status")).isEqualTo("ACCEPTED");
        assertThat(accepted.getBody().get("payment_status")).isEqualTo("SUCCEEDED");
    }

    @Test
    void tamperedBodyAndWrongSecretReturn401InvalidSignature() {
        TestOrder o = createOrder(25000L);
        String original = webhookJson("evt_" + UUID.randomUUID(), "payment.succeeded", o.orderId, 25000L);
        String tampered = original + " ";
        long now = Instant.now().getEpochSecond();

        ResponseEntity<Map> tamperedRes = sendWebhook(tampered, sign(TEST_SECRET, now, original));
        assertThat(tamperedRes.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(tamperedRes.getBody().get("code")).isEqualTo("INVALID_SIGNATURE");

        ResponseEntity<Map> wrongSecretRes = sendWebhook(original, sign("wrong-test-signing-key", now, original));
        assertThat(wrongSecretRes.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(wrongSecretRes.getBody().get("code")).isEqualTo("INVALID_SIGNATURE");

        ResponseEntity<Map> malformedRes = sendWebhook(original, "bad-header");
        assertThat(malformedRes.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(malformedRes.getBody().get("code")).isEqualTo("INVALID_SIGNATURE");

        // Order must still reject accept
        assertThat(postStatus(o.orderId, o.restaurantToken, "ACCEPTED").getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void staleTimestampReturns401WebhookReplay() {
        TestOrder o = createOrder(25000L);
        String body = webhookJson("evt_" + UUID.randomUUID(), "payment.succeeded", o.orderId, 25000L);
        long staleTs = Instant.now().getEpochSecond() - 600;

        ResponseEntity<Map> res = sendWebhook(body, sign(TEST_SECRET, staleTs, body));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(res.getBody().get("code")).isEqualTo("WEBHOOK_REPLAY");
    }

    @Test
    void duplicateEventIdReturns200Idempotently() {
        TestOrder o = createOrder(25000L);
        String eventId = "evt_dup_" + UUID.randomUUID();
        String body = webhookJson(eventId, "payment.succeeded", o.orderId, 25000L);
        long now = Instant.now().getEpochSecond();

        ResponseEntity<Map> first = sendWebhook(body, sign(TEST_SECRET, now, body));
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getBody().get("duplicate")).isEqualTo(false);

        ResponseEntity<Map> second = sendWebhook(body, sign(TEST_SECRET, now, body));
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody().get("received")).isEqualTo(true);
        assertThat(second.getBody().get("duplicate")).isEqualTo(true);
    }

    @Test
    void amountMismatchReturns400AndDoesNotMarkPaid() {
        TestOrder o = createOrder(25000L);
        String body = webhookJson("evt_" + UUID.randomUUID(), "payment.succeeded", o.orderId, 100L);
        long now = Instant.now().getEpochSecond();

        ResponseEntity<Map> res = sendWebhook(body, sign(TEST_SECRET, now, body));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody().get("code")).isEqualTo("VALIDATION_ERROR");

        assertThat(postStatus(o.orderId, o.restaurantToken, "ACCEPTED").getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void paymentFailedKeepsOrderUnacceptable() {
        TestOrder o = createOrder(25000L);
        String body = webhookJson("evt_" + UUID.randomUUID(), "payment.failed", o.orderId, 25000L);
        long now = Instant.now().getEpochSecond();

        ResponseEntity<Map> res = sendWebhook(body, sign(TEST_SECRET, now, body));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody().get("received")).isEqualTo(true);

        ResponseEntity<Map> accept = postStatus(o.orderId, o.restaurantToken, "ACCEPTED");
        assertThat(accept.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(accept.getBody().get("code")).isEqualTo("PAYMENT_REQUIRED");
    }

    private ResponseEntity<Map> sendWebhook(String rawBody, String signature) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Signature", signature);
        return restTemplate.postForEntity(
                "/api/payments/webhook", new HttpEntity<>(rawBody, headers), Map.class);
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
    private TestOrder createOrder(long unitPrice) {
        Map<String, Object> actors = restTemplate.postForEntity("/api/eval/actors", Map.of(
                "riders", 0, "restaurants", 1, "customers", 1,
                "near", Map.of("lat", 12.9716, "lng", 77.5946), "rider_capacity", 2
        ), Map.class).getBody();
        Map<String, Object> r = ((List<Map<String, Object>>) actors.get("restaurants")).get(0);
        Map<String, Object> c = ((List<Map<String, Object>>) actors.get("customers")).get(0);

        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth((String) c.get("token"));
        h.set("Idempotency-Key", "pay-" + UUID.randomUUID());

        Map<String, Object> body = restTemplate.postForEntity(
                "/api/orders",
                new HttpEntity<>(Map.of(
                        "restaurant_id", r.get("id"),
                        "items", List.of(Map.of("name", "Thali", "quantity", 1, "unit_price", unitPrice)),
                        "delivery_location", Map.of("lat", 12.9780, "lng", 77.6010)
                ), h),
                Map.class).getBody();
        return new TestOrder((String) body.get("id"), (String) r.get("token"));
    }

    private static String webhookJson(String eventId, String type, String orderId, long amount) {
        return "{\"id\":\"" + eventId + "\",\"type\":\"" + type
                + "\",\"data\":{\"order_id\":\"" + orderId + "\",\"amount\":" + amount + "}}";
    }

    private static String sign(String secret, long timestamp, String rawBody) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String payload = timestamp + "." + rawBody;
            String hex = HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
            return "t=" + timestamp + ",v1=" + hex;
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String randomHexSecret() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private record TestOrder(String orderId, String restaurantToken) {
    }
}
