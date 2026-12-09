package com.example.sqlite;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class MqttConnectionServiceLifecycleTest {
    @Test public void startedServiceRetainsReceivedMessagesAfterScreenUnbinds() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Intent intent = new Intent(context, MqttConnectionService.class);
        BoundService first = null;
        BoundService reopened = null;
        try {
            context.startService(intent);
            first = bind(context, intent);
            first.service.recordIncomingMessage(
                    StockAlertMqttConfig.topic(InventorySyncConfig.BODEGA_ID),
                    "{\"eventId\":\"test-event\",\"tipo\":\"STOCK_BAJO\"}");
            context.unbindService(first.connection);
            first = null;

            reopened = bind(context, intent);
            assertNotNull(reopened.service);
            assertEquals(1, reopened.service.getMessages().size());
            assertTrue(reopened.service.getMessages().get(0).payload.contains("test-event"));
            assertEquals(StockAlertMqttConfig.topic(InventorySyncConfig.BODEGA_ID),
                    reopened.service.getMessages().get(0).topic);
        } finally {
            if (first != null) context.unbindService(first.connection);
            if (reopened != null) context.unbindService(reopened.connection);
            context.stopService(intent);
        }
    }

    private BoundService bind(Context context, Intent intent) throws InterruptedException {
        CountDownLatch connected = new CountDownLatch(1);
        AtomicReference<MqttConnectionService> reference = new AtomicReference<>();
        ServiceConnection connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                reference.set(((MqttConnectionService.LocalBinder) binder).getService());
                connected.countDown();
            }
            @Override public void onServiceDisconnected(ComponentName name) { }
        };
        if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) {
            throw new AssertionError("No se pudo enlazar MqttConnectionService");
        }
        if (!connected.await(5, TimeUnit.SECONDS)) throw new AssertionError("El servicio no respondió al enlace");
        return new BoundService(connection, reference.get());
    }

    private static final class BoundService {
        final ServiceConnection connection;
        final MqttConnectionService service;

        BoundService(ServiceConnection connection, MqttConnectionService service) {
            this.connection = connection;
            this.service = service;
        }
    }
}
