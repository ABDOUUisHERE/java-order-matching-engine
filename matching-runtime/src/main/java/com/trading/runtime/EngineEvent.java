package com.trading.runtime;

import com.trading.core.model.OrderCommand;
import com.trading.core.model.CancelCommand;

public final class EngineEvent {

    public enum Type { PLACE_ORDER, CANCEL_ORDER, SHUTDOWN }

    private Type type;
    private OrderCommand orderCommand;
    private CancelCommand cancelCommand;
    private long admissionSequence;
    private ResultCallback callback;

    public void setPlaceOrder(OrderCommand cmd, long seq, ResultCallback cb) {
        this.type = Type.PLACE_ORDER;
        this.orderCommand = cmd;
        this.cancelCommand = null;
        this.admissionSequence = seq;
        this.callback = cb;
    }

    public void setCancelOrder(CancelCommand cmd, long seq, ResultCallback cb) {
        this.type = Type.CANCEL_ORDER;
        this.orderCommand = null;
        this.cancelCommand = cmd;
        this.admissionSequence = seq;
        this.callback = cb;
    }

    public void setShutdown() {
        this.type = Type.SHUTDOWN;
        this.orderCommand = null;
        this.cancelCommand = null;
        this.callback = null;
    }

    public void clear() {
        this.type = null;
        this.orderCommand = null;
        this.cancelCommand = null;
        this.callback = null;
        this.admissionSequence = 0;
    }

    public Type type() { return type; }
    public OrderCommand orderCommand() { return orderCommand; }
    public CancelCommand cancelCommand() { return cancelCommand; }
    public long admissionSequence() { return admissionSequence; }
    public ResultCallback callback() { return callback; }
}
