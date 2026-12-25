package com.tomato.dispatch;

import java.util.UUID;

public interface DispatchHistoryPort {

    int countExpiredOffers(UUID orderId);

    int countTotalOffers(UUID orderId);
}
