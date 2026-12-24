package com.tomato.dispatch;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
public class DispatchStreamConsumer implements SmartLifecycle {

    public static final String CONSUMER_GROUP = "dispatch-group";

    private static final Logger log = LoggerFactory.getLogger(DispatchStreamConsumer.class);

    private final StringRedisTemplate redisTemplate;
    private final DispatchService dispatchService;
    private final String consumerName = "worker-" + UUID.randomUUID().toString().substring(0, 8);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private Thread workerThread;

    public DispatchStreamConsumer(StringRedisTemplate redisTemplate, DispatchService dispatchService) {
        this.redisTemplate = redisTemplate;
        this.dispatchService = dispatchService;
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        ensureConsumerGroup();
        workerThread = new Thread(this::pollLoop, "dispatch-stream-consumer");
        workerThread.setDaemon(true);
        workerThread.start();
    }

    @Override
    public void stop() {
        running.set(false);
        if (workerThread != null) {
            workerThread.interrupt();
            try {
                workerThread.join(2000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    private void ensureConsumerGroup() {
        try {
            redisTemplate.opsForStream().createGroup(
                    DispatchService.DISPATCH_STREAM, ReadOffset.from("0"), CONSUMER_GROUP);
        } catch (Exception ex) {
            String message = ex.getMessage() != null ? ex.getMessage() : "";
            Throwable cause = ex.getCause();
            String causeMessage = cause != null && cause.getMessage() != null ? cause.getMessage() : "";
            if (!message.contains("BUSYGROUP") && !causeMessage.contains("BUSYGROUP")) {
                log.warn("Could not initialize Redis consumer group {}: {}", CONSUMER_GROUP, message);
            }
        }
    }

    private void pollLoop() {
        Consumer consumer = Consumer.from(CONSUMER_GROUP, consumerName);
        StreamReadOptions readOptions = StreamReadOptions.empty().count(10).block(Duration.ofMillis(300));
        StreamOffset<String> offset = StreamOffset.create(DispatchService.DISPATCH_STREAM, ReadOffset.lastConsumed());

        while (running.get() && !Thread.currentThread().isInterrupted()) {
            try {
                List<MapRecord<String, Object, Object>> records =
                        redisTemplate.opsForStream().read(consumer, readOptions, offset);
                if (records == null || records.isEmpty()) {
                    continue;
                }
                for (MapRecord<String, Object, Object> record : records) {
                    processRecord(record);
                }
            } catch (Exception ex) {
                if (!running.get() || Thread.currentThread().isInterrupted()) {
                    break;
                }
                log.warn("Dispatch stream poll error: {}", ex.getMessage());
                sleepQuietly(300);
            }
        }
    }

    private void processRecord(MapRecord<String, Object, Object> record) {
        Map<Object, Object> value = record.getValue();
        try {
            Object orderIdRaw = value.get("orderId");
            if (orderIdRaw != null) {
                UUID orderId = UUID.fromString(String.valueOf(orderIdRaw));
                int attempt = value.get("attempt") != null
                        ? Integer.parseInt(String.valueOf(value.get("attempt")))
                        : 1;
                dispatchService.tryCreateOffer(orderId, attempt);
            }
        } catch (Exception ex) {
            log.error("Failed processing dispatch stream record {}: {}", record.getId(), ex.getMessage());
        } finally {
            // Acknowledge without deleting so stream history remains intact for inspection/tests.
            redisTemplate.opsForStream().acknowledge(DispatchService.DISPATCH_STREAM, CONSUMER_GROUP, record.getId());
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
