package com.example.sqlite;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class FirebaseProductSyncRepositoryTest {
    @Test public void retriesUseTheSameFirebaseProductPathAndReplaceTheSnapshot() throws Exception {
        Map<String, Map<String, Object>> remote = new HashMap<>();
        FirebaseProductSyncRepository repository = new FirebaseProductSyncRepository(remote::put);
        String uuid = "8c1224ee-24e4-45e0-a0a3-e7e7fb10b688";

        repository.upsert(uuid, snapshot(uuid, 1, 4));
        repository.upsert(uuid, snapshot(uuid, 1, 4));
        assertEquals(1, remote.size());

        repository.upsert(uuid, snapshot(uuid, 2, 7));
        assertEquals(1, remote.size());
        String path = "bodegas/" + InventorySyncConfig.BODEGA_ID + "/productos/" + uuid;
        assertTrue(remote.containsKey(path));
        assertEquals(2, remote.get(path).get("revision"));
        assertEquals(7, remote.get(path).get("stock_actual"));
    }

    private String snapshot(String uuid, int revision, int stock) {
        return "{\"productUuid\":\"" + uuid + "\",\"sku_codigo\":\"S-1\",\"codigo_barras\":\"\"," +
                "\"nombre\":\"Prueba\",\"descripcion\":\"\",\"stock_actual\":" + stock + "," +
                "\"stock_minimo\":2,\"unidad_medida\":\"unidad\",\"categoria_nombre\":\"General\"," +
                "\"activo\":true,\"revision\":" + revision + ",\"actualizado_en\":123456}";
    }
}
