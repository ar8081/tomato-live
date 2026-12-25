package com.tomato.tracking;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Tracking")
public class TrackingController {

    private final TrackingSseService trackingSseService;

    public TrackingController(TrackingSseService trackingSseService) {
        this.trackingSseService = trackingSseService;
    }

    @GetMapping(value = "/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Live order tracking SSE stream (snapshot, status, rider location, ETA)")
    public SseEmitter track(@PathVariable("id") UUID orderId) {
        return trackingSseService.subscribe(orderId);
    }
}
