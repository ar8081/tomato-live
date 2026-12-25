package com.tomato.location;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LocationPort {

    List<NearbyRider> findNearestOnlineRiders(double lat, double lng, double radiusKm, int limit);

    Optional<RiderCoordinate> getRiderLocation(UUID riderId);

    boolean isRiderOnline(UUID riderId);

    int evictOfflineRiders();

    record NearbyRider(UUID riderId, double distanceKm, double lat, double lng) {
    }

    record RiderCoordinate(UUID riderId, double lat, double lng) {
    }
}
