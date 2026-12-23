package com.tomato.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "orders")
public class OrderEntity {

    @Id
    private UUID id;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "restaurant_id", nullable = false)
    private UUID restaurantId;

    @Column(name = "assigned_rider_id")
    private UUID assignedRiderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false)
    private PaymentStatus paymentStatus;

    @Column(name = "total_minor", nullable = false)
    private long totalMinor;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "items_json", nullable = false, columnDefinition = "jsonb")
    private String itemsJson;

    @Column(name = "restaurant_lat", nullable = false)
    private double restaurantLat;

    @Column(name = "restaurant_lng", nullable = false)
    private double restaurantLng;

    @Column(name = "delivery_lat", nullable = false)
    private double deliveryLat;

    @Column(name = "delivery_lng", nullable = false)
    private double deliveryLng;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "ready_at")
    private Instant readyAt;

    @Column(name = "picked_up_at")
    private Instant pickedUpAt;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    protected OrderEntity() {
    }

    public OrderEntity(
            UUID id,
            UUID customerId,
            UUID restaurantId,
            long totalMinor,
            String itemsJson,
            double restaurantLat,
            double restaurantLng,
            double deliveryLat,
            double deliveryLng,
            Instant now) {
        this.id = id;
        this.customerId = customerId;
        this.restaurantId = restaurantId;
        this.status = OrderStatus.PLACED;
        this.paymentStatus = PaymentStatus.PENDING;
        this.totalMinor = totalMinor;
        this.itemsJson = itemsJson;
        this.restaurantLat = restaurantLat;
        this.restaurantLng = restaurantLng;
        this.deliveryLat = deliveryLat;
        this.deliveryLng = deliveryLng;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void transitionTo(OrderStatus next, Instant now) {
        this.status = next;
        this.updatedAt = now;
        if (next == OrderStatus.READY) {
            this.readyAt = now;
        } else if (next == OrderStatus.PICKED_UP) {
            this.pickedUpAt = now;
        } else if (next == OrderStatus.DELIVERED) {
            this.deliveredAt = now;
        }
    }

    public void updatePaymentStatus(PaymentStatus paymentStatus, Instant now) {
        this.paymentStatus = paymentStatus;
        this.updatedAt = now;
    }

    public void clearAssignedRider(Instant now) {
        this.assignedRiderId = null;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getCustomerId() { return customerId; }
    public UUID getRestaurantId() { return restaurantId; }
    public UUID getAssignedRiderId() { return assignedRiderId; }
    public OrderStatus getStatus() { return status; }
    public PaymentStatus getPaymentStatus() { return paymentStatus; }
    public long getTotalMinor() { return totalMinor; }
    public String getItemsJson() { return itemsJson; }
    public double getRestaurantLat() { return restaurantLat; }
    public double getRestaurantLng() { return restaurantLng; }
    public double getDeliveryLat() { return deliveryLat; }
    public double getDeliveryLng() { return deliveryLng; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getReadyAt() { return readyAt; }
    public Instant getPickedUpAt() { return pickedUpAt; }
    public Instant getDeliveredAt() { return deliveredAt; }
}
