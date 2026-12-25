package com.tomato.support;

import com.tomato.order.OrderSupportPort;
import com.tomato.order.OrderSupportPort.OrderTimelineEntry;
import com.tomato.order.OrderSupportPort.SupportOrderSnapshot;
import com.tomato.support.DelayClassifier.DelayAnalysis;
import com.tomato.support.SupportDtos.SupportToolCall;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class SupportTools {

    private final OrderSupportPort orderSupportPort;
    private final DelayClassifier delayClassifier;

    public SupportTools(OrderSupportPort orderSupportPort, DelayClassifier delayClassifier) {
        this.orderSupportPort = orderSupportPort;
        this.delayClassifier = delayClassifier;
    }

    public SupportToolCall getOrderStatus(SupportOrderSnapshot order) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("found", true);
        out.put("order_id", order.id().toString());
        out.put("status", order.status().name());
        out.put("payment_status", order.paymentStatus().name());
        out.put("assigned_rider_id", order.assignedRiderId() != null ? order.assignedRiderId().toString() : null);
        out.put("total", order.totalMinor());
        out.put("created_at", order.createdAt().toString());
        out.put("updated_at", order.updatedAt().toString());
        out.put("ready_at", order.readyAt() != null ? order.readyAt().toString() : null);
        out.put("picked_up_at", order.pickedUpAt() != null ? order.pickedUpAt().toString() : null);
        out.put("delivered_at", order.deliveredAt() != null ? order.deliveredAt().toString() : null);
        return new SupportToolCall("get_order_status", out);
    }

    public SupportToolCall getOrderTimeline(SupportOrderSnapshot order) {
        List<OrderTimelineEntry> entries = orderSupportPort.findOrderTimeline(order.id());
        List<Map<String, Object>> transitions = new ArrayList<>(entries.size());
        for (OrderTimelineEntry entry : entries) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("from_status", entry.fromStatus());
            item.put("to_status", entry.toStatus());
            item.put("reason", entry.reason());
            item.put("created_at", entry.createdAt().toString());
            transitions.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("order_id", order.id().toString());
        out.put("transitions", transitions);
        return new SupportToolCall("get_order_timeline", out);
    }

    public DelayAnalysisResult getDelayAnalysis(SupportOrderSnapshot order) {
        DelayAnalysis analysis = delayClassifier.classifyAndPersist(order);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("order_id", order.id().toString());
        out.put("delay_reason", analysis.reason().name());
        out.put("evidence", analysis.evidence());
        return new DelayAnalysisResult(analysis.reason(), new SupportToolCall("get_delay_analysis", out));
    }

    public record DelayAnalysisResult(DelayReason reason, SupportToolCall toolCall) {
    }
}
