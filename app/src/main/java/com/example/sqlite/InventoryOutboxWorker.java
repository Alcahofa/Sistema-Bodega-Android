package com.example.sqlite;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONObject;

/** Processes persisted Firebase snapshots first, then the alerts released by those writes. */
public final class InventoryOutboxWorker extends Worker {
    public InventoryOutboxWorker(@NonNull Context context, @NonNull WorkerParameters parameters) {
        super(context, parameters);
    }

    @NonNull @Override public Result doWork() {
        InventoryOutboxDao outbox = new InventoryOutboxDao(getApplicationContext());
        FirebaseProductSyncRepository firebase = new FirebaseProductSyncRepository();
        MqttStockAlertPublisher mqtt = new MqttStockAlertPublisher();
        try {
            while (!isStopped()) {
                InventoryOutboxDao.ProductEvent event = outbox.claimNextProductEvent();
                if (event == null) break;
                try {
                    firebase.ensureAnonymousSession();
                    firebase.upsert(event.productUuid, event.payload);
                    outbox.confirmProductEvent(event.id);
                    if (!publishReadyAlerts(outbox, mqtt)) return Result.retry();
                } catch (FirebaseProductSyncRepository.FirebaseWriteException error) {
                    if (error.terminal) {
                        outbox.rejectProductEvent(event.id, message(error));
                        continue;
                    }
                    outbox.retryProductEvent(event.id, message(error));
                    return Result.retry();
                } catch (IllegalArgumentException invalid) {
                    outbox.rejectProductEvent(event.id, message(invalid));
                    continue;
                } catch (Exception error) {
                    outbox.retryProductEvent(event.id, message(error));
                    return Result.retry();
                }
            }
            if (!publishReadyAlerts(outbox, mqtt)) return Result.retry();
            return Result.success();
        } catch (Exception error) {
            return Result.retry();
        } finally {
            outbox.close();
        }
    }

    private boolean publishReadyAlerts(InventoryOutboxDao outbox, MqttStockAlertPublisher mqtt) {
        while (!isStopped()) {
            InventoryOutboxDao.AlertEvent alert = outbox.claimNextAlert();
            if (alert == null) return true;
            try {
                validateAlert(alert.payload, alert.eventId);
                long timestamp = new JSONObject(alert.payload).optLong("fecha", 0L);
                mqtt.publish(alert.eventId, timestamp);
                outbox.markAlertPublished(alert.eventId);
            } catch (IllegalArgumentException invalid) {
                outbox.rejectAlert(alert.eventId, message(invalid));
            } catch (Exception error) {
                outbox.retryAlert(alert.eventId, message(error));
                return false;
            }
        }
        return true;
    }

    private void validateAlert(String payload, String expectedEventId) {
        try {
            JSONObject alert = new JSONObject(payload);
            if (!expectedEventId.equals(alert.optString("eventId")) ||
                    alert.optString("productUuid").isEmpty() ||
                    !InventorySyncConfig.BODEGA_ID.equals(alert.optString("bodegaId"))) {
                throw new IllegalArgumentException("El evento de alerta persistido no es válido.");
            }
        } catch (org.json.JSONException invalid) {
            throw new IllegalArgumentException("El evento de alerta persistido no tiene JSON válido.", invalid);
        }
    }

    private String message(Exception error) {
        String detail = error.getMessage();
        return detail == null || detail.trim().isEmpty() ? error.getClass().getSimpleName() : detail;
    }
}
