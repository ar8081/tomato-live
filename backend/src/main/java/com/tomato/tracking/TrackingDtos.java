package com.tomato.tracking;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

public final class TrackingDtos {

    private TrackingDtos() {
    }

    public record LatLng(double lat, double lng) {
    }

    public record TrackingEvent(
            String event,
            @JsonProperty("order_id") UUID orderId,
            String status,
            @JsonProperty("assigned_rider_id") UUID assignedRiderId,
            @JsonProperty("rider_location") LatLng riderLocation,
            @JsonProperty("eta_seconds") Integer etaSeconds,
            Instant timestamp
    ) {
    }
}
