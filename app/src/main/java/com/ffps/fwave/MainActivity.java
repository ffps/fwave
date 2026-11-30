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
import android.opengl.GLES20;
import android.opengl.GLES11Ext;
import android.graphics.Canvas;
import android.graphics.Paint;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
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
import com.google.ar.core.Coordinates2d;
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
    private MapView mapView;
    private int cameraTextureId;
    private boolean textureAssigned;
    private boolean activityResumed;
    private int cameraProgram;
    private FloatBuffer quadVertices, quadTexCoords;
    private final float[] ndcCoordinates = {-1f,-1f, 1f,-1f, -1f,1f, 1f,1f};
    private final float[] transformedCoordinates = new float[8];
    private volatile int surfaceWidth, surfaceHeight, displayRotation;
    private int passSampleStart;
    private long passStartTime;
    private Session session;
    private boolean installRequested;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AtomicReference<PoseData> latestPose = new AtomicReference<>();
    private final List<Sample> samples = new ArrayList<>();
    private final List<Pass> passes = new ArrayList<>();
    private PoseData firstAnchor;
    private PoseData passAnchor;
    private float mapForwardX, mapForwardZ;
    private float mapRightX, mapRightZ;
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
        mapView = new MapView(this);
        root.addView(mapView, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView cameraLabel = text("КАМЕРА ARCORE", 11, 0xffb8c8ce);
        cameraLabel.setPadding(dp(10), dp(3), dp(10), dp(3));
        cameraLabel.setBackgroundColor(0xff182b33);
        root.addView(cameraLabel, new LinearLayout.LayoutParams(-1, dp(22)));
        root.addView(glView, new LinearLayout.LayoutParams(-1, dp(150)));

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
            textureAssigned = false;
            glView.setVisibility(View.VISIBLE);
            if (activityResumed) session.resume();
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
        if (passActive) { finishPass(); return; }
        passAnchor = pose;
        passSampleStart = samples.size();
        passStartTime = System.currentTimeMillis();
        if (firstAnchor == null) {
            firstAnchor = pose;
            float horizontalLength = (float)Math.hypot(pose.forwardX, pose.forwardZ);
            if (horizontalLength < 0.15f) {
                statusText.setText("Направьте камеру примерно горизонтально и повторите установку точки.");
                firstAnchor = null;
                return;
            }
            mapForwardX = pose.forwardX / horizontalLength;
            mapForwardZ = pose.forwardZ / horizontalLength;
            mapRightX = -mapForwardZ;
            mapRightZ = mapForwardX;
        }
        passActive = true;
        anchorButton.setText("Точка доступа установлена");
        finishButton.setEnabled(true);
        statusText.setText(passes.isEmpty() ? "Первый обход: двигайтесь медленно." : "Новый обход: измерения будут совмещены по стартовой точке.");
        renderMapStats();
    }

    private void finishPass() {
        if (!passActive) return;
        PoseData endPose = latestPose.get();
        if (endPose != null && endPose.tracking && passAnchor != null) {
            float dx = endPose.x - passAnchor.x;
            float dz = endPose.z - passAnchor.z;
            float endX = dx * mapRightX + dz * mapRightZ;
            float endY = dx * mapForwardX + dz * mapForwardZ;
            long endTime = System.currentTimeMillis();
            long duration = Math.max(1L, endTime - passStartTime);
            for (int i = passSampleStart; i < samples.size(); i++) {
                Sample point = samples.get(i);
                float progress = Math.max(0f, Math.min(1f, (point.time - passStartTime) / (float)duration));
                point.x -= endX * progress;
                point.y -= endY * progress;
            }
            mapView.postInvalidate();
        }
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
        if (rssi == Integer.MIN_VALUE || pose == null || !pose.tracking) return;
        lastRssi = rssi;
        float dx = pose.x - passAnchor.x;
        float dz = pose.z - passAnchor.z;
        float x = dx * mapRightX + dz * mapRightZ;
        float y = dx * mapForwardX + dz * mapForwardZ;
        samples.add(new Sample(x, y, rssi, now, passes.size()));
        mapView.postInvalidate();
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

    @Override public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        textureAssigned = false;
        int[] ids = new int[1];
        GLES20.glGenTextures(1, ids, 0);
        cameraTextureId = ids[0];
        quadVertices = floatBuffer(new float[]{-1f,-1f, 1f,-1f, -1f,1f, 1f,1f});
        quadTexCoords = floatBuffer(new float[]{0f,1f, 1f,1f, 0f,0f, 1f,0f});
        String vertex = "attribute vec4 aPosition; attribute vec2 aTexCoord; varying vec2 vTexCoord; void main(){ gl_Position=aPosition; vTexCoord=aTexCoord; }";
        String fragment = "#extension GL_OES_EGL_image_external : require\nprecision mediump float; uniform samplerExternalOES sTexture; varying vec2 vTexCoord; void main(){ gl_FragColor=texture2D(sTexture,vTexCoord); }";
        int vs = compileShader(GLES20.GL_VERTEX_SHADER, vertex);
        int fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragment);
        cameraProgram = GLES20.glCreateProgram();
        GLES20.glAttachShader(cameraProgram, vs);
        GLES20.glAttachShader(cameraProgram, fs);
        GLES20.glLinkProgram(cameraProgram);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTextureId);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
    }
    @Override public void onSurfaceChanged(GL10 gl, int width, int height) {
        surfaceWidth = width;
        surfaceHeight = height;
        displayRotation = getWindowManager().getDefaultDisplay().getRotation();
        GLES20.glViewport(0, 0, width, height);
    }

    private FloatBuffer floatBuffer(float[] values) {
        FloatBuffer b=ByteBuffer.allocateDirect(values.length*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(values).position(0);
        return b;
    }
    private int compileShader(int type, String source) {
        int shader=GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        return shader;
    }
    @Override public void onDrawFrame(GL10 gl) {
        if (session == null) {
            gl.glClearColor(0.03f, 0.08f, 0.1f, 1f);
            gl.glClear(GL10.GL_COLOR_BUFFER_BIT);
            return;
        }
        try {
            if (!textureAssigned && cameraTextureId != 0) { session.setCameraTextureName(cameraTextureId); textureAssigned = true; }
            if (surfaceWidth > 0 && surfaceHeight > 0) {
                session.setDisplayGeometry(displayRotation, surfaceWidth, surfaceHeight);
            }
            Frame frame = session.update();
            com.google.ar.core.Camera camera = frame.getCamera();
            frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, ndcCoordinates, Coordinates2d.TEXTURE_NORMALIZED, transformedCoordinates);
            quadTexCoords.position(0);
            quadTexCoords.put(transformedCoordinates).position(0);
            boolean tracking = camera.getTrackingState() == TrackingState.TRACKING;
            if (tracking) {
                float[] t = camera.getPose().getTranslation();
                float[] forward = camera.getPose().rotateVector(new float[]{0f, 0f, -1f});
                latestPose.set(new PoseData(t[0], t[2], forward[0], forward[2], true));
            } else {
                latestPose.set(new PoseData(0, 0, 0, 0, false));
            }
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            GLES20.glUseProgram(cameraProgram);
            int pos=GLES20.glGetAttribLocation(cameraProgram, "aPosition");
            int uv=GLES20.glGetAttribLocation(cameraProgram, "aTexCoord");
            GLES20.glEnableVertexAttribArray(pos);
            GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 0, quadVertices);
            GLES20.glEnableVertexAttribArray(uv);
            GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 0, quadTexCoords);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTextureId);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(cameraProgram, "sTexture"), 0);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            GLES20.glDisableVertexAttribArray(pos);
            GLES20.glDisableVertexAttribArray(uv);
        } catch (CameraNotAvailableException ignored) { }
    }

    @Override protected void onResume() {
        super.onResume();
        activityResumed = true;
        if (glView != null) glView.onResume();
        if (session == null && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startAr();
        else if (session != null) try { session.resume(); } catch (CameraNotAvailableException e) { statusText.setText("Камера недоступна"); }
        handler.removeCallbacks(sampler);
        handler.post(sampler);
    }

    @Override protected void onPause() {
        super.onPause();
        activityResumed = false;
        handler.removeCallbacks(sampler);
        if (session != null) session.pause();
        if (glView != null) glView.onPause();
    }

    @Override protected void onDestroy() {
        if (session != null) session.close();
        super.onDestroy();
    }

    private static class PoseData {
        final float x, z, forwardX, forwardZ; final boolean tracking;
        PoseData(float x, float z, float forwardX, float forwardZ, boolean tracking) {
            this.x=x; this.z=z; this.forwardX=forwardX; this.forwardZ=forwardZ; this.tracking=tracking;
        }
    }
    private static class Sample {
        float x, y; final int rssi; final long time; final int passIndex;
        Sample(float x, float y, int rssi, long time, int passIndex) {
            this.x=x; this.y=y; this.rssi=rssi; this.time=time; this.passIndex=passIndex;
        }
    }
    private static class Pass { final int count; Pass(int count) { this.count=count; } }

    private int dp(int value) { return (int)(value * getResources().getDisplayMetrics().density + 0.5f); }

    private class MapView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        MapView(Context context) { super(context); setBackgroundColor(0xff101f26); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w=getWidth(), h=getHeight();
            paint.setColor(0xff29414a); paint.setStrokeWidth(dp(1));
            canvas.drawLine(w/2, dp(8), w/2, h-dp(8), paint);
            canvas.drawLine(dp(8), h/2, w-dp(8), h/2, paint);
            if (samples.isEmpty()) {
                paint.setColor(0xffb8c8ce); paint.setTextSize(dp(12));
                canvas.drawText("Точки Wi-Fi появятся после начала обхода", dp(12), h/2, paint);
                return;
            }
            float minX=Float.MAX_VALUE,maxX=-Float.MAX_VALUE,minY=Float.MAX_VALUE,maxY=-Float.MAX_VALUE;
            for (Sample p:samples) { minX=Math.min(minX,p.x); maxX=Math.max(maxX,p.x); minY=Math.min(minY,p.y); maxY=Math.max(maxY,p.y); }
            float scale=Math.min((w-dp(30))/Math.max(1.5f,maxX-minX+0.5f),(h-dp(24))/Math.max(1.5f,maxY-minY+0.5f));
            Sample previous = null;
            for (Sample p:samples) {
                float x=w/2+(p.x-(minX+maxX)/2)*scale;
                float y=h/2+(p.y-(minY+maxY)/2)*scale;
                if (previous != null && previous.passIndex == p.passIndex) {
                    float px=w/2+(previous.x-(minX+maxX)/2)*scale;
                    float py=h/2+(previous.y-(minY+maxY)/2)*scale;
                    paint.setColor(0xff78939d);
                    paint.setStrokeWidth(dp(1.5f));
                    canvas.drawLine(px, py, x, y, paint);
                }
                paint.setColor(p.rssi>=-55?0xff21c77a:p.rssi>=-67?0xffffc247:0xfff05b55);
                canvas.drawCircle(x,y,dp(3),paint);
                previous = p;
            }
            float originX=w/2+(0f-(minX+maxX)/2)*scale;
            float originY=h/2+(0f-(minY+maxY)/2)*scale;
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            canvas.drawCircle(originX, originY, dp(7), paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(dp(10));
            canvas.drawText("AP", originX+dp(9), originY-dp(7), paint);
        }
    }
}
