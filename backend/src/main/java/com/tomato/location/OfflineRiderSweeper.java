package com.tomato.location;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class OfflineRiderSweeper {

    private static final Logger log = LoggerFactory.getLogger(OfflineRiderSweeper.class);

    private final RiderLocationService locationService;

    public OfflineRiderSweeper(RiderLocationService locationService) {
        this.locationService = locationService;
    }

    @Scheduled(fixedDelayString = "${tomato.location.cleanup-interval-ms:15000}")
    public void sweep() {
        int evicted = locationService.evictOfflineRiders();
        if (evicted > 0) {
            log.info("Evicted {} offline rider(s) from Redis GEO", evicted);
        }
    }
}
