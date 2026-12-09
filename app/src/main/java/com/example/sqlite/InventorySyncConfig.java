package com.example.sqlite;

/** Shared inventory path for this single-installation evaluation build. */
final class InventorySyncConfig {
    static final String DATABASE_URL = "https://sistema-bodega-android-default-rtdb.firebaseio.com/";
    static final String BODEGA_ID = "bodega-evaluacion";
    static final String UNIQUE_WORK_NAME = "inventory-firebase-mqtt-outbox";

    private InventorySyncConfig() { }
}
