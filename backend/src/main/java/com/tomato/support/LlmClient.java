package com.tomato.support;

import com.tomato.support.SupportDtos.SupportToolCall;
import java.util.List;

public interface LlmClient {

    String providerName();

    String generateGroundedAnswer(String question, List<SupportToolCall> toolCalls);
}
