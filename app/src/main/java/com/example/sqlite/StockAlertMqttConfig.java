package com.example.sqlite;

/** Alert settings are separate from the manual MQTT demonstration. */
final class StockAlertMqttConfig {
    static final String TOPIC_PREFIX = "sistema-bodega/";
    static final int QOS = 1;
    static final int TIMEOUT_SECONDS = 12;

    private StockAlertMqttConfig() { }

    static String topic(String bodegaId) {
        return TOPIC_PREFIX + bodegaId + "/alertas/stock-bajo";
    }
}
