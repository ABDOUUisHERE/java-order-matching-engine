package com.trading.core.validation;

import com.trading.core.model.*;

import java.math.BigDecimal;
import java.util.Optional;

public final class CommandValidator {

    private CommandValidator() {}

    public static Optional<CommandReject> validate(OrderCommand cmd, Instrument instrument) {
        if (!instrument.active()) {
            return reject(cmd.requestId(), RejectReason.INSTRUMENT_NOT_ACTIVE, "Instrument is not active");
        }
        if (!instrument.symbol().equals(cmd.symbol())) {
            return reject(cmd.requestId(), RejectReason.INVALID_SYMBOL, "Symbol mismatch");
        }
        if (!instrument.isQuantityValid(cmd.quantity())) {
            return reject(cmd.requestId(), RejectReason.QUANTITY_OUT_OF_RANGE,
                    "Quantity " + cmd.quantity() + " out of range [" + instrument.minQuantity() + "," + instrument.maxQuantity() + "]");
        }
        if (cmd.type() == OrderType.LIMIT) {
            if (!instrument.isPriceValid(cmd.price())) {
                if (cmd.price() % instrument.tickSize() != 0) {
                    return reject(cmd.requestId(), RejectReason.PRICE_NOT_TICK_ALIGNED,
                            "Price " + cmd.price() + " not aligned to tick " + instrument.tickSize());
                }
                return reject(cmd.requestId(), RejectReason.PRICE_OUT_OF_RANGE,
                        "Price " + cmd.price() + " out of range [" + instrument.minPrice() + "," + instrument.maxPrice() + "]");
            }
        }
        return Optional.empty();
    }

    public static long parsePrice(String priceStr, long tickSize) {
        BigDecimal bd = new BigDecimal(priceStr);
        BigDecimal ticks = bd.movePointRight(2);
        if (ticks.stripTrailingZeros().scale() > 0) {
            throw new IllegalArgumentException("Price " + priceStr + " has sub-tick precision");
        }
        long price = ticks.longValueExact();
        if (price <= 0) throw new IllegalArgumentException("Price must be positive");
        if (price % tickSize != 0) {
            throw new IllegalArgumentException("Price " + priceStr + " not aligned to tick size");
        }
        return price;
    }

    public static long parseQuantity(String qtyStr) {
        long qty = Long.parseLong(qtyStr);
        if (qty <= 0) throw new IllegalArgumentException("Quantity must be positive");
        return qty;
    }

    private static Optional<CommandReject> reject(String requestId, RejectReason reason, String msg) {
        return Optional.of(new CommandReject(requestId, reason, msg));
    }
}
