package com.tomato.identity;

import java.util.UUID;

public record CurrentActor(UUID id, ActorRole role) {
}
