package com.tomato.order;

import com.tomato.common.ApiException;
import com.tomato.common.ErrorCode;
import com.tomato.identity.ActorRole;
import com.tomato.identity.CurrentActor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
public class OrderStateMachine {

    public void validateTransition(OrderEntity order, OrderStatus target, CurrentActor actor) {
        OrderStatus current = order.getStatus();
        if (current == target || !isLegalEdge(current, target)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    ErrorCode.INVALID_STATE_TRANSITION,
                    "Illegal order transition: " + current + " -> " + target);
        }

        if (!isAuthorized(order, target, actor)) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    ErrorCode.FORBIDDEN,
                    "Role " + actor.role() + " cannot transition order to " + target);
        }

        if (current == OrderStatus.PLACED
                && target == OrderStatus.ACCEPTED
                && order.getPaymentStatus() != PaymentStatus.SUCCEEDED) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    ErrorCode.PAYMENT_REQUIRED,
                    "Payment must succeed before accepting order");
        }
    }

    private boolean isLegalEdge(OrderStatus from, OrderStatus to) {
        return switch (from) {
            case PLACED -> to == OrderStatus.ACCEPTED || to == OrderStatus.CANCELLED;
            case ACCEPTED -> to == OrderStatus.READY || to == OrderStatus.CANCELLED;
            case READY -> to == OrderStatus.PICKED_UP || to == OrderStatus.CANCELLED;
            case PICKED_UP -> to == OrderStatus.DELIVERED;
            case DELIVERED, CANCELLED -> false;
        };
    }

    private boolean isAuthorized(OrderEntity order, OrderStatus target, CurrentActor actor) {
        if (actor.role() == ActorRole.ADMIN) {
            return true;
        }
        return switch (target) {
            case ACCEPTED, READY ->
                    actor.role() == ActorRole.RESTAURANT && order.getRestaurantId().equals(actor.id());
            case PICKED_UP, DELIVERED ->
                    actor.role() == ActorRole.RIDER
                            && order.getAssignedRiderId() != null
                            && order.getAssignedRiderId().equals(actor.id());
            case CANCELLED ->
                    (actor.role() == ActorRole.CUSTOMER && order.getCustomerId().equals(actor.id()))
                            || (actor.role() == ActorRole.RESTAURANT && order.getRestaurantId().equals(actor.id()));
            case PLACED -> false;
        };
    }
}
