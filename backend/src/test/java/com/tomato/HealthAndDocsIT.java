package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class HealthAndDocsIT extends TestcontainersBase {

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void healthReturnsUpWithUtcTimestamp() {
        ResponseEntity<Map> response = restTemplate.getForEntity("/api/health", Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("status")).isEqualTo("UP");
        String timestamp = (String) response.getBody().get("timestamp");
        assertThat(timestamp).endsWith("Z");
        assertThat(Instant.parse(timestamp)).isNotNull();
    }

    @Test
    void swaggerDocsAndOpenApiJsonAreAccessible() {
        ResponseEntity<String> openApiResponse = restTemplate.getForEntity("/v3/api-docs", String.class);
        assertThat(openApiResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(openApiResponse.getBody()).contains("bearerAuth");

        ResponseEntity<String> docsResponse = restTemplate.getForEntity("/docs", String.class);
        assertThat(docsResponse.getStatusCode().is2xxSuccessful() || docsResponse.getStatusCode().is3xxRedirection())
                .isTrue();
    }
}
