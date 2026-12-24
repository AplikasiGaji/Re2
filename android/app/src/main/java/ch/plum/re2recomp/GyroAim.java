package ch.plum.re2recomp;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.view.Surface;

import java.util.function.BooleanSupplier;

/** Aiming by turning the phone: the gyroscope's turn rate is added to the game's mouse look. */
final class GyroAim implements SensorEventListener {
    private final Re2Activity game;
    private final SensorManager sensors;
    private final Sensor gyro;
    private final BooleanSupplier paused;
    private final float gain;
    private long last;

    /** sensitivity is 1..10. */
    GyroAim(Re2Activity game, int sensitivity, BooleanSupplier paused) {
        this.game = game;
        this.paused = paused;
        sensors = (SensorManager) game.getSystemService(Context.SENSOR_SERVICE);
        gyro = sensors == null ? null : sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
        gain = 0.09f * Math.max(1, Math.min(10, sensitivity));      // screen widths per radian turned
    }

    void start() {
        last = 0;
        if (gyro != null) sensors.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME);
    }

    void stop() {
        if (gyro != null) sensors.unregisterListener(this);
    }

    @SuppressWarnings("deprecation")
    @Override public void onSensorChanged(SensorEvent e) {
        float dt = last == 0 ? 0 : (e.timestamp - last) * 1e-9f;
        last = e.timestamp;
        if (dt <= 0 || dt > 0.1f || paused.getAsBoolean()) return;
        float x = e.values[0], y = e.values[1];
        if (Math.abs(x) < 0.02f) x = 0;             // hand tremor and sensor noise
        if (Math.abs(y) < 0.02f) y = 0;
        if (x == 0 && y == 0) return;
        int turn = game.getWindowManager().getDefaultDisplay().getRotation();
        float yaw, pitch;
        if (turn == Surface.ROTATION_270) { yaw = x; pitch = -y; }
        else if (turn == Surface.ROTATION_90) { yaw = -x; pitch = y; }
        else { yaw = -y; pitch = -x; }
        try {
            Re2Activity.nativeLook(yaw * dt * gain, pitch * dt * gain);
        } catch (UnsatisfiedLinkError ignored) { }
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }
}
