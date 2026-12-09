package com.example.sqlite;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Bounded in-memory message history shared by MQTT screen instances. */
final class MqttMessageHistory {
    static final int MAX_MESSAGES = 50;

    static final class Entry {
        final String direction;
        final String topic;
        final String payload;
        final long timestamp;

        Entry(String direction, String topic, String payload, long timestamp) {
            this.direction = direction;
            this.topic = topic;
            this.payload = payload;
            this.timestamp = timestamp;
        }
    }

    private final ArrayDeque<Entry> entries = new ArrayDeque<>();

    synchronized void add(String direction, String topic, String payload) {
        entries.addFirst(new Entry(direction, topic, payload, System.currentTimeMillis()));
        while (entries.size() > MAX_MESSAGES) entries.removeLast();
    }

    synchronized List<Entry> snapshot() {
        return Collections.unmodifiableList(new ArrayList<>(entries));
    }
}
