package com.example.sqlite;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.FirebaseDatabase;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/** Writes deterministic product snapshots to the evaluation inventory path. */
final class FirebaseProductSyncRepository {
    private static final long TIMEOUT_SECONDS = 30;
    static final class FirebaseWriteException extends Exception {
        final int code;
        final boolean terminal;

        FirebaseWriteException(int code, String message) {
            super(message);
            this.code = code;
            this.terminal = code == DatabaseError.PERMISSION_DENIED;
        }
    }
    interface ProductWriter {
        void write(String path, Map<String, Object> snapshot) throws Exception;
    }
    private final ProductWriter writer;

    FirebaseProductSyncRepository() {
        writer = (path, snapshot) -> {
            if (FirebaseAuth.getInstance().getCurrentUser() == null) {
                throw new IllegalStateException("No hay una sesión Firebase autenticada.");
            }
            DatabaseReference product = FirebaseDatabase.getInstance(InventorySyncConfig.DATABASE_URL).getReference(path);
            CountDownLatch finished = new CountDownLatch(1);
            AtomicReference<DatabaseError> failure = new AtomicReference<>();
            product.setValue(snapshot, (error, reference) -> {
                if (error != null) failure.set(error);
                finished.countDown();
            });
            if (!finished.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new TimeoutException("Firebase no confirmó la escritura dentro del plazo.");
            }
            DatabaseError error = failure.get();
            if (error != null) throw new FirebaseWriteException(error.getCode(), error.getMessage());
        };
    }

    FirebaseProductSyncRepository(ProductWriter writer) {
        this.writer = writer;
    }

    void ensureAnonymousSession() throws Exception {
        FirebaseAuth auth = FirebaseAuth.getInstance();
        if (auth.getCurrentUser() == null) {
            Tasks.await(auth.signInAnonymously(), TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
    }

    void upsert(String productUuid, String jsonSnapshot) throws Exception {
        Map<String, Object> snapshot;
        try {
            snapshot = parseSnapshot(jsonSnapshot);
        } catch (Exception invalid) {
            throw new IllegalArgumentException("El snapshot del producto no tiene un formato válido.", invalid);
        }
        if (!productUuid.equals(snapshot.get("productUuid"))) {
            throw new IllegalArgumentException("El UUID del snapshot no coincide con su clave Firebase.");
        }
        writer.write("bodegas/" + InventorySyncConfig.BODEGA_ID + "/productos/" + productUuid, snapshot);
    }

    private Map<String, Object> parseSnapshot(String json) throws Exception {
        JSONObject object = new JSONObject(json);
        Map<String, Object> values = new HashMap<>();
        Iterator<String> keys = object.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            Object value = object.get(key);
            if (value == JSONObject.NULL) value = null;
            values.put(key, value);
        }
        return values;
    }
}
