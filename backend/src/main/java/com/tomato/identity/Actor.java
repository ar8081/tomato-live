package com.tomato.identity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "actors")
public class Actor {

    @Id
    private UUID id;

    @Column(nullable = false, unique = true)
    private String email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ActorRole role;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Column(nullable = false)
    private int capacity;

    @Column(name = "active_order_count", nullable = false)
    private int activeOrderCount;

    @Column(name = "home_lat")
    private Double homeLat;

    @Column(name = "home_lng")
    private Double homeLng;

    @Column(name = "is_online", nullable = false)
    private boolean online;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Actor() {
    }

    public Actor(
            UUID id,
            String email,
            String passwordHash,
            ActorRole role,
            String displayName,
            int capacity,
            Double homeLat,
            Double homeLng,
            Instant createdAt) {
        this.id = id;
        this.email = email;
        this.passwordHash = passwordHash;
        this.role = role;
        this.displayName = displayName;
        this.capacity = capacity;
        this.activeOrderCount = 0;
        this.homeLat = homeLat;
        this.homeLng = homeLng;
        this.online = false;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public ActorRole getRole() {
        return role;
    }

    public String getDisplayName() {
        return displayName;
    }

    public int getCapacity() {
        return capacity;
    }

    public int getActiveOrderCount() {
        return activeOrderCount;
    }

    public Double getHomeLat() {
        return homeLat;
    }

    public Double getHomeLng() {
        return homeLng;
    }

    public boolean isOnline() {
        return online;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
