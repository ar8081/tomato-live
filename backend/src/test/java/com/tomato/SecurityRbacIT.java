package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class SecurityRbacIT extends TestcontainersBase {

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    @SuppressWarnings("unchecked")
    void protectedEndpointRejectsMissingAndInvalidJwtWith401Envelope() {
        ResponseEntity<Map> missing = restTemplate.getForEntity("/api/test/rider-only", Map.class);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(missing.getBody()).isNotNull();
        assertThat(missing.getBody().get("code")).isEqualTo("UNAUTHORIZED");
        assertThat(missing.getBody()).containsKey("message");

        HttpHeaders badHeaders = new HttpHeaders();
        badHeaders.setBearerAuth("not.a.valid.jwt");
        ResponseEntity<Map> invalid = restTemplate.exchange(
                "/api/test/rider-only", HttpMethod.GET, new HttpEntity<>(badHeaders), Map.class);
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(invalid.getBody()).isNotNull();
        assertThat(invalid.getBody().get("code")).isEqualTo("UNAUTHORIZED");
    }

    @Test
    @SuppressWarnings("unchecked")
    void protectedEndpointRejectsWrongRoleWith403Envelope() {
        Map<String, Object> seedRequest = Map.of(
                "riders", 1,
                "restaurants", 0,
                "customers", 1,
                "near", Map.of("lat", 12.9716, "lng", 77.5946),
                "rider_capacity", 2
        );
        ResponseEntity<Map> seeded = restTemplate.postForEntity("/api/eval/actors", seedRequest, Map.class);
        assertThat(seeded.getStatusCode()).isEqualTo(HttpStatus.OK);

        List<Map<String, Object>> customers = (List<Map<String, Object>>) seeded.getBody().get("customers");
        List<Map<String, Object>> riders = (List<Map<String, Object>>) seeded.getBody().get("riders");

        String customerToken = (String) customers.get(0).get("token");
        HttpHeaders customerHeaders = new HttpHeaders();
        customerHeaders.setBearerAuth(customerToken);
        ResponseEntity<Map> forbidden = restTemplate.exchange(
                "/api/test/rider-only", HttpMethod.GET, new HttpEntity<>(customerHeaders), Map.class);

        assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(forbidden.getBody()).isNotNull();
        assertThat(forbidden.getBody().get("code")).isEqualTo("FORBIDDEN");
        assertThat(forbidden.getBody()).containsKey("message");

        String riderToken = (String) riders.get(0).get("token");
        HttpHeaders riderHeaders = new HttpHeaders();
        riderHeaders.setBearerAuth(riderToken);
        ResponseEntity<Map> allowed = restTemplate.exchange(
                "/api/test/rider-only", HttpMethod.GET, new HttpEntity<>(riderHeaders), Map.class);

        assertThat(allowed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(allowed.getBody().get("principal")).isEqualTo(riders.get(0).get("id"));
    }
}
