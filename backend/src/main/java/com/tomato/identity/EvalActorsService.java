package com.tomato.identity;

import com.tomato.common.ApiException;
import com.tomato.common.ErrorCode;
import com.tomato.identity.EvalActorsDtos.ActorToken;
import com.tomato.identity.EvalActorsDtos.EvalActorsRequest;
import com.tomato.identity.EvalActorsDtos.EvalActorsResponse;
import com.tomato.identity.EvalActorsDtos.RiderActorToken;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EvalActorsService {

    private final ActorRepository actorRepository;
    private final JwtService jwtService;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;
    private final boolean evalHooksEnabled;

    public EvalActorsService(
            ActorRepository actorRepository,
            JwtService jwtService,
            PasswordEncoder passwordEncoder,
            Clock clock,
            @Value("${tomato.eval.hooks-enabled:false}") boolean evalHooksEnabled) {
        this.actorRepository = actorRepository;
        this.jwtService = jwtService;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
        this.evalHooksEnabled = evalHooksEnabled;
    }

    @Transactional
    public EvalActorsResponse seedActors(EvalActorsRequest request) {
        if (!evalHooksEnabled) {
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCode.FORBIDDEN, "Eval hooks are disabled");
        }

        Instant now = Instant.now(clock);
        int riderCapacity = request.effectiveRiderCapacity();
        double baseLat = request.near().lat();
        double baseLng = request.near().lng();
        // Hash one random password per batch so seeding 100+ eval actors stays fast.
        String batchHash = passwordEncoder.encode(UUID.randomUUID().toString());

        List<RiderActorToken> riders = new ArrayList<>(request.riders());
        for (int i = 0; i < request.riders(); i++) {
            UUID id = UUID.randomUUID();
            double offset = (i % 10) * 0.001;
            actorRepository.save(new Actor(
                    id, "rider-" + id + "@eval.local", batchHash, ActorRole.RIDER,
                    "Eval Rider " + (i + 1), riderCapacity, baseLat + offset, baseLng + offset, now));
            riders.add(new RiderActorToken(id, jwtService.issueToken(id, ActorRole.RIDER), riderCapacity));
        }

        List<ActorToken> restaurants = new ArrayList<>(request.restaurants());
        for (int i = 0; i < request.restaurants(); i++) {
            UUID id = UUID.randomUUID();
            actorRepository.save(new Actor(
                    id, "restaurant-" + id + "@eval.local", batchHash, ActorRole.RESTAURANT,
                    "Eval Restaurant " + (i + 1), 0, baseLat, baseLng, now));
            restaurants.add(new ActorToken(id, jwtService.issueToken(id, ActorRole.RESTAURANT)));
        }

        List<ActorToken> customers = new ArrayList<>(request.customers());
        for (int i = 0; i < request.customers(); i++) {
            UUID id = UUID.randomUUID();
            actorRepository.save(new Actor(
                    id, "customer-" + id + "@eval.local", batchHash, ActorRole.CUSTOMER,
                    "Eval Customer " + (i + 1), 0, baseLat, baseLng, now));
            customers.add(new ActorToken(id, jwtService.issueToken(id, ActorRole.CUSTOMER)));
        }

        return new EvalActorsResponse(riders, restaurants, customers);
    }
}
