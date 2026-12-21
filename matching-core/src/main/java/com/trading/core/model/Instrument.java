package com.trading.core.model;

public record Instrument(
        String symbol,
        long tickSize,
        long lotSize,
        long minPrice,
        long maxPrice,
        long minQuantity,
        long maxQuantity,
        boolean active
) {
    public Instrument {
        if (symbol == null || symbol.isBlank()) throw new IllegalArgumentException("symbol required");
        if (tickSize <= 0) throw new IllegalArgumentException("tickSize must be positive");
        if (lotSize <= 0) throw new IllegalArgumentException("lotSize must be positive");
        if (minPrice <= 0 || maxPrice < minPrice) throw new IllegalArgumentException("invalid price range");
        if (minQuantity <= 0 || maxQuantity < minQuantity) throw new IllegalArgumentException("invalid quantity range");
    }

    public boolean isPriceValid(long price) {
        return price >= minPrice && price <= maxPrice && price % tickSize == 0;
    }

    public boolean isQuantityValid(long quantity) {
        return quantity >= minQuantity && quantity <= maxQuantity && quantity % lotSize == 0;
    }
}
