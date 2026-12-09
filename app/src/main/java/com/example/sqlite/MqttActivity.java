package com.example.sqlite;

import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** MQTT controls bound to the application-scoped connection service. */
public class MqttActivity extends AppCompatActivity implements MqttConnectionService.Listener {
    private EditText topicInput;
    private EditText messageInput;
    private TextView status;
    private android.view.View connectButton;
    private android.view.View disconnectButton;
    private android.view.View subscribeButton;
    private android.view.View publishButton;
    private final ArrayList<String> messageRows = new ArrayList<>();
    private ArrayAdapter<String> messageAdapter;
    private MqttConnectionService service;
    private boolean bound;
    private String demoTopic;
    private String pendingPublishText;
    private boolean messageHistoryInitialized;
    private MqttMessageHistory.Entry lastLoggedMessage;

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            MqttConnectionService.LocalBinder local = (MqttConnectionService.LocalBinder) binder;
            service = local.getService();
            bound = true;
            if (service.getDesiredTopic() != null) topicInput.setText(service.getDesiredTopic());
            MqttConnectionService.State recovered = service.getState();
            MqttDiagnosticLog.info(MqttDiagnosticLog.ACTIVITY_TAG, "SERVICE_BOUND_STATE_RECOVERED",
                    "broker=" + MqttBrokerConfig.BROKER_URI + " connected=" + recovered.connected +
                            " connecting=" + recovered.connecting + " reconnecting=" + recovered.reconnecting +
                            " desiredTopic=" + (recovered.subscribedTopic == null ? "-" : recovered.subscribedTopic) +
                            " messageCount=" + service.getMessages().size());
            service.addListener(MqttActivity.this);
            updateControls(service.getState());
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            MqttDiagnosticLog.info(MqttDiagnosticLog.ACTIVITY_TAG,
                    "SERVICE_DISCONNECTED", "broker=" + MqttBrokerConfig.BROKER_URI);
            if (service != null) service.removeListener(MqttActivity.this);
            service = null;
            setStatus("La sesión MQTT se cerró.");
            updateControls(null);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        SessionStore session = new SessionStore(this);
        if (!session.active()) {
            finish();
            return;
        }
        setContentView(R.layout.activity_mqtt);
        topicInput = findViewById(R.id.etMqttTopic);
        messageInput = findViewById(R.id.etMqttMessage);
        status = findViewById(R.id.tvMqttStatus);
        connectButton = findViewById(R.id.btnMqttConnect);
        disconnectButton = findViewById(R.id.btnMqttDisconnect);
        subscribeButton = findViewById(R.id.btnMqttSubscribe);
        publishButton = findViewById(R.id.btnMqttPublish);
        ListView messageList = findViewById(R.id.listMqttMessages);
        messageAdapter = new ArrayAdapter<>(this, R.layout.item_list_row, messageRows);
        messageList.setAdapter(messageAdapter);

        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        demoTopic = MqttBrokerConfig.TOPIC_PREFIX + suffix;
        topicInput.setText(demoTopic);
        connectButton.setOnClickListener(v -> connectToBroker());
        disconnectButton.setOnClickListener(v -> {
            if (service != null) service.disconnect();
        });
        subscribeButton.setOnClickListener(v -> {
            if (service != null) service.subscribeTo(topicInput.getText().toString());
        });
        publishButton.setOnClickListener(v -> publishMessage());
        findViewById(R.id.btnMqttTopicDemo).setOnClickListener(v -> topicInput.setText(demoTopic));
        findViewById(R.id.btnMqttTopicAlerts).setOnClickListener(v -> topicInput.setText(
                StockAlertMqttConfig.topic(InventorySyncConfig.BODEGA_ID)));
        updateControls(null);
    }

    @Override protected void onStart() {
        super.onStart();
        Intent intent = new Intent(this, MqttConnectionService.class);
        MqttDiagnosticLog.info(MqttDiagnosticLog.ACTIVITY_TAG,
                "SERVICE_BIND_REQUEST", "broker=" + MqttBrokerConfig.BROKER_URI);
        bound = bindService(intent, serviceConnection, BIND_AUTO_CREATE);
        MqttDiagnosticLog.info(MqttDiagnosticLog.ACTIVITY_TAG,
                "SERVICE_BIND_RESULT", "bound=" + bound);
        if (!bound) setStatus("No se pudo abrir la sesión MQTT compartida.");
    }

    @Override protected void onStop() {
        MqttDiagnosticLog.info(MqttDiagnosticLog.ACTIVITY_TAG,
                "ACTIVITY_STOP", "bound=" + bound + " broker=" + MqttBrokerConfig.BROKER_URI);
        if (service != null) service.removeListener(this);
        if (bound) {
            unbindService(serviceConnection);
            bound = false;
        }
        service = null;
        super.onStop();
    }

    private void connectToBroker() {
        if (service == null) {
            setStatus("La sesión MQTT todavía se está preparando.");
            return;
        }
        startService(new Intent(this, MqttConnectionService.class));
        service.connect();
    }

    private void publishMessage() {
        if (service == null) {
            setStatus("Conéctate al broker antes de publicar.");
            return;
        }
        String text = messageInput.getText().toString().trim();
        if (service.publishMessage(topicInput.getText().toString(), text)) pendingPublishText = text;
    }

    @Override public void onMqttStateChanged(MqttConnectionService.State state) {
        if (isFinishing() || isDestroyed()) return;
        MqttDiagnosticLog.info(MqttDiagnosticLog.ACTIVITY_TAG, "SERVICE_STATE_VISIBLE",
                "connected=" + state.connected + " connecting=" + state.connecting +
                        " reconnecting=" + state.reconnecting + " disconnecting=" + state.disconnecting +
                        " topic=" + (state.subscribedTopic == null ? "-" : state.subscribedTopic) +
                        " status=" + state.status);
        setStatus(state.status);
        updateControls(state);
    }

    @Override public void onMqttMessagesChanged(List<MqttMessageHistory.Entry> messages) {
        if (isFinishing() || isDestroyed()) return;
        messageRows.clear();
        for (MqttMessageHistory.Entry entry : messages) {
            messageRows.add(String.format(Locale.getDefault(), "%s · %s\n%s",
                    entry.direction, entry.topic, entry.payload));
        }
        logNewReceivedMessages(messages);
        messageAdapter.notifyDataSetChanged();
        if (pendingPublishText != null && !messages.isEmpty() &&
                "PUBLICADO".equals(messages.get(0).direction) &&
                pendingPublishText.equals(messages.get(0).payload)) {
            pendingPublishText = null;
            messageInput.setText("");
        }
    }

    private void logNewReceivedMessages(List<MqttMessageHistory.Entry> messages) {
        if (messages.isEmpty()) {
            messageHistoryInitialized = true;
            lastLoggedMessage = null;
            return;
        }
        if (!messageHistoryInitialized) {
            for (int i = messages.size() - 1; i >= 0; i--) {
                logReceivedMessage(messages.get(i), "history-restored");
            }
            messageHistoryInitialized = true;
            lastLoggedMessage = messages.get(0);
            return;
        }

        int previousIndex = -1;
        if (lastLoggedMessage != null) {
            for (int i = 0; i < messages.size(); i++) {
                if (messages.get(i) == lastLoggedMessage) {
                    previousIndex = i;
                    break;
                }
            }
        }
        int firstNewIndex = previousIndex < 0 ? messages.size() - 1 : previousIndex - 1;
        for (int i = firstNewIndex; i >= 0; i--) {
            logReceivedMessage(messages.get(i), previousIndex < 0 ? "history-rescan" : "activity-callback");
        }
        lastLoggedMessage = messages.get(0);
    }

    private void logReceivedMessage(MqttMessageHistory.Entry entry, String source) {
        if (!"RECIBIDO".equals(entry.direction)) return;
        MqttDiagnosticLog.info(MqttDiagnosticLog.ACTIVITY_TAG, "MESSAGE_VISIBLE",
                "source=" + source + " topic=" + entry.topic +
                        " eventId=" + MqttDiagnosticLog.eventId(entry.payload) +
                        " content=" + MqttDiagnosticLog.safePayload(entry.payload));
    }

    private void updateControls(MqttConnectionService.State state) {
        if (connectButton == null) return;
        boolean connected = state != null && state.connected;
        boolean starting = state != null && (state.connecting || state.reconnecting);
        boolean disconnecting = state != null && state.disconnecting;
        connectButton.setEnabled(service != null && !connected && !starting && !disconnecting);
        disconnectButton.setEnabled(service != null && !disconnecting && (connected || starting));
        subscribeButton.setEnabled(connected && !disconnecting);
        publishButton.setEnabled(connected && !disconnecting);
    }

    private void setStatus(String text) {
        if (status != null && !isFinishing() && !isDestroyed()) status.setText(text);
    }
}
