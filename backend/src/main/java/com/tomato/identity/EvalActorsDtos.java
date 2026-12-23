package com.tomato.identity;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

public final class EvalActorsDtos {

    private EvalActorsDtos() {
    }

    public record NearPoint(
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") Double lat,
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") Double lng) {
    }

    public record EvalActorsRequest(
            @NotNull @Min(0) @Max(500) Integer riders,
            @NotNull @Min(0) @Max(100) Integer restaurants,
            @NotNull @Min(0) @Max(500) Integer customers,
            @NotNull @Valid NearPoint near,
            @JsonProperty("rider_capacity") @Min(1) @Max(10) Integer riderCapacity) {

        public int effectiveRiderCapacity() {
            return riderCapacity != null ? riderCapacity : 2;
        }
    }

    public record RiderActorToken(UUID id, String token, int capacity) {
    }

    public record ActorToken(UUID id, String token) {
    }

    public record EvalActorsResponse(
            List<RiderActorToken> riders,
            List<ActorToken> restaurants,
            List<ActorToken> customers) {
    }
}
