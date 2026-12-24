package com.tomato.identity;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

public interface ActorPort {

    CurrentActor currentActor();

    Optional<ActorSummary> findActor(UUID actorId);

    void decrementActiveOrderCount(UUID riderId);

    void setRiderOnline(UUID riderId, boolean online);

    void markRidersOffline(Collection<UUID> riderIds);
}
