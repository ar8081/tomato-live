package com.tomato.tracking;

import com.tomato.order.OrderStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class EtaCalculator {

    private static final double EARTH_RADIUS_KM = 6371.0;

    private final double avgSpeedKmh;

    public EtaCalculator(@Value("${tomato.tracking.eta-avg-speed-kmh:25}") double avgSpeedKmh) {
        this.avgSpeedKmh = avgSpeedKmh > 0 ? avgSpeedKmh : 25.0;
    }

    public Integer computeEtaSeconds(
            OrderStatus status,
            double riderLat,
            double riderLng,
            double restaurantLat,
            double restaurantLng,
            double deliveryLat,
            double deliveryLng) {
        double distanceKm;
        if (status == OrderStatus.READY) {
            distanceKm = haversineKm(riderLat, riderLng, restaurantLat, restaurantLng)
                    + haversineKm(restaurantLat, restaurantLng, deliveryLat, deliveryLng);
        } else if (status == OrderStatus.PICKED_UP) {
            distanceKm = haversineKm(riderLat, riderLng, deliveryLat, deliveryLng);
        } else {
            return null;
        }
        return (int) Math.max(0L, Math.round((distanceKm / avgSpeedKmh) * 3600.0));
    }

    public static double haversineKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return EARTH_RADIUS_KM * c;
    }
}
