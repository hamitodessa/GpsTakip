package com.hamit;

import android.app.Application;

public class GpsApplication extends Application {
    @Override public void onCreate() {
        super.onCreate();
        VehicleEventReceiver.register(this);
    }
}
