package com.example.sqlite;

import org.eclipse.paho.client.mqttv3.MqttAsyncClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** One-shot publisher; its public-broker payload deliberately omits product and stock data. */
final class MqttStockAlertPublisher {
    interface Transport {
        void publish(String topic, String payload, String eventId, String attemptId) throws Exception;
    }

    private final Transport transport;

    MqttStockAlertPublisher() {
        this(new PahoTransport());
    }

    MqttStockAlertPublisher(Transport transport) {
        this.transport = transport;
    }

    void publish(String eventId, long timestamp) throws Exception {
        String attemptId = MqttDiagnosticLog.newAttemptId();
        String normalizedId;
        try {
            normalizedId = UUID.fromString(eventId).toString();
        } catch (Exception invalid) {
            MqttDiagnosticLog.error(MqttDiagnosticLog.PUBLISHER_TAG,
                    "ALERT_EVENT_ID_INVALID", "attemptId=" + attemptId + " eventId=<invalid>", invalid);
            throw new IllegalArgumentException("El identificador de alerta no es un UUID válido.", invalid);
        }
        String payload = "{\"eventId\":\"" + normalizedId + "\",\"tipo\":\"STOCK_BAJO\"," +
                "\"bodegaId\":\"" + InventorySyncConfig.BODEGA_ID + "\",\"fecha\":" + timestamp + "}";
        String topic = StockAlertMqttConfig.topic(InventorySyncConfig.BODEGA_ID);
        String details = "eventId=" + normalizedId + " attemptId=" + attemptId +
                " broker=" + MqttBrokerConfig.BROKER_URI + " topic=" + topic +
                " qos=" + StockAlertMqttConfig.QOS;
        MqttDiagnosticLog.info(MqttDiagnosticLog.PUBLISHER_TAG, "ALERT_PUBLISH_START", details);
        try {
            transport.publish(topic, payload, normalizedId, attemptId);
            MqttDiagnosticLog.info(MqttDiagnosticLog.PUBLISHER_TAG,
                    "ALERT_PUBLISH_TRANSPORT_COMPLETE", details);
        } catch (Exception error) {
            MqttDiagnosticLog.error(MqttDiagnosticLog.PUBLISHER_TAG,
                    "ALERT_PUBLISH_ATTEMPT_FAILED", details, error);
            throw error;
        }
    }

    private static final class PahoTransport implements Transport {
        @Override public void publish(String topic, String payload, String eventId, String attemptId) throws Exception {
            String clientId = "sba-alert-" + UUID.randomUUID().toString().replace("-", "");
            MqttAsyncClient client = null;
            boolean connectedAtAttemptEnd = false;
            String details = "eventId=" + eventId + " attemptId=" + attemptId +
                    " broker=" + MqttBrokerConfig.BROKER_URI + " topic=" + topic +
                    " qos=" + StockAlertMqttConfig.QOS;
            String phase = "create";
            try {
                client = new MqttAsyncClient(
                        MqttBrokerConfig.BROKER_URI, clientId, new MemoryPersistence());
                MqttConnectOptions options = new MqttConnectOptions();
                options.setCleanSession(true);
                options.setConnectionTimeout(StockAlertMqttConfig.TIMEOUT_SECONDS);
                options.setKeepAliveInterval(20);
                phase = "connect";
                MqttDiagnosticLog.info(MqttDiagnosticLog.PUBLISHER_TAG,
                        "BROKER_CONNECT_START", details);
                client.connect(options).waitForCompletion(StockAlertMqttConfig.TIMEOUT_SECONDS * 1000L);
                MqttDiagnosticLog.info(MqttDiagnosticLog.PUBLISHER_TAG,
                        "BROKER_CONNECT_COMPLETE", details + " connected=" + client.isConnected());

                MqttMessage message = new MqttMessage(payload.getBytes(StandardCharsets.UTF_8));
                message.setQos(StockAlertMqttConfig.QOS);
                message.setRetained(false);
                phase = "publish";
                MqttDiagnosticLog.info(MqttDiagnosticLog.PUBLISHER_TAG,
                        "BROKER_PUBLISH_START", details + " payload=" + MqttDiagnosticLog.safePayload(payload));
                IMqttDeliveryToken delivery = client.publish(topic, message);
                int messageId = delivery.getMessageId();
                delivery.waitForCompletion(StockAlertMqttConfig.TIMEOUT_SECONDS * 1000L);
                MqttDiagnosticLog.info(MqttDiagnosticLog.PUBLISHER_TAG,
                        "BROKER_PUBLISH_ACKNOWLEDGED", details + " messageId=" + messageId +
                                " tokenComplete=" + delivery.isComplete());
            } catch (Exception error) {
                MqttDiagnosticLog.error(MqttDiagnosticLog.PUBLISHER_TAG,
                        "BROKER_ATTEMPT_FAILED", details + " phase=" + phase, error);
                throw error;
            } finally {
                if (client != null) {
                    try {
                        if (client.isConnected()) {
                            MqttDiagnosticLog.info(MqttDiagnosticLog.PUBLISHER_TAG,
                                    "BROKER_DISCONNECT_START", details);
                            client.disconnect(0).waitForCompletion(3000L);
                            MqttDiagnosticLog.info(MqttDiagnosticLog.PUBLISHER_TAG,
                                    "BROKER_DISCONNECT_COMPLETE", details);
                        }
                    } catch (Exception error) {
                        MqttDiagnosticLog.error(MqttDiagnosticLog.PUBLISHER_TAG,
                                "BROKER_DISCONNECT_FAILED", details, error);
                    }
                    connectedAtAttemptEnd = client.isConnected();
                    try { client.close(); }
                    catch (Exception error) {
                        MqttDiagnosticLog.error(MqttDiagnosticLog.PUBLISHER_TAG,
                                "BROKER_CLIENT_CLOSE_FAILED", details, error);
                    }
                }
                MqttDiagnosticLog.info(MqttDiagnosticLog.PUBLISHER_TAG,
                        "BROKER_CONNECTION_ATTEMPT_FINISHED", details +
                                " clientCreated=" + (client != null) +
                                " connected=" + connectedAtAttemptEnd);
            }
        }
    }
}
