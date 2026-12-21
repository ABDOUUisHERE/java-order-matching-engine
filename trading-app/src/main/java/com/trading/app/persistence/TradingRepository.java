package com.trading.app.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trading.core.model.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Repository
public class TradingRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public TradingRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void persistOrderResult(OrderCommand cmd, OrderResult result, long sequenceNumber) {
        String resultJson;
        try {
            resultJson = objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to serialize result", e);
        }

        jdbc.update("""
            INSERT INTO commands (owner, request_id, symbol, command_type, side, order_type, price, quantity, sequence_number, status, result_json)
            VALUES (?, ?, ?, 'PLACE_ORDER', ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (owner, request_id) DO NOTHING
            """,
                cmd.owner(), cmd.requestId(), cmd.symbol(),
                cmd.side().name(), cmd.type().name(),
                cmd.type() == OrderType.MARKET ? null : cmd.price(),
                cmd.quantity(), sequenceNumber,
                result.status().name(), resultJson);

        // Insert or update the taker order
        jdbc.update("""
            INSERT INTO orders (id, owner, symbol, side, order_type, price, initial_quantity, filled_quantity, cancelled_quantity, expired_quantity, status, termination_reason, sequence_number)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (id) DO UPDATE SET
                filled_quantity = EXCLUDED.filled_quantity,
                cancelled_quantity = EXCLUDED.cancelled_quantity,
                expired_quantity = EXCLUDED.expired_quantity,
                status = EXCLUDED.status,
                termination_reason = EXCLUDED.termination_reason,
                updated_at = NOW()
            """,
                result.orderId(), cmd.owner(), cmd.symbol(),
                cmd.side().name(), cmd.type().name(),
                cmd.type() == OrderType.MARKET ? null : cmd.price(),
                cmd.quantity(), result.filledQuantity(),
                result.cancelledQuantity(), result.expiredQuantity(),
                result.status().name(),
                result.terminationReason() != null ? result.terminationReason().name() : null,
                sequenceNumber);

        // Insert trades and update maker orders
        for (int i = 0; i < result.trades().size(); i++) {
            Trade trade = result.trades().get(i);
            jdbc.update("""
                INSERT INTO trades (id, symbol, sequence_number, trade_index, maker_order_id, taker_order_id, price, quantity)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (symbol, sequence_number, trade_index) DO NOTHING
                """,
                    trade.tradeId(), cmd.symbol(), sequenceNumber, i,
                    trade.makerOrderId(), trade.takerOrderId(),
                    trade.price(), trade.quantity());

            // Update maker order filled quantity
            jdbc.update("""
                UPDATE orders SET
                    filled_quantity = filled_quantity + ?,
                    status = CASE WHEN initial_quantity = filled_quantity + ? + cancelled_quantity + expired_quantity THEN 'FILLED' ELSE 'PARTIALLY_FILLED' END,
                    termination_reason = CASE WHEN initial_quantity = filled_quantity + ? + cancelled_quantity + expired_quantity THEN 'FULLY_FILLED' ELSE termination_reason END,
                    updated_at = NOW()
                WHERE id = ?
                """,
                    trade.quantity(), trade.quantity(), trade.quantity(), trade.makerOrderId());
        }
    }

    @Transactional
    public void persistCancelResult(CancelCommand cmd, CancelResult result, String symbol, long sequenceNumber) {
        String resultJson;
        try {
            resultJson = objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to serialize result", e);
        }

        jdbc.update("""
            INSERT INTO commands (owner, request_id, symbol, command_type, cancel_order_id, sequence_number, status, result_json)
            VALUES (?, ?, ?, 'CANCEL_ORDER', ?, ?, ?, ?)
            ON CONFLICT (owner, request_id) DO NOTHING
            """,
                cmd.owner(), cmd.requestId(), symbol, cmd.orderId(), sequenceNumber,
                result.status() != null ? result.status().name() : "REJECTED",
                resultJson);

        if (result.rejectReason() == null) {
            jdbc.update("""
                UPDATE orders SET
                    cancelled_quantity = ?,
                    status = ?,
                    termination_reason = ?,
                    updated_at = NOW()
                WHERE id = ?
                """,
                    result.cancelledQuantity(),
                    result.status().name(),
                    result.terminationReason() != null ? result.terminationReason().name() : null,
                    cmd.orderId());
        }
    }

    public Optional<String> findCommandResult(String owner, String requestId) {
        List<String> results = jdbc.queryForList(
                "SELECT result_json FROM commands WHERE owner = ? AND request_id = ?",
                String.class, owner, requestId);
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(0));
    }

    public Optional<Map<String, Object>> findOrderById(long orderId, String owner) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM orders WHERE id = ? AND owner = ?", orderId, owner);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public List<Map<String, Object>> findOrdersByOwner(String owner, String symbol, String status,
                                                        Long cursor, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM orders WHERE owner = ?");
        List<Object> params = new ArrayList<>();
        params.add(owner);

        if (symbol != null) {
            sql.append(" AND symbol = ?");
            params.add(symbol);
        }
        if (status != null) {
            sql.append(" AND status = ?");
            params.add(status);
        }
        if (cursor != null) {
            sql.append(" AND id < ?");
            params.add(cursor);
        }
        sql.append(" ORDER BY id DESC LIMIT ?");
        params.add(limit);

        return jdbc.queryForList(sql.toString(), params.toArray());
    }

    public List<Map<String, Object>> findRecentTrades(String symbol, int limit) {
        return jdbc.queryForList(
                "SELECT * FROM trades WHERE symbol = ? ORDER BY id DESC LIMIT ?",
                symbol, Math.min(limit, 100));
    }

    public List<Instrument> loadInstruments() {
        return jdbc.query("SELECT * FROM instruments WHERE active = TRUE",
                (rs, rowNum) -> new Instrument(
                        rs.getString("symbol"),
                        rs.getLong("tick_size"),
                        rs.getLong("lot_size"),
                        rs.getLong("min_price"),
                        rs.getLong("max_price"),
                        rs.getLong("min_quantity"),
                        rs.getLong("max_quantity"),
                        rs.getBoolean("active")
                ));
    }

    public List<Map<String, Object>> loadOrdersForRecovery(String symbol) {
        return jdbc.queryForList(
                "SELECT * FROM orders WHERE symbol = ? AND status IN ('OPEN', 'PARTIALLY_FILLED') ORDER BY sequence_number ASC",
                symbol);
    }

    public long getMaxSequenceForSymbol(String symbol) {
        Long max = jdbc.queryForObject(
                "SELECT COALESCE(MAX(sequence_number), 0) FROM commands WHERE symbol = ?",
                Long.class, symbol);
        return max != null ? max : 0;
    }

    public long getMaxOrderId() {
        Long max = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) FROM orders", Long.class);
        return max != null ? max : 0;
    }

    public long getMaxTradeId() {
        Long max = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) FROM trades", Long.class);
        return max != null ? max : 0;
    }
}
