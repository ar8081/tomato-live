package com.tomato.dispatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class DispatchTimeoutSweeper {

    private static final Logger log = LoggerFactory.getLogger(DispatchTimeoutSweeper.class);

    private final DispatchService dispatchService;

    public DispatchTimeoutSweeper(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @Scheduled(fixedDelayString = "${tomato.dispatch.sweeper-interval-ms:5000}")
    public void sweep() {
        int expired = dispatchService.sweepExpiredOffers();
        if (expired > 0) {
            log.info("Expired {} stale dispatch offer(s) and re-enqueued eligible orders", expired);
        }
    }
}
