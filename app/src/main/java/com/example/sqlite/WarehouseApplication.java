package com.example.sqlite;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/** Stops the app-scoped MQTT service after the last Activity leaves the foreground. */
public final class WarehouseApplication extends Application implements Application.ActivityLifecycleCallbacks {
    private static final long BACKGROUND_STOP_DELAY_MS = 1800L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private int startedActivities;
    private final Runnable stopMqttWhenBackground = () -> {
        if (startedActivities == 0) stopService(new Intent(this, MqttConnectionService.class));
    };

    @Override public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(this);
    }

    @Override public void onActivityStarted(Activity activity) {
        startedActivities++;
        handler.removeCallbacks(stopMqttWhenBackground);
    }

    @Override public void onActivityStopped(Activity activity) {
        startedActivities = Math.max(0, startedActivities - 1);
        if (startedActivities == 0) handler.postDelayed(stopMqttWhenBackground, BACKGROUND_STOP_DELAY_MS);
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) { }
    @Override public void onActivityResumed(Activity activity) { }
    @Override public void onActivityPaused(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
    @Override public void onActivityDestroyed(Activity activity) { }
}
