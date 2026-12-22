package com.trading.core;

import com.trading.core.model.*;
import com.trading.core.validation.CommandValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CommandValidatorTest {

    private static final Instrument ALPHA_USD = new Instrument(
            "ALPHA-USD", 1, 1, 1, 1_000_000, 1, 1_000, true);

    private static OrderCommand order(OrderType type, long price, long qty) {
        return new OrderCommand("alice", "req-1", "ALPHA-USD", Side.BUY, type, price, qty);
    }

    @ParameterizedTest
    @CsvSource({
            "0.01, 1",
            "1.00, 100",
            "100.00, 10000",
            "999.99, 99999"
    })
    void parsesDecimalPricesIntoTicks(String input, long expectedTicks) {
        assertThat(CommandValidator.parsePrice(input, 1)).isEqualTo(expectedTicks);
    }

    @ParameterizedTest
    @ValueSource(strings = {"100.005", "0.001", "1.2345"})
    void rejectsPricesFinerThanOneTick(String input) {
        assertThatThrownBy(() -> CommandValidator.parsePrice(input, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sub-tick precision");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.00", "-1.00"})
    void rejectsNonPositivePrices(String input) {
        assertThatThrownBy(() -> CommandValidator.parsePrice(input, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("positive");
    }

    @Test
    void rejectsPricesOffTheInstrumentTickGrid() {
        // A 5-tick grid accepts 1.00 but not 1.03.
        assertThat(CommandValidator.parsePrice("1.00", 5)).isEqualTo(100);
        assertThatThrownBy(() -> CommandValidator.parsePrice("1.03", 5))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tick size");
    }

    @Test
    void parsesPositiveQuantitiesOnly() {
        assertThat(CommandValidator.parseQuantity("7")).isEqualTo(7);
        assertThatThrownBy(() -> CommandValidator.parseQuantity("0"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CommandValidator.parseQuantity("-3"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsAWellFormedLimitOrder() {
        assertThat(CommandValidator.validate(order(OrderType.LIMIT, 10000, 5), ALPHA_USD))
                .isEmpty();
    }

    @Test
    void rejectsOrdersOnAnInactiveInstrument() {
        Instrument suspended = new Instrument("ALPHA-USD", 1, 1, 1, 1_000_000, 1, 1_000, false);

        Optional<CommandReject> reject = CommandValidator.validate(order(OrderType.LIMIT, 10000, 5), suspended);

        assertThat(reject).isPresent();
        assertThat(reject.get().reason()).isEqualTo(RejectReason.INSTRUMENT_NOT_ACTIVE);
    }

    @Test
    void rejectsASymbolThatDoesNotMatchTheInstrument() {
        OrderCommand cmd = new OrderCommand("alice", "req-1", "BETA-USD",
                Side.BUY, OrderType.LIMIT, 10000, 5);

        Optional<CommandReject> reject = CommandValidator.validate(cmd, ALPHA_USD);

        assertThat(reject).isPresent();
        assertThat(reject.get().reason()).isEqualTo(RejectReason.INVALID_SYMBOL);
    }

    @Test
    void rejectsAQuantityAboveTheInstrumentMaximum() {
        Optional<CommandReject> reject =
                CommandValidator.validate(order(OrderType.LIMIT, 10000, 1_001), ALPHA_USD);

        assertThat(reject).isPresent();
        assertThat(reject.get().reason()).isEqualTo(RejectReason.QUANTITY_OUT_OF_RANGE);
    }

    @Test
    void rejectsAQuantityBelowTheInstrumentMinimum() {
        Instrument blockOfTen = new Instrument("ALPHA-USD", 1, 1, 1, 1_000_000, 10, 1_000, true);

        Optional<CommandReject> reject =
                CommandValidator.validate(order(OrderType.LIMIT, 10000, 9), blockOfTen);

        assertThat(reject).isPresent();
        assertThat(reject.get().reason()).isEqualTo(RejectReason.QUANTITY_OUT_OF_RANGE);
    }

    @Test
    void rejectsAQuantityThatIsNotAWholeNumberOfLots() {
        Instrument fiveLot = new Instrument("ALPHA-USD", 1, 5, 1, 1_000_000, 5, 1_000, true);

        Optional<CommandReject> reject =
                CommandValidator.validate(order(OrderType.LIMIT, 10000, 7), fiveLot);

        assertThat(reject).isPresent();
        assertThat(reject.get().reason()).isEqualTo(RejectReason.QUANTITY_OUT_OF_RANGE);
    }

    @Test
    void reportsTickMisalignmentAheadOfRangeForLimitOrders() {
        Instrument fiveTickGrid = new Instrument("ALPHA-USD", 5, 1, 5, 1_000_000, 1, 1_000, true);

        Optional<CommandReject> reject =
                CommandValidator.validate(order(OrderType.LIMIT, 103, 5), fiveTickGrid);

        assertThat(reject).isPresent();
        assertThat(reject.get().reason()).isEqualTo(RejectReason.PRICE_NOT_TICK_ALIGNED);
    }

    @Test
    void rejectsLimitPricesAboveTheInstrumentMaximum() {
        Optional<CommandReject> reject =
                CommandValidator.validate(order(OrderType.LIMIT, 1_000_001, 5), ALPHA_USD);

        assertThat(reject).isPresent();
        assertThat(reject.get().reason()).isEqualTo(RejectReason.PRICE_OUT_OF_RANGE);
    }

    @Test
    void skipsPriceChecksForMarketOrders() {
        // A MARKET order takes whatever the book offers; it carries no price at all.
        assertThat(CommandValidator.validate(order(OrderType.MARKET, 0, 5), ALPHA_USD))
                .isEmpty();
    }

    @Test
    void theCommandItselfGuardsPriceAgainstTheOrderType() {
        assertThatThrownBy(() -> order(OrderType.MARKET, 10000, 5))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MARKET order must not specify price");

        assertThatThrownBy(() -> order(OrderType.LIMIT, 0, 5))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("LIMIT order requires positive price");
    }

    @Test
    void theCommandItselfGuardsQuantity() {
        assertThatThrownBy(() -> order(OrderType.LIMIT, 10000, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("quantity must be positive");
    }
}
