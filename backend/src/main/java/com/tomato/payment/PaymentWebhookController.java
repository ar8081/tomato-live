package com.tomato.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.common.ApiException;
import com.tomato.common.ErrorCode;
import com.tomato.payment.PaymentWebhookDtos.PaymentWebhookAck;
import com.tomato.payment.PaymentWebhookDtos.PaymentWebhookRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.io.IOException;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PaymentWebhookController {

    private final WebhookSignatureVerifier signatureVerifier;
    private final PaymentWebhookService webhookService;
    private final ObjectMapper objectMapper;
    private final Validator validator;

    public PaymentWebhookController(
            WebhookSignatureVerifier signatureVerifier,
            PaymentWebhookService webhookService,
            ObjectMapper objectMapper,
            Validator validator) {
        this.signatureVerifier = signatureVerifier;
        this.webhookService = webhookService;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    @PostMapping("/api/payments/webhook")
    public PaymentWebhookAck handleWebhook(
            @RequestHeader(value = "X-Signature", required = false) String signatureHeader,
            @RequestBody byte[] rawBody) {
        // Verify HMAC over exact raw request body bytes BEFORE parsing JSON.
        signatureVerifier.verify(signatureHeader, rawBody);

        PaymentWebhookRequest event;
        try {
            event = objectMapper.readValue(rawBody, PaymentWebhookRequest.class);
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR, "Invalid webhook JSON payload");
        }

        Set<ConstraintViolation<PaymentWebhookRequest>> violations = validator.validate(event);
        if (!violations.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                    violations.iterator().next().getMessage());
        }

        return webhookService.processEvent(event);
    }
}
