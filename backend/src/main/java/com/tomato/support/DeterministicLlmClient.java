package com.tomato.support;

import com.tomato.support.SupportDtos.SupportToolCall;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class DeterministicLlmClient implements LlmClient {

    public static final String PROVIDER_NAME = "deterministic-fallback";

    @Override
    public String providerName() {
        return PROVIDER_NAME;
    }

    @Override
    public String generateGroundedAnswer(String question, List<SupportToolCall> toolCalls) {
        if (toolCalls.isEmpty()) {
            return "Please include your order_id so I can check live status, timeline, and delay details.";
        }

        Map<String, Object> statusOut = findToolOutput(toolCalls, "get_order_status");
        if (statusOut != null && Boolean.FALSE.equals(statusOut.get("found"))) {
            return "Order " + statusOut.get("order_id")
                    + " was not found. Please verify the order ID and try again.";
        }

        StringBuilder sb = new StringBuilder();
        if (statusOut != null) {
            sb.append("Order ").append(statusOut.get("order_id"))
                    .append(" is currently ").append(statusOut.get("status"))
                    .append(" (payment: ").append(statusOut.get("payment_status")).append(")");
            Object riderId = statusOut.get("assigned_rider_id");
            if (riderId != null) {
                sb.append(", assigned to rider ").append(riderId);
            }
            sb.append(".");
        }

        Map<String, Object> delayOut = findToolOutput(toolCalls, "get_delay_analysis");
        if (delayOut != null) {
            String reason = String.valueOf(delayOut.get("delay_reason"));
            if (!DelayReason.NONE.name().equals(reason)) {
                sb.append(" Detected delay reason: ").append(reason).append(" — ")
                        .append(explainReason(reason)).append(".");
            } else {
                sb.append(" No delay issues are currently detected.");
            }
        }
        return sb.toString();
    }

    private static Map<String, Object> findToolOutput(List<SupportToolCall> toolCalls, String name) {
        for (SupportToolCall tc : toolCalls) {
            if (name.equals(tc.tool())) {
                return tc.output();
            }
        }
        return null;
    }

    private static String explainReason(String reason) {
        return switch (reason) {
            case "PAYMENT_PENDING" -> "awaiting payment confirmation before the restaurant can accept";
            case "RESTAURANT_PREP_DELAY" -> "the restaurant has exceeded the normal preparation window";
            case "NO_RIDER_AVAILABLE" -> "waiting for a nearby free online rider";
            case "DISPATCH_TIMEOUT_RETRY" -> "previous rider offer timed out and dispatch is retrying";
            case "RIDER_OFFLINE" -> "the assigned rider has not sent a recent GPS location update";
            case "TRAFFIC_OR_DISTANCE" -> "the assigned rider is still far from the delivery location";
            default -> "no active delay";
        };
    }
}
