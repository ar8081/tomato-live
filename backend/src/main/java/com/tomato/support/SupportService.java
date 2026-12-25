package com.tomato.support;

import com.tomato.common.ApiException;
import com.tomato.common.ErrorCode;
import com.tomato.identity.ActorPort;
import com.tomato.identity.ActorRole;
import com.tomato.identity.CurrentActor;
import com.tomato.order.OrderSupportPort;
import com.tomato.order.OrderSupportPort.SupportOrderSnapshot;
import com.tomato.support.SupportDtos.SupportAskRequest;
import com.tomato.support.SupportDtos.SupportAskResponse;
import com.tomato.support.SupportDtos.SupportToolCall;
import com.tomato.support.SupportTools.DelayAnalysisResult;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class SupportService {

    private static final Logger log = LoggerFactory.getLogger(SupportService.class);

    private final ActorPort actorPort;
    private final OrderSupportPort orderSupportPort;
    private final SupportTools supportTools;
    private final DeterministicLlmClient deterministicFallback;
    private final List<LlmClient> llmClients;
    private final String configuredProvider;

    public SupportService(
            ActorPort actorPort,
            OrderSupportPort orderSupportPort,
            SupportTools supportTools,
            DeterministicLlmClient deterministicFallback,
            List<LlmClient> llmClients,
            @Value("${tomato.support.llm-provider:none}") String configuredProvider) {
        this.actorPort = actorPort;
        this.orderSupportPort = orderSupportPort;
        this.supportTools = supportTools;
        this.deterministicFallback = deterministicFallback;
        this.llmClients = llmClients;
        this.configuredProvider = configuredProvider;
    }

    public SupportAskResponse ask(SupportAskRequest request) {
        CurrentActor caller = actorPort.currentActor();
        UUID orderId = request.orderId();

        if (orderId == null) {
            String answer = deterministicFallback.generateGroundedAnswer(request.question(), List.of());
            return new SupportAskResponse(
                    answer, null, true, DelayReason.NONE, List.of(), resolveProviderName());
        }

        Optional<SupportOrderSnapshot> orderOpt = orderSupportPort.findSupportSnapshot(orderId);
        if (orderOpt.isEmpty()) {
            Map<String, Object> missingOut = new LinkedHashMap<>();
            missingOut.put("found", false);
            missingOut.put("order_id", orderId.toString());
            List<SupportToolCall> toolCalls = List.of(new SupportToolCall("get_order_status", missingOut));
            String answer = deterministicFallback.generateGroundedAnswer(request.question(), toolCalls);
            return new SupportAskResponse(
                    answer, orderId, true, DelayReason.NONE, toolCalls, resolveProviderName());
        }

        SupportOrderSnapshot order = orderOpt.get();
        // Enforce authorization BEFORE running any tool or persisting delay analysis.
        boolean allowed = caller.role() == ActorRole.ADMIN
                || order.customerId().equals(caller.id())
                || order.restaurantId().equals(caller.id())
                || (order.assignedRiderId() != null && order.assignedRiderId().equals(caller.id()));
        if (!allowed) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "Access denied");
        }

        SupportToolCall statusCall = supportTools.getOrderStatus(order);
        SupportToolCall timelineCall = supportTools.getOrderTimeline(order);
        DelayAnalysisResult delayResult = supportTools.getDelayAnalysis(order);
        List<SupportToolCall> toolCalls = List.of(statusCall, timelineCall, delayResult.toolCall());

        LlmClient activeClient = selectClient();
        String provider = activeClient.providerName();
        String answer;
        try {
            answer = activeClient.generateGroundedAnswer(request.question(), toolCalls);
        } catch (Exception ex) {
            log.warn("LLM provider {} failed, falling back to deterministic executor: {}", provider, ex.getMessage());
            provider = deterministicFallback.providerName();
            answer = deterministicFallback.generateGroundedAnswer(request.question(), toolCalls);
        }

        return new SupportAskResponse(
                answer, orderId, true, delayResult.reason(), toolCalls, provider);
    }

    private LlmClient selectClient() {
        if (configuredProvider == null || configuredProvider.isBlank()
                || "none".equalsIgnoreCase(configuredProvider)) {
            return deterministicFallback;
        }
        return llmClients.stream()
                .filter(c -> c.providerName().equalsIgnoreCase(configuredProvider))
                .findFirst()
                .orElse(deterministicFallback);
    }

    private String resolveProviderName() {
        return selectClient().providerName();
    }
}
