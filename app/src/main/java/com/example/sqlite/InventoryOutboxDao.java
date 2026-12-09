package com.example.sqlite;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

/** Claims and acknowledges durable Firebase/MQTT work without holding a DB transaction over network I/O. */
final class InventoryOutboxDao {
    static final class ProductEvent {
        final long id;
        final String productUuid;
        final int revision;
        final String payload;

        ProductEvent(long id, String productUuid, int revision, String payload) {
            this.id = id;
            this.productUuid = productUuid;
            this.revision = revision;
            this.payload = payload;
        }
    }

    static final class AlertEvent {
        final String eventId;
        final String payload;

        AlertEvent(String eventId, String payload) {
            this.eventId = eventId;
            this.payload = payload;
        }
    }

    private final DBHelper helper;
    private final boolean ownsHelper;

    InventoryOutboxDao(Context context) {
        helper = new DBHelper(context.getApplicationContext());
        ownsHelper = true;
    }

    InventoryOutboxDao(DBHelper helper) {
        this.helper = helper;
        ownsHelper = false;
    }

    ProductEvent claimNextProductEvent() {
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            ProductEvent event = null;
            try (Cursor c = db.rawQuery(
                    "SELECT id_sync,product_uuid,revision,payload FROM PRODUCT_SYNC_OUTBOX " +
                            "WHERE estado IN ('PENDIENTE','EN_PROCESO') ORDER BY id_sync LIMIT 1", null)) {
                if (c.moveToFirst()) event = new ProductEvent(c.getLong(0), c.getString(1), c.getInt(2), c.getString(3));
            }
            if (event != null) {
                db.execSQL("UPDATE PRODUCT_SYNC_OUTBOX SET estado='EN_PROCESO',intentos=intentos+1 WHERE id_sync=?",
                        new Object[]{event.id});
            }
            db.setTransactionSuccessful();
            return event;
        } finally {
            db.endTransaction();
            db.close();
        }
    }

    void confirmProductEvent(long id) {
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            db.execSQL("UPDATE PRODUCT_SYNC_OUTBOX SET estado='CONFIRMADA',ultimo_error='' WHERE id_sync=?", new Object[]{id});
            db.execSQL("UPDATE STOCK_ALERT_OUTBOX SET estado='PENDIENTE' WHERE sync_id=? AND estado='ESPERA_FIREBASE'", new Object[]{id});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
            db.close();
        }
    }

    void retryProductEvent(long id, String message) {
        updateProductEvent(id, "PENDIENTE", message);
    }

    void rejectProductEvent(long id, String message) {
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            db.execSQL("UPDATE PRODUCT_SYNC_OUTBOX SET estado='RECHAZADA',ultimo_error=? WHERE id_sync=?", new Object[]{message, id});
            db.execSQL("UPDATE STOCK_ALERT_OUTBOX SET estado='RECHAZADA',ultimo_error=? WHERE sync_id=? AND estado='ESPERA_FIREBASE'",
                    new Object[]{message, id});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
            db.close();
        }
    }

    private void updateProductEvent(long id, String state, String message) {
        SQLiteDatabase db = helper.getWritableDatabase();
        try {
            db.execSQL("UPDATE PRODUCT_SYNC_OUTBOX SET estado=?,ultimo_error=? WHERE id_sync=?", new Object[]{state, safe(message), id});
        } finally {
            db.close();
        }
    }

    AlertEvent claimNextAlert() {
        SQLiteDatabase db = helper.getWritableDatabase();
        db.beginTransaction();
        try {
            AlertEvent event = null;
            try (Cursor c = db.rawQuery(
                    "SELECT event_id,payload FROM STOCK_ALERT_OUTBOX WHERE estado IN ('PENDIENTE','EN_PROCESO') " +
                            "ORDER BY creado_en,event_id LIMIT 1", null)) {
                if (c.moveToFirst()) event = new AlertEvent(c.getString(0), c.getString(1));
            }
            if (event != null) db.execSQL("UPDATE STOCK_ALERT_OUTBOX SET estado='EN_PROCESO',intentos=intentos+1 WHERE event_id=?",
                    new Object[]{event.eventId});
            db.setTransactionSuccessful();
            return event;
        } finally {
            db.endTransaction();
            db.close();
        }
    }

    void markAlertPublished(String eventId) {
        updateAlert(eventId, "PUBLICADA", "");
    }

    void retryAlert(String eventId, String message) {
        updateAlert(eventId, "PENDIENTE", message);
    }

    void rejectAlert(String eventId, String message) {
        updateAlert(eventId, "RECHAZADA", message);
    }

    private void updateAlert(String eventId, String state, String message) {
        SQLiteDatabase db = helper.getWritableDatabase();
        try {
            db.execSQL("UPDATE STOCK_ALERT_OUTBOX SET estado=?,ultimo_error=? WHERE event_id=?",
                    new Object[]{state, safe(message), eventId});
        } finally {
            db.close();
        }
    }

    private String safe(String message) {
        return message == null ? "Error sin detalle" : message;
    }

    void close() {
        if (ownsHelper) helper.close();
    }
}
