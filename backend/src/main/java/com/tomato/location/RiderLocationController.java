package com.tomato.location;

import com.tomato.location.LocationDtos.RiderLocationRequest;
import com.tomato.location.LocationDtos.RiderLocationResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/riders")
@Tag(name = "Riders")
public class RiderLocationController {

    private final RiderLocationService locationService;

    public RiderLocationController(RiderLocationService locationService) {
        this.locationService = locationService;
    }

    @PostMapping("/{id}/location")
    @Operation(summary = "Record high-frequency rider GPS location ping in Redis GEO")
    public RiderLocationResponse updateLocation(
            @PathVariable("id") UUID riderId,
            @Valid @RequestBody RiderLocationRequest request) {
        return locationService.recordPing(riderId, request);
    }
}
