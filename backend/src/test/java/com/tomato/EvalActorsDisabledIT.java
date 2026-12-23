package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "tomato.eval.hooks-enabled=false")
class EvalActorsDisabledIT extends TestcontainersBase {

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void evalActorsReturns403WhenDisabled() {
        Map<String, Object> request = Map.of(
                "riders", 1,
                "restaurants", 1,
                "customers", 1,
                "near", Map.of("lat", 12.9716, "lng", 77.5946),
                "rider_capacity", 2
        );

        ResponseEntity<Map> response = restTemplate.postForEntity("/api/eval/actors", request, Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("code")).isEqualTo("FORBIDDEN");
    }
}
