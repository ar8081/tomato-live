package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {
        "tomato.rate-limit.enabled=true",
        "tomato.rate-limit.requests-per-minute=3"
})
class RateLimitIT extends TestcontainersBase {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @BeforeEach
    void clearRateLimitKeys() {
        Set<String> keys = redisTemplate.keys("ratelimit:*");
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    @Test
    void requestsExceedingLimitReturn429WithRetryAfter() {
        String clientIp = "203.0.113.10";
        for (int i = 0; i < 3; i++) {
            ResponseEntity<Map> ok = callEvalActors(clientIp);
            assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        }

        ResponseEntity<Map> limited = callEvalActors(clientIp);
        assertThat(limited.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(limited.getBody()).isNotNull();
        assertThat(limited.getBody().get("code")).isEqualTo("RATE_LIMITED");

        String retryAfter = limited.getHeaders().getFirst("Retry-After");
        assertThat(retryAfter).isNotNull();
        assertThat(Long.parseLong(retryAfter)).isGreaterThanOrEqualTo(1L);
    }

    @Test
    void healthAndWebhookBypassRateLimiter() {
        String clientIp = "203.0.113.20";
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Forwarded-For", clientIp);

        for (int i = 0; i < 6; i++) {
            ResponseEntity<Map> health = restTemplate.exchange(
                    "/api/health", HttpMethod.GET, new HttpEntity<>(headers), Map.class);
            assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        }

        HttpHeaders webhookHeaders = new HttpHeaders();
        webhookHeaders.set("X-Forwarded-For", clientIp);
        webhookHeaders.setContentType(MediaType.APPLICATION_JSON);
        webhookHeaders.set("X-Signature", "t=1,v1=deadbeef");
        for (int i = 0; i < 6; i++) {
            ResponseEntity<Map> webhook = restTemplate.postForEntity(
                    "/api/payments/webhook", new HttpEntity<>("{}", webhookHeaders), Map.class);
            assertThat(webhook.getStatusCode()).isNotEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        }
    }

    @Test
    void differentClientsHaveIndependentBuckets() {
        String clientA = "203.0.113.30";
        String clientB = "203.0.113.31";

        for (int i = 0; i < 3; i++) {
            assertThat(callEvalActors(clientA).getStatusCode()).isEqualTo(HttpStatus.OK);
        }
        assertThat(callEvalActors(clientA).getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        // Separate client is unaffected.
        assertThat(callEvalActors(clientB).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<Map> callEvalActors(String clientIp) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Forwarded-For", clientIp);
        return restTemplate.postForEntity(
                "/api/eval/actors",
                new HttpEntity<>(Map.of(
                        "riders", 0,
                        "restaurants", 0,
                        "customers", 0,
                        "near", Map.of("lat", 12.9716, "lng", 77.5946)
                ), headers),
                Map.class);
    }
}
