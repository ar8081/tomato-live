package com.tomato.identity;

import com.tomato.common.ApiException;
import com.tomato.common.ErrorCode;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

@Service
public class ActorPortService implements ActorPort {

    private final ActorRepository actorRepository;
    private final JdbcTemplate jdbcTemplate;

    public ActorPortService(ActorRepository actorRepository, JdbcTemplate jdbcTemplate) {
        this.actorRepository = actorRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public CurrentActor currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getCredentials() instanceof CurrentActor actor)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHORIZED, "Authentication required");
        }
        return actor;
    }

    @Override
    public Optional<ActorSummary> findActor(UUID actorId) {
        return actorRepository.findById(actorId)
                .map(a -> new ActorSummary(a.getId(), a.getRole(), a.getHomeLat(), a.getHomeLng()));
    }

    @Override
    public void decrementActiveOrderCount(UUID riderId) {
        jdbcTemplate.update(
                "UPDATE actors SET active_order_count = GREATEST(active_order_count - 1, 0) WHERE id = ?",
                riderId);
    }

    @Override
    public void setRiderOnline(UUID riderId, boolean online) {
        jdbcTemplate.update(
                "UPDATE actors SET is_online = ? WHERE id = ? AND is_online <> ?",
                online, riderId, online);
    }

    @Override
    public void markRidersOffline(Collection<UUID> riderIds) {
        if (riderIds == null || riderIds.isEmpty()) {
            return;
        }
        String placeholders = String.join(",", Collections.nCopies(riderIds.size(), "?"));
        jdbcTemplate.update(
                "UPDATE actors SET is_online = FALSE WHERE id IN (" + placeholders + ")",
                riderIds.toArray());
    }

    @Override
    public List<UUID> findAvailableRiderIds(Collection<UUID> candidateIds) {
        if (candidateIds == null || candidateIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", Collections.nCopies(candidateIds.size(), "?"));
        return jdbcTemplate.query(
                "SELECT id FROM actors "
                        + "WHERE id IN (" + placeholders + ") "
                        + "AND role = 'RIDER' AND is_online = TRUE AND active_order_count < capacity",
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                candidateIds.toArray());
    }
}
