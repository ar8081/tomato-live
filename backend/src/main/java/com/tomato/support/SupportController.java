package com.tomato.support;

import com.tomato.support.SupportDtos.SupportAskRequest;
import com.tomato.support.SupportDtos.SupportAskResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/support")
@Tag(name = "Support")
public class SupportController {

    private final SupportService supportService;

    public SupportController(SupportService supportService) {
        this.supportService = supportService;
    }

    @PostMapping("/ask")
    @Operation(summary = "Grounded AI support answering order status and delay questions via tool calls")
    public SupportAskResponse ask(@Valid @RequestBody SupportAskRequest request) {
        return supportService.ask(request);
    }
}
