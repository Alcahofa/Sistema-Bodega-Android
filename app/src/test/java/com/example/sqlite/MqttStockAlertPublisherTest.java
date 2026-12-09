package com.example.sqlite;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MqttStockAlertPublisherTest {
    @Test public void publicAlertUsesEvaluationTopicAndContainsNoProductOrStockFields() throws Exception {
        final String[] sentTopic = new String[1];
        final String[] sentPayload = new String[1];
        MqttStockAlertPublisher publisher = new MqttStockAlertPublisher((topic, payload, eventId, attemptId) -> {
            sentTopic[0] = topic;
            sentPayload[0] = payload;
        });
        String eventId = "8c1224ee-24e4-45e0-a0a3-e7e7fb10b688";

        publisher.publish(eventId, 123456L);

        assertEquals("sistema-bodega/" + InventorySyncConfig.BODEGA_ID + "/alertas/stock-bajo", sentTopic[0]);
        assertTrue(sentPayload[0].contains("\"eventId\":\"" + eventId + "\""));
        assertTrue(sentPayload[0].contains("\"bodegaId\":\"" + InventorySyncConfig.BODEGA_ID + "\""));
        assertTrue(sentPayload[0].contains("\"fecha\":123456"));
        assertFalse(sentPayload[0].contains("productUuid"));
        assertFalse(sentPayload[0].contains("stock_actual"));
        assertFalse(sentPayload[0].contains("stock_minimo"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void invalidEventIdIsNotPublished() throws Exception {
        new MqttStockAlertPublisher((topic, payload, eventId, attemptId) -> {
            throw new AssertionError("No debe publicar un evento inválido");
        }).publish("product-42", 1L);
    }
}
