package com.tomato.identity;

import java.util.UUID;

public record ActorSummary(UUID id, ActorRole role, Double homeLat, Double homeLng) {
}
