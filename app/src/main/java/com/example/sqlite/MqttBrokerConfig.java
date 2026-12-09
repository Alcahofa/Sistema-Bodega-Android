package com.example.sqlite;

/** Broker and demo-topic defaults kept in one place for easy replacement. */
public final class MqttBrokerConfig {
    public static final String BROKER_URI = "ssl://broker.emqx.io:8883";
    public static final String TOPIC_PREFIX = "sistema-bodega/unidad-iii/demo-";
    public static final int CONNECTION_TIMEOUT_SECONDS = 12;
    public static final int KEEP_ALIVE_SECONDS = 30;

    private MqttBrokerConfig() { }
}
