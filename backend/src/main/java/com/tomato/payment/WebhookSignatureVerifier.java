package com.tomato.payment;

import com.tomato.common.ApiException;
import com.tomato.common.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class WebhookSignatureVerifier {

    private static final String HMAC_ALGO = "HmacSHA256";

    private final String webhookSecret;
    private final long replayWindowSeconds;
    private final Clock clock;

    public WebhookSignatureVerifier(
            @Value("${tomato.payment.webhook-secret:}") String webhookSecret,
            @Value("${tomato.payment.replay-window-seconds:300}") long replayWindowSeconds,
            Clock clock) {
        this.webhookSecret = webhookSecret;
        this.replayWindowSeconds = replayWindowSeconds;
        this.clock = clock;
    }

    public void verify(String signatureHeader, byte[] rawBody) {
        if (webhookSecret == null || webhookSecret.isBlank()) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR,
                    "PAYMENT_WEBHOOK_SECRET is not configured");
        }
        ParsedSignature parsed = parseHeader(signatureHeader);

        long nowEpoch = Instant.now(clock).getEpochSecond();
        if (Math.abs(nowEpoch - parsed.timestampSeconds()) > replayWindowSeconds) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.WEBHOOK_REPLAY,
                    "Webhook timestamp is outside the allowed replay window");
        }

        byte[] expected = computeHmac(webhookSecret, parsed.timestampSeconds(), rawBody);
        byte[] actual = decodeHex(parsed.v1Hex());
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.INVALID_SIGNATURE,
                    "Invalid webhook signature");
        }
    }

    private ParsedSignature parseHeader(String header) {
        if (header == null || header.isBlank()) {
            throw invalidSignature();
        }
        Long timestamp = null;
        String v1 = null;
        for (String part : header.split(",")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length != 2) {
                continue;
            }
            if ("t".equals(kv[0].trim())) {
                try {
                    timestamp = Long.parseLong(kv[1].trim());
                } catch (NumberFormatException ex) {
                    throw invalidSignature();
                }
            } else if ("v1".equals(kv[0].trim())) {
                v1 = kv[1].trim();
            }
        }
        if (timestamp == null || v1 == null || v1.isBlank()) {
            throw invalidSignature();
        }
        return new ParsedSignature(timestamp, v1);
    }

    private byte[] computeHmac(String secret, long timestampSeconds, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGO);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGO));
            mac.update((timestampSeconds + ".").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(rawBody);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256", ex);
        }
    }

    private byte[] decodeHex(String hex) {
        try {
            return HexFormat.of().parseHex(hex);
        } catch (IllegalArgumentException ex) {
            throw invalidSignature();
        }
    }

    private static ApiException invalidSignature() {
        return new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.INVALID_SIGNATURE, "Invalid webhook signature");
    }

    private record ParsedSignature(long timestampSeconds, String v1Hex) {
    }
}
