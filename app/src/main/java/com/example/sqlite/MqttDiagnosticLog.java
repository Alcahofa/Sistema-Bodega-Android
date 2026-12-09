package com.example.sqlite;

import android.util.Log;

import org.eclipse.paho.client.mqttv3.MqttException;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

/** Timestamped, credential-safe Logcat helpers for MQTT diagnostics. */
final class MqttDiagnosticLog {
    static final String PUBLISHER_TAG = "MqttAlertPub";
    static final String CONNECTION_TAG = "MqttConnection";
    static final String ACTIVITY_TAG = "MqttActivity";
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern(
            "uuuu-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US);

    private MqttDiagnosticLog() { }

    static void info(String tag, String event, String details) {
        String line = timestamp() + " " + event + " " + clean(details);
        try { Log.i(tag, line); }
        catch (RuntimeException androidStub) { System.out.println(tag + ": " + line); }
    }

    static void error(String tag, String event, String details, Throwable error) {
        String message = error == null ? "unknown" : error.getClass().getSimpleName() + ": " + clean(error.getMessage());
        MqttException mqttError = findMqttException(error);
        if (mqttError != null) message += " mqttCode=" + mqttError.getReasonCode();
        String line = timestamp() + " " + event + " " + clean(details) + " error=" + message;
        try { Log.e(tag, line); }
        catch (RuntimeException androidStub) { System.err.println(tag + ": " + line); }
    }

    static String timestamp() {
        return OffsetDateTime.now().format(TIMESTAMP);
    }

    static String newAttemptId() { return UUID.randomUUID().toString(); }

    static String eventId(String payload) {
        try {
            String eventId = new JSONObject(payload).optString("eventId", "");
            return UUID.fromString(eventId).toString();
        } catch (Exception ignored) {
            return "-";
        }
    }

    /** Only stock-alert fields are safe to log in full; arbitrary demo payloads are redacted. */
    static String safePayload(String payload) {
        if (payload == null) return "<redacted bytes=0>";
        try {
            JSONObject input = new JSONObject(payload);
            String eventId = input.optString("eventId", "");
            if ("STOCK_BAJO".equals(input.optString("tipo")) &&
                    isUuid(eventId) &&
                    input.optString("bodegaId", "").matches("[A-Za-z0-9_-]{1,80}") &&
                    input.opt("fecha") instanceof Number) {
                JSONObject safe = new JSONObject();
                safe.put("eventId", eventId);
                safe.put("tipo", "STOCK_BAJO");
                safe.put("bodegaId", input.optString("bodegaId"));
                safe.put("fecha", input.optLong("fecha"));
                return safe.toString();
            }
        } catch (JSONException ignored) { }
        int bytes = payload.getBytes(StandardCharsets.UTF_8).length;
        String eventId = eventId(payload);
        return "<redacted bytes=" + bytes + ("-".equals(eventId) ? "" : " eventId=" + eventId) + ">";
    }

    private static boolean isUuid(String value) {
        try { UUID.fromString(value); return true; }
        catch (Exception ignored) { return false; }
    }

    private static MqttException findMqttException(Throwable error) {
        Throwable current = error;
        while (current != null) {
            if (current instanceof MqttException) return (MqttException) current;
            current = current.getCause();
        }
        return null;
    }

    private static String clean(String value) {
        if (value == null) return "";
        String cleaned = value.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
        return cleaned.length() > 300 ? cleaned.substring(0, 300) + "…" : cleaned;
    }
}
