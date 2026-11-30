package com.ffps.fwave;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.ar.core.ArCoreApk;
import com.google.ar.core.Config;
import com.google.ar.core.Frame;
import com.google.ar.core.Session;
import com.google.ar.core.TrackingState;
import com.google.ar.core.exceptions.CameraNotAvailableException;
import com.google.ar.core.exceptions.UnavailableArcoreNotInstalledException;
import com.google.ar.core.exceptions.UnavailableApkTooOldException;
import com.google.ar.core.exceptions.UnavailableSdkTooOldException;
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

public class MainActivity extends Activity implements GLSurfaceView.Renderer {
    private static final int CAMERA_REQUEST = 10;
    private GLSurfaceView glView;
    private TextView signalText, statusText, mapText;
    private Button anchorButton, finishButton;
    private Session session;
    private boolean installRequested;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AtomicReference<PoseData> latestPose = new AtomicReference<>();
    private final List<Sample> samples = new ArrayList<>();
    private final List<Pass> passes = new ArrayList<>();
    private PoseData firstAnchor;
    private PoseData passAnchor;
    private float baseYaw;
    private boolean passActive;
    private int sampleCount;
    private int lastRssi = Integer.MIN_VALUE;
    private long lastSampleAt;

    private final Runnable sampler = new Runnable() {
        @Override public void run() {
            if (passActive) sampleWifi();
            handler.postDelayed(this, 500);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN);
        buildUi();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_REQUEST);
        } else {
            startAr();
        }
        handler.post(sampler);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(12, 23, 29));
        glView = new GLSurfaceView(this);
        glView.setEGLContextClientVersion(2);
        glView.setRenderer(this);
        glView.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        root.addView(glView, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout panel = new LinearLayout(this);
        panel.setPadding(16, 12, 16, 14);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(Color.rgb(12, 23, 29));
        signalText = text("Wi-Fi: ожидание", 22, Color.WHITE);
        statusText = text("Запустите ARCore и дождитесь трекинга", 14, 0xffb8c8ce);
        mapText = text("Обходов: 0   Точек: 0", 14, 0xffb8c8ce);
        panel.addView(signalText);
        panel.addView(statusText);
        panel.addView(mapText);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.CENTER);
        anchorButton = new Button(this);
        anchorButton.setText("Я возле точки доступа");
        anchorButton.setOnClickListener(v -> setAnchor());
        finishButton = new Button(this);
        finishButton.setText("Завершить обход");
        finishButton.setEnabled(false);
        finishButton.setOnClickListener(v -> finishPass());
        buttons.addView(anchorButton, new LinearLayout.LayoutParams(0, -2, 1));
        buttons.addView(finishButton, new LinearLayout.LayoutParams(0, -2, 1));
        panel.addView(buttons);
        root.addView(panel);
        setContentView(root);
    }

    private TextView text(String value, int size, int color) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setPadding(0, 5, 0, 5);
        return t;
    }

    private void startAr() {
        try {
            ArCoreApk.InstallStatus install = ArCoreApk.getInstance().requestInstall(this, !installRequested);
            if (install == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                installRequested = true;
                return;
            }
            session = new Session(this);
            Config config = new Config(session);
            config.setPlaneFindingMode(Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL);
            if (session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) {
                config.setDepthMode(Config.DepthMode.AUTOMATIC);
            }
            session.configure(config);
            glView.onResume();
            session.resume();
            glView.setVisibility(View.VISIBLE);
            statusText.setText("ARCore запущен. Наведите камеру на помещение.");
        } catch (Exception e) {
            statusText.setText("ARCore: " + e.getClass().getSimpleName());
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == CAMERA_REQUEST && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startAr();
        else statusText.setText("Для позиционирования нужен доступ к камере.");
    }

    private void setAnchor() {
        PoseData pose = latestPose.get();
        if (pose == null || !pose.tracking) {
            statusText.setText("Нет AR-трекинга. Медленно перемещайте телефон, чтобы ARCore увидел окружение.");
            return;
        }
        if (passActive) finishPass();
        passAnchor = pose;
        if (firstAnchor == null) {
            firstAnchor = pose;
            baseYaw = pose.yaw;
        }
        passActive = true;
        anchorButton.setText("Точка доступа установлена");
        finishButton.setEnabled(true);
        statusText.setText(passes.isEmpty() ? "Первый обход: двигайтесь медленно." : "Новый обход: измерения будут совмещены по стартовой точке.");
        renderMapStats();
    }

    private void finishPass() {
        if (!passActive) return;
        passActive = false;
        passes.add(new Pass(sampleCount));
        anchorButton.setText("Я возле точки доступа");
        finishButton.setEnabled(false);
        statusText.setText("Обход сохранён. Можно начать следующий.");
        renderMapStats();
    }

    private void sampleWifi() {
        long now = System.currentTimeMillis();
        if (now - lastSampleAt < 450) return;
        lastSampleAt = now;
        int rssi = readRssi();
        PoseData pose = latestPose.get();
        if (rssi == Integer.MIN_VALUE || pose == null) return;
        lastRssi = rssi;
        float dx = pose.x - passAnchor.x;
        float dz = pose.z - passAnchor.z;
        float c = (float)Math.cos(baseYaw), s = (float)Math.sin(baseYaw);
        float x = dx * c - dz * s;
        float y = dx * s + dz * c;
        samples.add(new Sample(x, y, rssi, now));
        sampleCount++;
        runOnUiThread(() -> {
            signalText.setText(String.format(Locale.US, "Wi-Fi  %d dBm", rssi));
            mapText.setText(String.format(Locale.US, "Обходов: %d   Точек: %d", passes.size() + (passActive ? 1 : 0), sampleCount));
        });
    }

    private int readRssi() {
        try {
            ConnectivityManager cm = (ConnectivityManager)getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            NetworkCapabilities caps = n == null ? null : cm.getNetworkCapabilities(n);
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return Integer.MIN_VALUE;
            Object info = caps.getTransportInfo();
            return info instanceof WifiInfo ? ((WifiInfo)info).getRssi() : Integer.MIN_VALUE;
        } catch (Exception e) { return Integer.MIN_VALUE; }
    }

    private void renderMapStats() {
        mapText.setText(String.format(Locale.US, "Обходов: %d   Точек: %d", passes.size() + (passActive ? 1 : 0), sampleCount));
    }

    @Override public void onSurfaceCreated(GL10 gl, EGLConfig config) { }
    @Override public void onSurfaceChanged(GL10 gl, int width, int height) { }
    @Override public void onDrawFrame(GL10 gl) {
        if (session == null) {
            gl.glClearColor(0.03f, 0.08f, 0.1f, 1f);
            gl.glClear(GL10.GL_COLOR_BUFFER_BIT);
            return;
        }
        try {
            Frame frame = session.update();
            com.google.ar.core.Camera camera = frame.getCamera();
            boolean tracking = camera.getTrackingState() == TrackingState.TRACKING;
            if (tracking) {
                float[] t = camera.getPose().getTranslation();
                float[] q = camera.getPose().getRotationQuaternion();
                float yaw = (float)Math.atan2(2f * (q[3]*q[2] + q[0]*q[1]), 1f - 2f*(q[1]*q[1] + q[2]*q[2]));
                latestPose.set(new PoseData(t[0], t[2], yaw, true));
            } else {
                latestPose.set(new PoseData(0, 0, 0, false));
            }
            gl.glClearColor(0.03f, 0.08f, 0.1f, 1f);
            gl.glClear(GL10.GL_COLOR_BUFFER_BIT);
        } catch (CameraNotAvailableException ignored) { }
    }

    @Override protected void onResume() {
        super.onResume();
        if (glView != null) glView.onResume();
        if (session != null) try { session.resume(); } catch (CameraNotAvailableException e) { statusText.setText("Камера недоступна"); }
    }

    @Override protected void onPause() {
        super.onPause();
        handler.removeCallbacks(sampler);
        if (session != null) session.pause();
        if (glView != null) glView.onPause();
    }

    @Override protected void onDestroy() {
        if (session != null) session.close();
        super.onDestroy();
    }

    private static class PoseData {
        final float x, z, yaw; final boolean tracking;
        PoseData(float x, float z, float yaw, boolean tracking) { this.x=x; this.z=z; this.yaw=yaw; this.tracking=tracking; }
    }
    private static class Sample {
        final float x, y; final int rssi; final long time;
        Sample(float x, float y, int rssi, long time) { this.x=x; this.y=y; this.rssi=rssi; this.time=time; }
    }
    private static class Pass { final int count; Pass(int count) { this.count=count; } }
}
