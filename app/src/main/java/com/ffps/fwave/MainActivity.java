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
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.util.Size;
import android.opengl.GLSurfaceView;
import android.opengl.GLES20;
import android.opengl.GLES11Ext;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.google.ar.core.ArCoreApk;
import com.google.ar.core.Config;
import com.google.ar.core.CameraConfig;
import com.google.ar.core.CameraConfigFilter;
import com.google.ar.core.Coordinates2d;
import com.google.ar.core.Frame;
import com.google.ar.core.Plane;
import com.google.ar.core.Session;
import com.google.ar.core.TrackingState;
import com.google.ar.core.exceptions.CameraNotAvailableException;
import com.google.ar.core.exceptions.UnavailableArcoreNotInstalledException;
import com.google.ar.core.exceptions.UnavailableApkTooOldException;
import com.google.ar.core.exceptions.UnavailableSdkTooOldException;
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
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
    private FrameLayout cameraFrame;
    private float cameraDragX, cameraDragY;
    private int cameraTextureId;
    private boolean textureAssigned;
    private boolean activityResumed;
    private int cameraProgram;
    private FloatBuffer quadVertices, quadTexCoords;
    private final float[] ndcCoordinates = {-1f,-1f, 1f,-1f, -1f,1f, 1f,1f};
    private final float[] transformedCoordinates = new float[8];
    private volatile int surfaceWidth, surfaceHeight, displayRotation;
    private int previewX, previewY, previewWidth, previewHeight;
    private int geometryWidth, geometryHeight;
    private String cameraDescription = "задняя камера";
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
    private volatile boolean mapReady;
    private final AtomicReference<List<WallSegment>> wallSegments = new AtomicReference<>(new ArrayList<>());
    private final Map<String, WallSegment> wallCache = new LinkedHashMap<>();
    private final AtomicReference<List<MergedWall>> mergedWalls = new AtomicReference<>(new ArrayList<>());
    private boolean wallAngleSet;
    private float mapWallAngle;
    private long lastPlaneUpdateNs;
    // ARCore pose discontinuity guard. Coordinates are corrected before reaching the sampler.
    private boolean poseInitialized, jumpPending;
    private float rawPoseX, rawPoseZ, stablePoseX, stablePoseZ, poseOffsetX, poseOffsetZ;
    private float jumpOriginX, jumpOriginZ, jumpLastX, jumpLastZ;
    private int jumpFrames;
    private long rawPoseTimestampNs;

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
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(12, 23, 29));

        mapView = new MapView(this);
        root.addView(mapView, new FrameLayout.LayoutParams(-1, -1));

        glView = new GLSurfaceView(this);
        glView.setEGLContextClientVersion(2);
        glView.setRenderer(this);
        glView.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        cameraFrame = new FrameLayout(this);
        FrameLayout.LayoutParams cameraParams = new FrameLayout.LayoutParams(dp(124), dp(176), Gravity.TOP | Gravity.END);
        cameraParams.setMargins(0, dp(12), dp(12), 0);
        glView.setZOrderMediaOverlay(true);
        GradientDrawable previewShape = new GradientDrawable();
        previewShape.setColor(Color.TRANSPARENT);
        previewShape.setCornerRadius(dp(12));
        glView.setBackground(previewShape);
        glView.setClipToOutline(true);
        cameraFrame.addView(glView, new FrameLayout.LayoutParams(-1, -1));
        cameraFrame.addView(new PreviewBorder(this), new FrameLayout.LayoutParams(-1, -1));
        cameraFrame.setElevation(dp(8));
        root.addView(cameraFrame, cameraParams);
        cameraFrame.post(() -> {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) cameraFrame.getLayoutParams();
            lp.gravity = Gravity.TOP | Gravity.LEFT;
            lp.leftMargin = Math.max(0, root.getWidth() - cameraFrame.getWidth() - dp(12));
            lp.topMargin = dp(12);
            cameraFrame.setLayoutParams(lp);
        });
        glView.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    cameraDragX = event.getRawX();
                    cameraDragY = event.getRawY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getRawX() - cameraDragX;
                    float dy = event.getRawY() - cameraDragY;
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) cameraFrame.getLayoutParams();
                    lp.gravity = Gravity.TOP | Gravity.LEFT;
                    lp.leftMargin = Math.max(0, Math.min(root.getWidth() - cameraFrame.getWidth(), lp.leftMargin + Math.round(dx)));
                    lp.topMargin = Math.max(0, Math.min(root.getHeight() - cameraFrame.getHeight(), lp.topMargin + Math.round(dy)));
                    cameraFrame.setLayoutParams(lp);
                    cameraDragX = event.getRawX();
                    cameraDragY = event.getRawY();
                    return true;
                default:
                    return true;
            }
        });

        LinearLayout panel = new LinearLayout(this);
        panel.setPadding(dp(12), dp(8), dp(12), dp(10));
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xee0c171d);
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
        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        root.addView(panel, panelParams);
        setContentView(root);
    }

    private class PreviewBorder extends View {
        private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        PreviewBorder(Context context) { super(context); setLayerType(View.LAYER_TYPE_SOFTWARE, null); }
        @Override protected void onDraw(Canvas canvas) {
            float inset = dp(1);
            border.setStyle(Paint.Style.STROKE);
            border.setStrokeWidth(dp(1));
            border.setColor(0xffd5e1e5);
            canvas.drawRoundRect(inset, inset, getWidth() - inset, getHeight() - inset,
                    dp(12), dp(12), border);
        }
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
            selectWideCameraConfig();
            Config config = new Config(session);
            config.setPlaneFindingMode(Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL);
            if (session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) {
                config.setDepthMode(Config.DepthMode.AUTOMATIC);
            }
            session.configure(config);
            textureAssigned = false;
            glView.setVisibility(View.VISIBLE);
            if (activityResumed) session.resume();
            statusText.setText("ARCore запущен (" + cameraDescription + "). Наведите камеру на помещение.");
        } catch (Exception e) {
            statusText.setText("ARCore: " + e.getClass().getSimpleName());
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == CAMERA_REQUEST && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startAr();
        else statusText.setText("Для позиционирования нужен доступ к камере.");
    }


    // Select the widest rear camera configuration exposed by ARCore.
    // If the ultra-wide module is not exposed by ARCore, the main rear camera remains in use.
    private void selectWideCameraConfig() {
        try {
            CameraConfigFilter filter = new CameraConfigFilter(session);
            filter.setFacingDirection(CameraConfig.FacingDirection.BACK);
            List<CameraConfig> configs = session.getSupportedCameraConfigs(filter);
            CameraManager manager = (CameraManager)getSystemService(Context.CAMERA_SERVICE);
            String firstCameraId = configs.isEmpty() ? null : configs.get(0).getCameraId();
            boolean hasAlternateCamera = false;
            for (CameraConfig candidate : configs) {
                if (!candidate.getCameraId().equals(firstCameraId)) hasAlternateCamera = true;
            }

            CameraConfig best = null;
            double bestFov = -1;
            long bestPixels = -1;
            for (CameraConfig candidate : configs) {
                double fov = -1;
                // Different CPU resolutions for the same logical camera do not select a different lens.
                // Compare FOV only when ARCore actually exposes a separate rear camera ID.
                if (hasAlternateCamera) {
                    try {
                        CameraCharacteristics c = manager.getCameraCharacteristics(candidate.getCameraId());
                        android.util.SizeF physical = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
                        float[] focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
                        if (physical != null && focal != null && focal.length > 0) {
                            float shortest = focal[0];
                            for (float value : focal) shortest = Math.min(shortest, value);
                            fov = 2.0 * Math.atan(physical.getWidth() / (2.0 * shortest));
                        }
                    } catch (Exception ignored) { }
                }
                Size image = candidate.getImageSize();
                long pixels = (long)image.getWidth() * image.getHeight();
                if (best == null || fov > bestFov + 0.0001
                        || (Math.abs(fov - bestFov) <= 0.0001 && pixels > bestPixels)) {
                    best = candidate;
                    bestFov = fov;
                    bestPixels = pixels;
                }
            }
            if (best != null) {
                session.setCameraConfig(best);
                if (hasAlternateCamera && bestFov > 0) {
                    cameraDescription = String.format(Locale.US, "задняя камера %.0f°", Math.toDegrees(bestFov));
                } else if (!hasAlternateCamera) {
                    cameraDescription = "задняя камера (отдельный wide-модуль ARCore не открыл)";
                } else {
                    cameraDescription = "задняя камера ARCore";
                }
            }
        } catch (Exception ignored) {
            cameraDescription = "задняя камера (по умолчанию)";
        }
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
            mapRightX = mapForwardZ;
            mapRightZ = -mapForwardX;
            mapReady = true;
        }
        passActive = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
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
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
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
                Size texture = session.getCameraConfig().getTextureSize();
                float cameraAspect = (float)texture.getWidth() / (float)texture.getHeight();
                if (displayRotation == android.view.Surface.ROTATION_0
                        || displayRotation == android.view.Surface.ROTATION_180) {
                    cameraAspect = 1f / cameraAspect;
                }
                float surfaceAspect = (float)surfaceWidth / surfaceHeight;
                if (surfaceAspect > cameraAspect) {
                    previewHeight = surfaceHeight;
                    previewWidth = Math.max(1, Math.round(surfaceHeight * cameraAspect));
                } else {
                    previewWidth = surfaceWidth;
                    previewHeight = Math.max(1, Math.round(surfaceWidth / cameraAspect));
                }
                previewX = (surfaceWidth - previewWidth) / 2;
                previewY = (surfaceHeight - previewHeight) / 2;
                if (geometryWidth != previewWidth || geometryHeight != previewHeight) {
                    session.setDisplayGeometry(displayRotation, previewWidth, previewHeight);
                    geometryWidth = previewWidth;
                    geometryHeight = previewHeight;
                }
                GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight);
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
                updateStablePose(t[0], t[2], forward[0], forward[2], frame.getTimestamp());
                updateWallPlanes(frame);
            } else {
                latestPose.set(new PoseData(0, 0, 0, 0, false));
            }
            GLES20.glClearColor(0f, 0f, 0f, 1f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            GLES20.glViewport(previewX, previewY, previewWidth, previewHeight);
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
        } catch (CameraNotAvailableException | IllegalStateException ignored) { }
    }

    // Reject isolated ARCore pose jumps. If a new coordinate origin persists for
    // several frames, compensate its offset instead of poisoning the route.
    private void updateStablePose(float x, float z, float forwardX, float forwardZ, long timestampNs) {
        if (!poseInitialized) {
            poseInitialized = true;
            rawPoseX = stablePoseX = x;
            rawPoseZ = stablePoseZ = z;
            rawPoseTimestampNs = timestampNs;
            latestPose.set(new PoseData(stablePoseX, stablePoseZ, forwardX, forwardZ, true));
            return;
        }

        float dt = timestampNs > rawPoseTimestampNs
                ? Math.min(0.5f, (timestampNs - rawPoseTimestampNs) / 1_000_000_000f)
                : 1f / 30f;
        float limit = Math.max(0.30f, 2.8f * dt + 0.10f);

        if (jumpPending) {
            float fromOrigin = (float)Math.hypot(x - jumpOriginX, z - jumpOriginZ);
            float fromCandidate = (float)Math.hypot(x - jumpLastX, z - jumpLastZ);
            if (fromOrigin <= limit * 0.75f) {
                // A one-frame outlier returned to the old coordinate system.
                jumpPending = false;
                jumpFrames = 0;
                rawPoseX = x;
                rawPoseZ = z;
                stablePoseX = x + poseOffsetX;
                stablePoseZ = z + poseOffsetZ;
            } else if (fromCandidate <= Math.max(0.22f, 2.8f * dt + 0.08f)) {
                jumpLastX = x;
                jumpLastZ = z;
                jumpFrames++;
                if (jumpFrames >= 3) {
                    // Tracking recovered in a shifted world origin. Preserve route continuity.
                    poseOffsetX = stablePoseX - x;
                    poseOffsetZ = stablePoseZ - z;
                    rawPoseX = x;
                    rawPoseZ = z;
                    jumpPending = false;
                    jumpFrames = 0;
                }
            } else {
                jumpLastX = x;
                jumpLastZ = z;
                jumpFrames = 1;
            }
        } else {
            float movement = (float)Math.hypot(x - rawPoseX, z - rawPoseZ);
            if (movement > limit) {
                jumpPending = true;
                jumpOriginX = rawPoseX;
                jumpOriginZ = rawPoseZ;
                jumpLastX = x;
                jumpLastZ = z;
                jumpFrames = 1;
            } else {
                rawPoseX = x;
                rawPoseZ = z;
                stablePoseX = x + poseOffsetX;
                stablePoseZ = z + poseOffsetZ;
            }
        }
        rawPoseTimestampNs = timestampNs;
        latestPose.set(new PoseData(stablePoseX, stablePoseZ, forwardX, forwardZ, true));
    }

    private void updateWallPlanes(Frame frame) {
        if (!mapReady || session == null) return;
        long timestamp = frame.getTimestamp();
        if (timestamp - lastPlaneUpdateNs < 250_000_000L) return;
        lastPlaneUpdateNs = timestamp;

        for (Plane plane : session.getAllTrackables(Plane.class)) {
            if (plane.getTrackingState() != TrackingState.TRACKING
                    || plane.getType() != Plane.Type.VERTICAL
                    || plane.getSubsumedBy() != null) continue;

            FloatBuffer polygon = plane.getPolygon();
            if (polygon == null) continue;
            FloatBuffer vertices = polygon.duplicate();
            int count = vertices.remaining() / 2;
            if (count < 3) continue;

            float[][] points = new float[count][2];
            for (int i = 0; i < count; i++) {
                float localX = vertices.get();
                float localZ = vertices.get();
                float[] world = plane.getCenterPose().transformPoint(new float[]{localX, 0f, localZ});
                float dx = (world[0] + poseOffsetX) - firstAnchor.x;
                float dz = (world[2] + poseOffsetZ) - firstAnchor.z;
                points[i][0] = dx * mapRightX + dz * mapRightZ;
                points[i][1] = dx * mapForwardX + dz * mapForwardZ;
            }

            for (int i = 0; i < count; i++) {
                int next = (i + 1) % count;
                WallSegment segment = new WallSegment(points[i][0], points[i][1],
                        points[next][0], points[next][1]);
                float length = (float)Math.hypot(segment.x2 - segment.x1, segment.y2 - segment.y1);
                // Ignore short polygon edges: they are usually wall thickness/end caps, not room walls.
                if (length < 0.45f) continue;
                if (!wallAngleSet && length >= 0.8f) {
                    mapWallAngle = (float)Math.atan2(segment.y2 - segment.y1, segment.x2 - segment.x1);
                    wallAngleSet = true;
                }
                if (wallAngleSet) addOrRefineGridWall(segment);
            }
        }

        while (wallCache.size() > 1000) {
            String first = wallCache.keySet().iterator().next();
            wallCache.remove(first);
        }
        List<WallSegment> current = new ArrayList<>(wallCache.values());
        List<MergedWall> display = new ArrayList<>();
        for (WallSegment wall : current) {
            display.add(new MergedWall(wall.x1, wall.y1, wall.x2, wall.y2, wall.support));
        }
        appendCornerExtensions(current, display);
        wallSegments.set(current);
        mergedWalls.set(display);
        mapView.postInvalidate();
    }

    // Infer only short, well-supported joins between perpendicular wall endpoints.
    // The room grid guarantees that the two candidate wall lines intersect at 90 degrees.
    private void appendCornerExtensions(List<WallSegment> walls, List<MergedWall> display) {
        final double maxExtension = 0.65;
        final int originalCount = walls.size();
        final double ux = Math.cos(mapWallAngle);
        final double uy = Math.sin(mapWallAngle);
        final double vx = -uy;
        final double vy = ux;

        for (int i = 0; i < originalCount; i++) {
            WallSegment a = walls.get(i);
            if (a.axis != 0 || a.support < 2) continue;

            double offsetA = ((-uy) * a.x1 + ux * a.y1
                    + (-uy) * a.x2 + ux * a.y2) * 0.5;
            double a1 = a.x1 * ux + a.y1 * uy;
            double a2 = a.x2 * ux + a.y2 * uy;
            double aLo = Math.min(a1, a2), aHi = Math.max(a1, a2);

            for (int j = 0; j < originalCount; j++) {
                WallSegment b = walls.get(j);
                if (b.axis != 1 || b.support < 2) continue;

                double offsetB = ((-vx) * b.x1 + vy * b.y1
                        + (-vx) * b.x2 + vy * b.y2) * 0.5;
                double b1 = b.x1 * vx + b.y1 * vy;
                double b2 = b.x2 * vx + b.y2 * vy;
                double bLo = Math.min(b1, b2), bHi = Math.max(b1, b2);

                // Intersection in the orthogonal grid coordinates.
                double atA = -offsetB;
                double atB = offsetA;
                double distanceA = Math.min(Math.abs(atA - aLo), Math.abs(atA - aHi));
                double distanceB = Math.min(Math.abs(atB - bLo), Math.abs(atB - bHi));
                if (distanceA > maxExtension || distanceB > maxExtension) continue;

                // Extend only from a nearby endpoint; never bridge a long missing wall.
                if (atA < aLo - 0.05) {
                    addCornerPiece(display, walls, aLo, atA, ux, uy, -uy, ux, offsetA);
                } else if (atA > aHi + 0.05) {
                    addCornerPiece(display, walls, aHi, atA, ux, uy, -uy, ux, offsetA);
                }
                if (atB < bLo - 0.05) {
                    addCornerPiece(display, walls, bLo, atB, vx, vy, -vx, -vy, offsetB);
                } else if (atB > bHi + 0.05) {
                    addCornerPiece(display, walls, bHi, atB, vx, vy, -vx, -vy, offsetB);
                }
            }
        }
    }

    private void addCornerPiece(List<MergedWall> display, List<WallSegment> walls,
                                double from, double to, double ux, double uy,
                                double nx, double ny, double offset) {
        if (Math.abs(to - from) < 0.08) return;
        float x1 = (float)(ux * from + nx * offset);
        float y1 = (float)(uy * from + ny * offset);
        float x2 = (float)(ux * to + nx * offset);
        float y2 = (float)(uy * to + ny * offset);
        display.add(new MergedWall(x1, y1, x2, y2, 0));
        walls.add(new WallSegment(x1, y1, x2, y2));
    }

    private static class MergedWall {
        final float x1, y1, x2, y2;
        final int support;
        MergedWall(float x1, float y1, float x2, float y2, int support) {
            this.x1=x1; this.y1=y1; this.x2=x2; this.y2=y2; this.support=support;
        }
    }

    // Every detected edge is projected onto one of two perpendicular room axes.
    // The first stable long edge defines the grid; all later walls are exactly 0/90 degrees.
    private void addOrRefineGridWall(WallSegment incoming) {
        double base = mapWallAngle;
        double dx = incoming.x2 - incoming.x1;
        double dy = incoming.y2 - incoming.y1;
        double length = Math.hypot(dx, dy);
        if (length < 0.45) return;

        double relative = Math.atan2(dy, dx) - base;
        int axis = Math.abs(Math.cos(relative)) >= Math.abs(Math.sin(relative)) ? 0 : 1;
        double angle = base + (axis == 0 ? 0.0 : Math.PI / 2.0);
        double ux = Math.cos(angle), uy = Math.sin(angle);
        double nx = -uy, ny = ux;
        double offset = (incoming.x1 * nx + incoming.y1 * ny
                + incoming.x2 * nx + incoming.y2 * ny) * 0.5;
        double p1 = incoming.x1 * ux + incoming.y1 * uy;
        double p2 = incoming.x2 * ux + incoming.y2 * uy;
        double lo = Math.min(p1, p2), hi = Math.max(p1, p2);

        String matchKey = null;
        WallSegment match = null;
        double bestScore = Double.MAX_VALUE;
        for (Map.Entry<String, WallSegment> entry : wallCache.entrySet()) {
            WallSegment old = entry.getValue();
            if (old.axis != axis) continue;
            double oldOffset = (old.x1 * nx + old.y1 * ny
                    + old.x2 * nx + old.y2 * ny) * 0.5;
            double offsetError = Math.abs(offset - oldOffset);
            if (offsetError > 0.75) continue;

            double oldP1 = old.x1 * ux + old.y1 * uy;
            double oldP2 = old.x2 * ux + old.y2 * uy;
            double oldLo = Math.min(oldP1, oldP2), oldHi = Math.max(oldP1, oldP2);
            double gap = Math.max(0.0, Math.max(oldLo - hi, lo - oldHi));
            if (gap > 1.0) continue;

            // Prefer the closest parallel line, while requiring spatially related segments.
            double score = offsetError + gap * 0.25;
            if (score < bestScore) {
                bestScore = score;
                matchKey = entry.getKey();
                match = old;
            }
        }

        if (match == null) {
            WallSegment snapped = new WallSegment(
                    (float)(ux * lo + nx * offset), (float)(uy * lo + ny * offset),
                    (float)(ux * hi + nx * offset), (float)(uy * hi + ny * offset));
            snapped.axis = axis;
            wallCache.put("grid" + System.nanoTime(), snapped);
            return;
        }

        double oldOffset = (match.x1 * nx + match.y1 * ny
                + match.x2 * nx + match.y2 * ny) * 0.5;
        double weight = Math.min(6, match.support);
        double refinedOffset = (oldOffset * weight + offset) / (weight + 1.0);
        double oldP1 = match.x1 * ux + match.y1 * uy;
        double oldP2 = match.x2 * ux + match.y2 * uy;
        double refinedLo = Math.min(Math.min(oldP1, oldP2), lo);
        double refinedHi = Math.max(Math.max(oldP1, oldP2), hi);

        WallSegment refined = new WallSegment(
                (float)(ux * refinedLo + nx * refinedOffset),
                (float)(uy * refinedLo + ny * refinedOffset),
                (float)(ux * refinedHi + nx * refinedOffset),
                (float)(uy * refinedHi + ny * refinedOffset));
        refined.axis = axis;
        refined.support = Math.min(100, match.support + 1);
        wallCache.put(matchKey, refined);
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
        if (passActive) finishPass();
        // Stop the GL thread before pausing the ARCore session to avoid update()/pause() races.
        if (glView != null) glView.onPause();
        if (session != null) {
            try { session.pause(); } catch (Exception ignored) { }
        }
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(sampler);
        if (glView != null) glView.onPause();
        if (session != null) {
            try { session.close(); } catch (Exception ignored) { }
            session = null;
        }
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
    private static class WallSegment {
        float x1, y1, x2, y2;
        int support = 1;
        int axis = -1;
        WallSegment(float x1, float y1, float x2, float y2) {
            this.x1=x1; this.y1=y1; this.x2=x2; this.y2=y2;
        }
    }

    private int dp(int value) { return (int)(value * getResources().getDisplayMetrics().density + 0.5f); }

    private class MapView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ScaleGestureDetector scaleDetector;
        private float userZoom = 1f;
        private float panX, panY;
        private float lastX, lastY;
        private boolean dragging;

        MapView(Context context) {
            super(context);
            setBackgroundColor(0xff101f26);
            scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector detector) {
                    userZoom = Math.max(0.5f, Math.min(8f, userZoom * detector.getScaleFactor()));
                    invalidate();
                    return true;
                }
            });
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            scaleDetector.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastX = event.getX(); lastY = event.getY(); dragging = true;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (dragging && event.getPointerCount() == 1 && !scaleDetector.isInProgress()) {
                        panX += event.getX() - lastX;
                        panY += event.getY() - lastY;
                        invalidate();
                    }
                    lastX = event.getX(); lastY = event.getY();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    return true;
            }
            return true;
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            List<WallSegment> walls = wallSegments.get();
            if (samples.isEmpty() && walls.isEmpty()) {
                paint.setColor(0xffb8c8ce); paint.setTextSize(dp(12));
                canvas.drawText("Точки Wi-Fi появятся после начала обхода", dp(12), h/2, paint);
                return;
            }

            float minX = -5f, maxX = 5f, minY = -5f, maxY = 5f;
            for (Sample p : samples) {
                minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
                minY = Math.min(minY, p.y); maxY = Math.max(maxY, p.y);
            }
            for (WallSegment wall : walls) {
                minX = Math.min(minX, Math.min(wall.x1, wall.x2));
                maxX = Math.max(maxX, Math.max(wall.x1, wall.x2));
                minY = Math.min(minY, Math.min(wall.y1, wall.y2));
                maxY = Math.max(maxY, Math.max(wall.y1, wall.y2));
            }
            float rangeX = Math.max(10f, maxX - minX);
            float rangeY = Math.max(10f, maxY - minY);
            float baseScale = Math.min((w - dp(30)) / rangeX, (h - dp(30)) / rangeY);
            float scale = Math.max(1f, baseScale) * userZoom;
            float centerX = (minX + maxX) * 0.5f;
            float centerY = (minY + maxY) * 0.5f;

            canvas.save();
            canvas.translate(w * 0.5f + panX, h * 0.5f + panY);
            canvas.rotate((float)-Math.toDegrees(mapWallAngle));
            canvas.scale(scale, scale);
            canvas.translate(-centerX, -centerY);

            paint.setColor(0xff29414a);
            paint.setStrokeWidth(dp(1) / scale);
            canvas.drawLine(-100f, 0f, 100f, 0f, paint);
            canvas.drawLine(0f, -100f, 0f, 100f, paint);

            paint.setColor(0xff78939d);
            paint.setStrokeCap(Paint.Cap.SQUARE);
            List<MergedWall> solidWalls = mergedWalls.get();
            for (MergedWall wall : solidWalls) {
                paint.setStrokeWidth((wall.support >= 2 ? 0.18f : 0.12f));
                canvas.drawLine(wall.x1, wall.y1, wall.x2, wall.y2, paint);
            }

            Sample previous = null;
            for (Sample p : samples) {
                if (previous != null && previous.passIndex == p.passIndex) {
                    paint.setColor(0xff78939d);
                    paint.setStrokeWidth(dp(2) / scale);
                    canvas.drawLine(previous.x, previous.y, p.x, p.y, paint);
                }
                paint.setColor(p.rssi >= -55 ? 0xff21c77a : p.rssi >= -67 ? 0xffffc247 : 0xfff05b55);
                canvas.drawCircle(p.x, p.y, dp(3) / scale, paint);
                previous = p;
            }

            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2) / scale);
            canvas.drawCircle(0f, 0f, dp(7) / scale, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(dp(10) / scale);
            canvas.drawText("AP", dp(9) / scale, -dp(7) / scale, paint);
            canvas.restore();

            paint.setColor(0xffb8c8ce);
            paint.setTextSize(dp(10));
            canvas.drawText(String.format(Locale.US, "Масштаб: %.1f× · жесты: перемещение / zoom", userZoom), dp(8), h - dp(8), paint);
        }
    }
}