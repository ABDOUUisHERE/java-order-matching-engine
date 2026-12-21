package com.trading.runtime;

import com.trading.core.model.CancelResult;
import com.trading.core.model.OrderResult;

public interface ResultCallback {
    void onOrderResult(OrderResult result);
    void onCancelResult(CancelResult result);
    void onError(Exception e);
}
