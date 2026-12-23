package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

class EvalActorsIT extends TestcontainersBase {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @SuppressWarnings("unchecked")
    void evalActorsSeedsActorsAndReturnsValidJwtTokens() {
        Map<String, Object> request = Map.of(
                "riders", 2,
                "restaurants", 1,
                "customers", 1,
                "near", Map.of("lat", 12.9716, "lng", 77.5946)
                // Intentionally omit rider_capacity to verify default = 2
        );

        ResponseEntity<Map> response = restTemplate.postForEntity("/api/eval/actors", request, Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> body = response.getBody();
        assertThat(body).isNotNull();

        List<Map<String, Object>> riders = (List<Map<String, Object>>) body.get("riders");
        List<Map<String, Object>> restaurants = (List<Map<String, Object>>) body.get("restaurants");
        List<Map<String, Object>> customers = (List<Map<String, Object>>) body.get("customers");

        assertThat(riders).hasSize(2);
        assertThat(restaurants).hasSize(1);
        assertThat(customers).hasSize(1);

        for (Map<String, Object> rider : riders) {
            assertThat(UUID.fromString((String) rider.get("id"))).isNotNull();
            assertThat((String) rider.get("token")).isNotBlank();
            assertThat(rider.get("capacity")).isEqualTo(2);
        }
        assertThat(UUID.fromString((String) restaurants.get(0).get("id"))).isNotNull();
        assertThat((String) restaurants.get(0).get("token")).isNotBlank();
        assertThat(UUID.fromString((String) customers.get(0).get("id"))).isNotNull();
        assertThat((String) customers.get(0).get("token")).isNotBlank();
    }

    @Test
    void evalActorsInvalidRequestReturnsValidationErrorEnvelope() {
        Map<String, Object> badRequest = Map.of(
                "riders", -1,
                "restaurants", 1,
                "customers", 1
        );

        ResponseEntity<Map> response = restTemplate.postForEntity("/api/eval/actors", badRequest, Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("code")).isEqualTo("VALIDATION_ERROR");
        assertThat(response.getBody()).containsKey("message");
    }

    @Test
    void contextLoadsWithFlywaySchemaValidation() {
        List<String> indexes = jdbcTemplate.queryForList(
                "SELECT indexname FROM pg_indexes WHERE tablename = 'dispatch_offers'",
                String.class);

        assertThat(indexes).contains(
                "uq_dispatch_one_pending_per_order",
                "uq_dispatch_one_accepted_per_order");
    }
}
