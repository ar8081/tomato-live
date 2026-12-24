package com.tomato.dispatch;

import com.tomato.dispatch.DispatchDtos.AcceptOfferResponse;
import com.tomato.dispatch.DispatchDtos.RiderOffersResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/riders")
@Tag(name = "Dispatch")
public class DispatchController {

    private final DispatchService dispatchService;

    public DispatchController(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @GetMapping("/{id}/offers")
    @Operation(summary = "List active non-expired pending dispatch offers for a rider")
    public RiderOffersResponse listOffers(@PathVariable("id") UUID riderId) {
        return dispatchService.listActiveOffers(riderId);
    }

    @PostMapping("/{id}/offers/{offerId}/accept")
    @Operation(summary = "Atomically accept a pending dispatch offer (DB row locks + DB-clock expiry)")
    public AcceptOfferResponse acceptOffer(
            @PathVariable("id") UUID riderId,
            @PathVariable("offerId") UUID offerId) {
        return dispatchService.acceptOffer(riderId, offerId);
    }
}
