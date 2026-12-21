package com.trading.app.api;

import com.trading.app.service.TradingService;
import com.trading.core.model.*;
import com.trading.core.validation.CommandValidator;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class OrderController {

    private final TradingService tradingService;

    public OrderController(TradingService tradingService) {
        this.tradingService = tradingService;
    }

    @PostMapping("/orders")
    public ResponseEntity<?> placeOrder(@RequestBody Map<String, Object> body,
                                        @RequestHeader("Idempotency-Key") String idempotencyKey,
                                        Authentication auth) {
        String owner = auth.getName();
        try {
            String symbol = (String) body.get("symbol");
            Side side = Side.valueOf(((String) body.get("side")).toUpperCase());
            OrderType type = OrderType.valueOf(((String) body.get("type")).toUpperCase());
            long quantity = ((Number) body.get("quantity")).longValue();
            long price = 0;
            if (type == OrderType.LIMIT) {
                String priceStr = body.get("price").toString();
                price = CommandValidator.parsePrice(priceStr, 1);
            }

            OrderCommand cmd = new OrderCommand(owner, idempotencyKey, symbol, side, type, price, quantity);
            OrderResult result = tradingService.placeOrder(cmd);

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("orderId", result.orderId());
            response.put("requestId", idempotencyKey);
            response.put("sequenceNumber", result.sequenceNumber());
            response.put("status", result.status());
            response.put("filledQuantity", result.filledQuantity());
            response.put("openQuantity", result.openQuantity());
            response.put("expiredQuantity", result.expiredQuantity());
            response.put("cancelledQuantity", result.cancelledQuantity());
            response.put("trades", result.trades().stream().map(t -> {
                Map<String, Object> tm = new LinkedHashMap<>();
                tm.put("tradeId", t.tradeId());
                tm.put("price", formatPrice(t.price()));
                tm.put("quantity", t.quantity());
                return tm;
            }).toList());

            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        } catch (TradingService.ValidationException e) {
            return errorResponse(HttpStatus.UNPROCESSABLE_ENTITY, e.getReject().reason().name(), e.getMessage(), idempotencyKey);
        } catch (TradingService.BackpressureException e) {
            return errorResponse(HttpStatus.TOO_MANY_REQUESTS, "BACKPRESSURE", e.getMessage(), idempotencyKey);
        } catch (IllegalArgumentException e) {
            return errorResponse(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", e.getMessage(), idempotencyKey);
        } catch (Exception e) {
            return errorResponse(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", e.getMessage(), idempotencyKey);
        }
    }

    @DeleteMapping("/orders/{orderId}")
    public ResponseEntity<?> cancelOrder(@PathVariable long orderId,
                                         @RequestHeader("Idempotency-Key") String idempotencyKey,
                                         Authentication auth) {
        String owner = auth.getName();
        try {
            CancelResult result = tradingService.cancelOrder(orderId, owner, idempotencyKey);

            if (result.rejectReason() != null) {
                return errorResponse(HttpStatus.UNPROCESSABLE_ENTITY,
                        result.rejectReason().name(),
                        "Order cannot be cancelled: " + result.rejectReason(),
                        idempotencyKey);
            }

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("orderId", result.orderId());
            response.put("requestId", idempotencyKey);
            response.put("status", result.status());
            response.put("filledQuantity", result.filledQuantity());
            response.put("cancelledQuantity", result.cancelledQuantity());

            return ResponseEntity.ok(response);
        } catch (TradingService.BackpressureException e) {
            return errorResponse(HttpStatus.TOO_MANY_REQUESTS, "BACKPRESSURE", e.getMessage(), idempotencyKey);
        } catch (Exception e) {
            return errorResponse(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", e.getMessage(), idempotencyKey);
        }
    }

    @GetMapping("/orders/{orderId}")
    public ResponseEntity<?> getOrder(@PathVariable long orderId, Authentication auth) {
        return tradingService.getOrder(orderId, auth.getName())
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/orders")
    public ResponseEntity<?> listOrders(@RequestParam(required = false) String symbol,
                                        @RequestParam(required = false) String status,
                                        @RequestParam(required = false) Long cursor,
                                        @RequestParam(defaultValue = "50") int limit,
                                        Authentication auth) {
        List<Map<String, Object>> orders = tradingService.listOrders(auth.getName(), symbol, status, cursor, limit);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("orders", orders);
        if (!orders.isEmpty()) {
            response.put("nextCursor", ((Number) orders.get(orders.size() - 1).get("id")).longValue());
        }
        return ResponseEntity.ok(response);
    }

    @GetMapping("/commands/{requestId}")
    public ResponseEntity<?> getCommand(@PathVariable String requestId, Authentication auth) {
        return tradingService.getCommandResult(auth.getName(), requestId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/instruments")
    public ResponseEntity<?> listInstruments() {
        return ResponseEntity.ok(tradingService.getInstruments());
    }

    @GetMapping("/books/{symbol}")
    public ResponseEntity<?> getBook(@PathVariable String symbol,
                                     @RequestParam(defaultValue = "20") int depth) {
        depth = Math.max(1, Math.min(100, depth));
        return ResponseEntity.ok(tradingService.getBookSnapshot(symbol, depth));
    }

    @GetMapping("/trades")
    public ResponseEntity<?> getRecentTrades(@RequestParam String symbol,
                                             @RequestParam(defaultValue = "50") int limit) {
        return ResponseEntity.ok(tradingService.getRecentTrades(symbol, Math.min(limit, 100)));
    }

    private ResponseEntity<?> errorResponse(HttpStatus status, String code, String message, String requestId) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", message);
        error.put("requestId", requestId);
        return ResponseEntity.status(status).body(error);
    }

    private String formatPrice(long ticks) {
        return String.format("%.2f", ticks / 100.0);
    }
}
