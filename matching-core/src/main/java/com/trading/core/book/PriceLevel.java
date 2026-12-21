package com.trading.core.book;

import com.trading.core.model.Order;

import java.util.Iterator;
import java.util.LinkedList;

public final class PriceLevel implements Iterable<Order> {

    private final long price;
    private final LinkedList<Order> orders = new LinkedList<>();
    private long totalQuantity;

    public PriceLevel(long price) {
        this.price = price;
    }

    public void addOrder(Order order) {
        orders.addLast(order);
        totalQuantity += order.openQuantity();
    }

    public boolean removeOrder(Order order) {
        boolean removed = orders.remove(order);
        if (removed) {
            totalQuantity -= order.openQuantity();
        }
        return removed;
    }

    public void decrementQuantity(long qty) {
        totalQuantity -= qty;
    }

    public Order peekFirst() {
        return orders.peekFirst();
    }

    public boolean isEmpty() {
        return orders.isEmpty();
    }

    public long price() { return price; }
    public long totalQuantity() { return totalQuantity; }
    public int orderCount() { return orders.size(); }

    @Override
    public Iterator<Order> iterator() {
        return orders.iterator();
    }
}
