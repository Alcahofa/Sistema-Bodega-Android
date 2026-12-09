package com.example.sqlite;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Nullable;

import org.eclipse.paho.client.mqttv3.IMqttActionListener;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.IMqttToken;
import org.eclipse.paho.client.mqttv3.MqttAsyncClient;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArraySet;

/** Owns one MQTT client for the foreground lifetime of the application. */
public final class MqttConnectionService extends Service implements MqttCallbackExtended {
    public interface Listener {
        void onMqttStateChanged(State state);
        void onMqttMessagesChanged(List<MqttMessageHistory.Entry> messages);
    }

    public static final class State {
        public final boolean connected;
        public final boolean connecting;
        public final boolean reconnecting;
        public final boolean disconnecting;
        public final String status;
        public final String subscribedTopic;

        State(boolean connected, boolean connecting, boolean reconnecting,
              boolean disconnecting, String status, String subscribedTopic) {
            this.connected = connected;
            this.connecting = connecting;
            this.reconnecting = reconnecting;
            this.disconnecting = disconnecting;
            this.status = status;
            this.subscribedTopic = subscribedTopic;
        }
    }

    public final class LocalBinder extends Binder {
        public MqttConnectionService getService() { return MqttConnectionService.this; }
    }

    private final IBinder binder = new LocalBinder();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Listener> listeners = new CopyOnWriteArraySet<>();
    private final MqttMessageHistory history = new MqttMessageHistory();
    private MqttAsyncClient client;
    private String desiredTopic;
    private String activeTopic;
    private String pendingTopic;
    private boolean changingSubscription;
    private String status = "Desconectado";
    private boolean connecting;
    private boolean reconnecting;
    private boolean disconnecting;
    private boolean destroyed;

    @Nullable @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                "SERVICE_STARTED", connectionDetails() + " startId=" + startId);
        return START_NOT_STICKY;
    }

    public void addListener(Listener listener) {
        if (listener == null) return;
        listeners.add(listener);
        listener.onMqttStateChanged(getState());
        listener.onMqttMessagesChanged(history.snapshot());
    }

    public void removeListener(Listener listener) { listeners.remove(listener); }

    public State getState() {
        return new State(client != null && client.isConnected(), connecting, reconnecting,
                disconnecting, status, desiredTopic);
    }

    public List<MqttMessageHistory.Entry> getMessages() { return history.snapshot(); }

    public String getDesiredTopic() { return desiredTopic; }

    public void connect() {
        if (destroyed || connecting || (client != null && client.isConnected())) {
            MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                    "CONNECT_SKIPPED", connectionDetails() + " reason=already-active-or-destroyed");
            return;
        }
        closeClient(client);
        client = null;
        String clientId = "sba-" + UUID.randomUUID().toString().replace("-", "");
        try {
            MqttAsyncClient created = new MqttAsyncClient(MqttBrokerConfig.BROKER_URI,
                    clientId, new MemoryPersistence());
            client = created;
            created.setCallback(this);
            MqttConnectOptions options = new MqttConnectOptions();
            options.setCleanSession(true);
            options.setAutomaticReconnect(true);
            options.setConnectionTimeout(MqttBrokerConfig.CONNECTION_TIMEOUT_SECONDS);
            options.setKeepAliveInterval(MqttBrokerConfig.KEEP_ALIVE_SECONDS);
            connecting = true;
            reconnecting = false;
            status = "Conectando por TLS a " + MqttBrokerConfig.BROKER_URI + "…";
            MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                    "CONNECT_START", connectionDetails());
            notifyState();
            created.connect(options, null, new IMqttActionListener() {
                @Override public void onSuccess(IMqttToken token) {
                    main.post(() -> {
                        if (!isCurrent(created)) return;
                        connecting = false;
                        reconnecting = false;
                        status = "Conectado al broker MQTT.";
                        MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                                "CONNECT_ACTION_SUCCESS", connectionDetails());
                        notifyState();
                    });
                }

                @Override public void onFailure(IMqttToken token, Throwable error) {
                    main.post(() -> {
                        if (!isCurrent(created)) return;
                        connecting = false;
                        reconnecting = false;
                        status = "No se pudo conectar: " + safeMessage(error);
                        MqttDiagnosticLog.error(MqttDiagnosticLog.CONNECTION_TAG,
                                "CONNECT_ACTION_FAILED", connectionDetails(), error);
                        closeClient(created);
                        client = null;
                        notifyState();
                    });
                }
            });
        } catch (MqttException | IllegalArgumentException error) {
            connecting = false;
            status = "No se pudo iniciar la conexión MQTT: " + safeMessage(error);
            MqttDiagnosticLog.error(MqttDiagnosticLog.CONNECTION_TAG,
                    "CONNECT_START_FAILED", connectionDetails(), error);
            closeClient(client);
            client = null;
            notifyState();
        }
    }

    public void disconnect() {
        desiredTopic = null;
        activeTopic = null;
        pendingTopic = null;
        changingSubscription = false;
        MqttAsyncClient target = client;
        if (target == null) {
            connecting = false;
            reconnecting = false;
            disconnecting = false;
            status = "Desconectado.";
            MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                    "DISCONNECT_COMPLETE", connectionDetails() + " reason=no-client");
            notifyState();
            return;
        }
        if (!target.isConnected()) {
            finishDisconnect(target, "Desconectado.");
            return;
        }
        disconnecting = true;
        status = "Desconectando…";
        MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                "DISCONNECT_START", connectionDetails());
        notifyState();
        try {
            target.disconnect(0, null, new IMqttActionListener() {
                @Override public void onSuccess(IMqttToken token) {
                    main.post(() -> finishDisconnect(target, "Desconectado del broker MQTT."));
                }

                @Override public void onFailure(IMqttToken token, Throwable error) {
                    main.post(() -> {
                        MqttDiagnosticLog.error(MqttDiagnosticLog.CONNECTION_TAG,
                                "DISCONNECT_FAILED", connectionDetails(), error);
                        finishDisconnect(target,
                                "Se cerró la conexión local tras un error al desconectar.");
                    });
                }
            });
        } catch (MqttException error) {
            MqttDiagnosticLog.error(MqttDiagnosticLog.CONNECTION_TAG,
                    "DISCONNECT_START_FAILED", connectionDetails(), error);
            finishDisconnect(target, "Se cerró la conexión local tras un error al desconectar.");
        }
    }

    public boolean subscribeTo(String topic) {
        String normalized = topic == null ? "" : topic.trim();
        MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                "SUBSCRIBE_REQUEST", connectionDetails() + " requestedTopic=" + normalized);
        if (!isValidTopic(normalized)) {
            status = "El tópico es obligatorio, máximo 128 caracteres y no puede contener espacios, + o #.";
            MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                    "SUBSCRIBE_REJECTED", connectionDetails() + " reason=invalid-topic");
            notifyState();
            return false;
        }
        if (client == null || !client.isConnected()) {
            status = "Conéctate al broker antes de suscribirte.";
            MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                    "SUBSCRIBE_REJECTED", connectionDetails() + " reason=not-connected");
            notifyState();
            return false;
        }
        if (normalized.equals(activeTopic) || normalized.equals(pendingTopic)) {
            MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                    "SUBSCRIBE_SKIPPED", connectionDetails() + " reason=already-active-or-pending");
            return true;
        }
        if (changingSubscription) {
            desiredTopic = normalized;
            status = "Cambiando la suscripción al tópico " + normalized + "…";
            notifyState();
            return true;
        }
        if (pendingTopic != null) {
            desiredTopic = normalized;
            status = "Actualizando la suscripción al tópico " + normalized + "…";
            notifyState();
            return true;
        }
        desiredTopic = normalized;
        String previous = activeTopic;
        activeTopic = null;
        if (previous == null) {
            subscribeDesiredTopic(client, normalized);
        } else {
            MqttAsyncClient target = client;
            changingSubscription = true;
            status = "Cambiando la suscripción al tópico " + normalized + "…";
            MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                    "UNSUBSCRIBE_START", connectionDetails() + " topic=" + previous +
                            " requestedTopic=" + normalized);
            notifyState();
            try {
                target.unsubscribe(previous, null, new IMqttActionListener() {
                    @Override public void onSuccess(IMqttToken token) {
                        main.post(() -> {
                            MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                                    "UNSUBSCRIBE_SUCCESS", connectionDetails() + " topic=" + previous);
                            changingSubscription = false;
                            String next = desiredTopic;
                            if (isCurrent(target) && next != null) subscribeDesiredTopic(target, next);
                        });
                    }

                    @Override public void onFailure(IMqttToken token, Throwable error) {
                        main.post(() -> {
                            MqttDiagnosticLog.error(MqttDiagnosticLog.CONNECTION_TAG,
                                    "UNSUBSCRIBE_FAILED", connectionDetails() + " topic=" + previous, error);
                            changingSubscription = false;
                            if (isCurrent(target)) {
                                activeTopic = previous;
                                desiredTopic = previous;
                                status = "No se pudo reemplazar la suscripción: " + safeMessage(error);
                                pendingTopic = null;
                                notifyState();
                            }
                        });
                    }
                });
            } catch (MqttException error) {
                MqttDiagnosticLog.error(MqttDiagnosticLog.CONNECTION_TAG,
                        "UNSUBSCRIBE_START_FAILED", connectionDetails() + " topic=" + previous, error);
                changingSubscription = false;
                activeTopic = previous;
                desiredTopic = previous;
                status = "No se pudo reemplazar la suscripción: " + safeMessage(error);
                pendingTopic = null;
                notifyState();
                return false;
            }
        }
        return true;
    }

    private void subscribeDesiredTopic(MqttAsyncClient target, String topic) {
        if (!isCurrent(target) || !target.isConnected() || !topic.equals(desiredTopic) ||
                topic.equals(activeTopic) || topic.equals(pendingTopic)) return;
        pendingTopic = topic;
        MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                "SUBSCRIBE_START", connectionDetails() + " topic=" + topic + " qos=1");
        try {
            target.subscribe(topic, 1, null, new IMqttActionListener() {
                @Override public void onSuccess(IMqttToken token) {
                    main.post(() -> {
                        if (!isCurrent(target)) return;
                        activeTopic = topic;
                        pendingTopic = null;
                        if (!topic.equals(desiredTopic)) {
                            String next = desiredTopic;
                            if (next != null) subscribeTo(next);
                            return;
                        }
                        status = "Suscrito al tópico " + topic;
                        MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                                "SUBSCRIBE_SUCCESS", connectionDetails());
                        notifyState();
                    });
                }

                @Override public void onFailure(IMqttToken token, Throwable error) {
                    main.post(() -> {
                        if (!isCurrent(target)) return;
                        pendingTopic = null;
                        if (!topic.equals(desiredTopic)) {
                            String next = desiredTopic;
                            if (next != null) subscribeDesiredTopic(target, next);
                            return;
                        }
                        status = "No se pudo suscribir: " + safeMessage(error);
                        MqttDiagnosticLog.error(MqttDiagnosticLog.CONNECTION_TAG,
                                "SUBSCRIBE_FAILED", connectionDetails() + " topic=" + topic, error);
                        notifyState();
                    });
                }
            });
        } catch (MqttException error) {
            pendingTopic = null;
            status = "No se pudo iniciar la suscripción: " + safeMessage(error);
            MqttDiagnosticLog.error(MqttDiagnosticLog.CONNECTION_TAG,
                    "SUBSCRIBE_START_FAILED", connectionDetails() + " topic=" + topic, error);
            notifyState();
        }
    }

    public boolean publishMessage(String topic, String text) {
        String normalizedTopic = topic == null ? "" : topic.trim();
        String normalizedText = text == null ? "" : text.trim();
        if (client == null || !client.isConnected()) {
            status = "Conéctate al broker antes de publicar.";
            notifyState();
            return false;
        }
        if (!isValidTopic(normalizedTopic)) {
            status = "El tópico es obligatorio, máximo 128 caracteres y no puede contener espacios, + o #.";
            notifyState();
            return false;
        }
        if (normalizedText.isEmpty() || normalizedText.length() > 500) {
            status = normalizedText.isEmpty() ? "Escribe un mensaje de demostración." :
                    "El mensaje no puede superar 500 caracteres.";
            notifyState();
            return false;
        }
        MqttAsyncClient target = client;
        MqttMessage message = new MqttMessage(normalizedText.getBytes(StandardCharsets.UTF_8));
        message.setQos(1);
        status = "Publicando mensaje…";
        String eventId = MqttDiagnosticLog.eventId(normalizedText);
        String publishDetails = connectionDetails() + " topic=" + normalizedTopic +
                " eventId=" + eventId + " payload=" + MqttDiagnosticLog.safePayload(normalizedText);
        MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                "MANUAL_PUBLISH_START", publishDetails);
        notifyState();
        try {
            target.publish(normalizedTopic, message, null, new IMqttActionListener() {
                @Override public void onSuccess(IMqttToken token) {
                    main.post(() -> {
                        if (!isCurrent(target)) return;
                        history.add("PUBLICADO", normalizedTopic, normalizedText);
                        status = "Mensaje publicado y confirmado en " + normalizedTopic;
                        MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                                "MANUAL_PUBLISH_SUCCESS", publishDetails + " messageId=" + token.getMessageId());
                        notifyMessages();
                        notifyState();
                    });
                }

                @Override public void onFailure(IMqttToken token, Throwable error) {
                    main.post(() -> {
                        if (!isCurrent(target)) return;
                        status = "No se pudo publicar: " + safeMessage(error);
                        MqttDiagnosticLog.error(MqttDiagnosticLog.CONNECTION_TAG,
                                "MANUAL_PUBLISH_FAILED", publishDetails, error);
                        notifyState();
                    });
                }
            });
            return true;
        } catch (MqttException error) {
            status = "No se pudo iniciar la publicación: " + safeMessage(error);
            MqttDiagnosticLog.error(MqttDiagnosticLog.CONNECTION_TAG,
                    "MANUAL_PUBLISH_START_FAILED", publishDetails, error);
            notifyState();
            return false;
        }
    }

    @Override public void connectComplete(boolean reconnect, String serverURI) {
        main.post(() -> {
            if (destroyed || client == null) return;
            connecting = false;
            reconnecting = false;
            if (reconnect) {
                activeTopic = null;
                pendingTopic = null;
                changingSubscription = false;
            }
            status = reconnect ? "Conexión MQTT restablecida." : "Conectado al broker MQTT.";
            MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                    "CONNECT_COMPLETE", connectionDetails() + " reconnect=" + reconnect +
                            " serverURI=" + serverURI);
            notifyState();
            if (reconnect && desiredTopic != null && client != null) {
                subscribeDesiredTopic(client, desiredTopic);
            }
        });
    }

    @Override public void connectionLost(Throwable cause) {
        main.post(() -> {
            if (destroyed) return;
            activeTopic = null;
            pendingTopic = null;
            changingSubscription = false;
            reconnecting = true;
            status = "Se perdió la conexión. Intentando reconectar automáticamente… " + safeMessage(cause);
            MqttDiagnosticLog.error(MqttDiagnosticLog.CONNECTION_TAG,
                    "CONNECTION_LOST", connectionDetails(), cause);
            notifyState();
        });
    }

    @Override public void messageArrived(String topic, MqttMessage message) {
        String text = new String(message.getPayload(), StandardCharsets.UTF_8);
        main.post(() -> {
            MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG, "MESSAGE_ARRIVED",
                    connectionDetails() + " topic=" + topic + " eventId=" + MqttDiagnosticLog.eventId(text) +
                            " payload=" + MqttDiagnosticLog.safePayload(text));
            recordIncomingMessage(topic, text);
        });
    }

    /** Shared callback path, package-visible to verify message retention without a live broker. */
    void recordIncomingMessage(String topic, String payload) {
        history.add("RECIBIDO", topic, payload);
        status = "Mensaje recibido en " + topic;
        notifyMessages();
        notifyState();
    }

    @Override public void deliveryComplete(IMqttDeliveryToken token) {
        MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG, "MANUAL_DELIVERY_COMPLETE",
                connectionDetails() + " messageId=" + token.getMessageId() +
                        " topics=" + java.util.Arrays.toString(token.getTopics()));
    }

    private void finishDisconnect(MqttAsyncClient target, String message) {
        closeClient(target);
        if (client == target) client = null;
        connecting = false;
        reconnecting = false;
        disconnecting = false;
        activeTopic = null;
        pendingTopic = null;
        changingSubscription = false;
        status = message;
        MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                "CONNECTION_ENDED", connectionDetails() + " status=" + message);
        notifyState();
    }

    private boolean isCurrent(MqttAsyncClient target) { return !destroyed && client == target; }

    private void closeClient(MqttAsyncClient target) {
        if (target == null) return;
        try { target.close(); } catch (MqttException ignored) { }
    }

    private boolean isValidTopic(String topic) {
        return !topic.isEmpty() && topic.length() <= 128 && !topic.contains(" ") &&
                !topic.contains("+") && !topic.contains("#");
    }

    private String safeMessage(Throwable error) {
        if (error == null || error.getMessage() == null || error.getMessage().trim().isEmpty()) {
            return "revisa internet y la disponibilidad del broker público.";
        }
        return error.getMessage();
    }

    private void notifyState() {
        State state = getState();
        MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG, "STATE_CHANGED", connectionDetails());
        for (Listener listener : new ArrayList<>(listeners)) listener.onMqttStateChanged(state);
    }

    private String connectionDetails() {
        boolean connected = client != null && client.isConnected();
        return "broker=" + MqttBrokerConfig.BROKER_URI + " connected=" + connected +
                " connecting=" + connecting + " reconnecting=" + reconnecting +
                " disconnecting=" + disconnecting + " desiredTopic=" + safeTopic(desiredTopic) +
                " activeTopic=" + safeTopic(activeTopic) + " pendingTopic=" + safeTopic(pendingTopic);
    }

    private String safeTopic(String topic) { return topic == null ? "-" : topic; }

    private void notifyMessages() {
        List<MqttMessageHistory.Entry> messages = history.snapshot();
        for (Listener listener : new ArrayList<>(listeners)) listener.onMqttMessagesChanged(messages);
    }

    @Override public void onDestroy() {
        destroyed = true;
        listeners.clear();
        MqttAsyncClient target = client;
        MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                "SERVICE_DESTROYED", connectionDetails());
        client = null;
        if (target != null) {
            try {
                if (target.isConnected()) {
                    MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                            "SERVICE_DISCONNECT_START", "broker=" + MqttBrokerConfig.BROKER_URI);
                    target.disconnect(0, null, new IMqttActionListener() {
                        @Override public void onSuccess(IMqttToken token) {
                            MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                                    "SERVICE_DISCONNECT_COMPLETE", "broker=" + MqttBrokerConfig.BROKER_URI);
                            closeClient(target);
                        }
                        @Override public void onFailure(IMqttToken token, Throwable error) {
                            MqttDiagnosticLog.error(MqttDiagnosticLog.CONNECTION_TAG,
                                    "SERVICE_DISCONNECT_FAILED", "broker=" + MqttBrokerConfig.BROKER_URI, error);
                            closeClient(target);
                        }
                    });
                } else {
                    MqttDiagnosticLog.info(MqttDiagnosticLog.CONNECTION_TAG,
                            "SERVICE_CLIENT_CLOSED", "broker=" + MqttBrokerConfig.BROKER_URI + " connected=false");
                    closeClient(target);
                }
            } catch (MqttException ignored) {
                MqttDiagnosticLog.error(MqttDiagnosticLog.CONNECTION_TAG,
                        "SERVICE_DISCONNECT_START_FAILED", "broker=" + MqttBrokerConfig.BROKER_URI, ignored);
                closeClient(target);
            }
        }
        super.onDestroy();
    }
}
