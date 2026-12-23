package com.tomato.identity;

import com.tomato.identity.EvalActorsDtos.EvalActorsRequest;
import com.tomato.identity.EvalActorsDtos.EvalActorsResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class EvalActorsController {

    private final EvalActorsService evalActorsService;

    public EvalActorsController(EvalActorsService evalActorsService) {
        this.evalActorsService = evalActorsService;
    }

    @PostMapping("/api/eval/actors")
    public EvalActorsResponse seedActors(@Valid @RequestBody EvalActorsRequest request) {
        return evalActorsService.seedActors(request);
    }
}
