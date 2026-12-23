package com.tomato;

import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class TestSecurityProbeController {

    @GetMapping("/api/test/rider-only")
    @PreAuthorize("hasRole('RIDER')")
    public Map<String, Object> riderOnly(Authentication authentication) {
        return Map.of("principal", authentication.getName());
    }
}
