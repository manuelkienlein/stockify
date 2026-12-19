package de.stockify.synchronization;

import de.stockify.shared.ApiProblem;

public enum SyncSource {
    MARKET_DATA, DIRECT;

    static SyncSource resolve(SyncSource requested, boolean connected) {
        if (requested == null) return connected ? MARKET_DATA : DIRECT;
        if (requested == MARKET_DATA && !connected) throw ApiProblem.conflict("Market Data ist nicht konfiguriert.");
        return requested;
    }
}
