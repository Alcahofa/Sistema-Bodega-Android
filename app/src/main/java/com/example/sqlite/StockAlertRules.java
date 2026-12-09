package com.example.sqlite;

/** Pure threshold rules used when enqueuing stock alert events. */
final class StockAlertRules {
    private StockAlertRules() { }

    static boolean isLow(int stock, int minimum) {
        return stock <= minimum;
    }

    static boolean shouldAlert(boolean initialProduct, int previousStock, int previousMinimum,
                               int currentStock, int currentMinimum) {
        if (initialProduct) return isLow(currentStock, currentMinimum);
        return !isLow(previousStock, previousMinimum) && isLow(currentStock, currentMinimum);
    }
}
