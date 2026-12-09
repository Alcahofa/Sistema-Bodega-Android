package com.example.sqlite;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

public class MqttMessageHistoryTest {
    @Test public void historyKeepsNewestFiftyMessagesForTheNextScreenInstance() {
        MqttMessageHistory history = new MqttMessageHistory();
        for (int i = 0; i < 55; i++) history.add("RECIBIDO", "alerts", "message-" + i);

        List<MqttMessageHistory.Entry> messages = history.snapshot();
        assertEquals(MqttMessageHistory.MAX_MESSAGES, messages.size());
        assertEquals("message-54", messages.get(0).payload);
        assertEquals("message-5", messages.get(messages.size() - 1).payload);
    }
}
