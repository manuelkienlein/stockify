package de.stockify.synchronization;

/** Provider failure with a stable code and a message safe to persist. */
final class ProviderError extends RuntimeException {
    private final String code;

    ProviderError(String code, String message) {
        super(message);
        this.code = code;
    }

    String code() {
        return code;
    }
}
