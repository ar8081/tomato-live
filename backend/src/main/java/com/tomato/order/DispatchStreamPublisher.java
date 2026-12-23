package com.tomato.order;

import java.util.Map;
import java.util.UUID;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
public class DispatchStreamPublisher {

    public static final String DISPATCH_STREAM = "stream:dispatch";

    private final StringRedisTemplate redisTemplate;

    public DispatchStreamPublisher(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public void publishReadyAfterCommit(UUID orderId, int attempt) {
        Runnable send = () -> redisTemplate.opsForStream().add(
                StreamRecords.string(Map.of(
                                "orderId", orderId.toString(),
                                "attempt", String.valueOf(attempt)))
                        .withStreamKey(DISPATCH_STREAM));

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }
}
