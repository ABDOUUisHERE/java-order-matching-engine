package com.trading.app.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trading.app.service.TradingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;

@Component
@EnableScheduling
public class MarketDataHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(MarketDataHandler.class);
    private static final int MAX_QUEUE_SIZE = 100;

    private final ObjectMapper objectMapper;
    private final TradingService tradingService;
    private final Map<String, Set<WebSocketSession>> subscriptions = new ConcurrentHashMap<>();
    private final Map<String, Long> symbolVersions = new ConcurrentHashMap<>();

    public MarketDataHandler(ObjectMapper objectMapper, TradingService tradingService) {
        this.objectMapper = objectMapper;
        this.tradingService = tradingService;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        log.debug("WebSocket connected: {}", session.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        Map<String, Object> msg = objectMapper.readValue(message.getPayload(), Map.class);
        String op = (String) msg.get("op");

        if ("subscribe".equals(op)) {
            String symbol = (String) msg.get("symbol");
            int depth = msg.containsKey("depth") ? ((Number) msg.get("depth")).intValue() : 20;

            subscriptions.computeIfAbsent(symbol, k -> ConcurrentHashMap.newKeySet()).add(session);

            // Send snapshot
            Map<String, Object> snapshot = tradingService.getBookSnapshot(symbol, depth);
            snapshot.put("type", "snapshot");
            long version = symbolVersions.getOrDefault(symbol, 0L);
            snapshot.put("version", version);
            sendMessage(session, snapshot);
        } else if ("unsubscribe".equals(op)) {
            String symbol = (String) msg.get("symbol");
            Set<WebSocketSession> sessions = subscriptions.get(symbol);
            if (sessions != null) {
                sessions.remove(session);
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        for (Set<WebSocketSession> sessions : subscriptions.values()) {
            sessions.remove(session);
        }
        log.debug("WebSocket disconnected: {} ({})", session.getId(), status);
    }

    public void broadcastUpdate(String symbol, Map<String, Object> update) {
        long version = symbolVersions.merge(symbol, 1L, Long::sum);
        update.put("type", "update");
        update.put("version", version);
        update.put("symbol", symbol);

        Set<WebSocketSession> sessions = subscriptions.get(symbol);
        if (sessions == null || sessions.isEmpty()) return;

        for (WebSocketSession session : sessions) {
            if (session.isOpen()) {
                sendMessage(session, update);
            } else {
                sessions.remove(session);
            }
        }
    }

    @Scheduled(fixedRate = 1000)
    public void broadcastSnapshots() {
        for (String symbol : subscriptions.keySet()) {
            Set<WebSocketSession> sessions = subscriptions.get(symbol);
            if (sessions == null || sessions.isEmpty()) continue;

            Map<String, Object> snapshot = tradingService.getBookSnapshot(symbol, 20);
            long version = symbolVersions.merge(symbol, 1L, Long::sum);
            snapshot.put("type", "snapshot");
            snapshot.put("version", version);

            for (WebSocketSession session : sessions) {
                if (session.isOpen()) {
                    sendMessage(session, snapshot);
                } else {
                    sessions.remove(session);
                }
            }
        }
    }

    private void sendMessage(WebSocketSession session, Map<String, Object> message) {
        try {
            String json = objectMapper.writeValueAsString(message);
            session.sendMessage(new TextMessage(json));
        } catch (IOException e) {
            log.warn("Failed to send WebSocket message to {}: {}", session.getId(), e.getMessage());
            try {
                session.close(CloseStatus.SERVER_ERROR);
            } catch (IOException ex) {
                // ignore
            }
        }
    }

    public int getActiveConnectionCount() {
        return subscriptions.values().stream().mapToInt(Set::size).sum();
    }
}
