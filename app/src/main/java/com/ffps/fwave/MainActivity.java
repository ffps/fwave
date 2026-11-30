package com.ffps.fwave;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.SeekBar;
import android.widget.ScrollView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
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
    private Button startStopButton;
    private LinearLayout rootLayout;
    private SharedPreferences preferences;
    private float cornerExtension = 1.4f;
    private boolean wallpaperColors = true;
    private final List<JSONObject> history = new ArrayList<>();
    private static final int EXPORT_REQUEST = 71;
    private JSONObject exportPending;
    private final StringBuilder diagnosticLog = new StringBuilder();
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
        preferences = getSharedPreferences("fwave", MODE_PRIVATE);
        cornerExtension = preferences.getFloat("corner_extension", 1.4f);
        wallpaperColors = preferences.getBoolean("wallpaper_colors", true);
        loadHistory();
        buildUi();
        logEvent("fWave запущен " + BuildConfig.VERSION_NAME);
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_REQUEST);
        } else {
            startAr();
        }
        handler.post(sampler);
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setBackgroundColor(Color.TRANSPARENT);
        mapView = new MapView(this);
        root.addView(mapView, new FrameLayout.LayoutParams(-1, -1));

        glView = new GLSurfaceView(this);
        glView.setEGLContextClientVersion(2);
        glView.setRenderer(this);
        glView.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        cameraFrame = new FrameLayout(this);
        FrameLayout.LayoutParams cameraParams = new FrameLayout.LayoutParams(dp(124), dp(176), Gravity.BOTTOM | Gravity.RIGHT);
        cameraParams.setMargins(0, 0, dp(12), dp(12));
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
        glView.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    FrameLayout.LayoutParams startLp = (FrameLayout.LayoutParams) cameraFrame.getLayoutParams();
                    startLp.gravity = Gravity.TOP | Gravity.LEFT;
                    startLp.leftMargin = cameraFrame.getLeft(); startLp.topMargin = cameraFrame.getTop();
                    startLp.rightMargin = 0; startLp.bottomMargin = 0;
                    cameraFrame.setLayoutParams(startLp);
                    cameraDragX = event.getRawX(); cameraDragY = event.getRawY(); return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getRawX() - cameraDragX, dy = event.getRawY() - cameraDragY;
                    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) cameraFrame.getLayoutParams();
                    lp.gravity = Gravity.TOP | Gravity.LEFT;
                    lp.leftMargin = Math.max(0, Math.min(root.getWidth() - cameraFrame.getWidth(), lp.leftMargin + Math.round(dx)));
                    lp.topMargin = Math.max(dp(4), Math.min(root.getHeight() - cameraFrame.getHeight() - dp(12), lp.topMargin + Math.round(dy)));
                    cameraFrame.setLayoutParams(lp); cameraDragX = event.getRawX(); cameraDragY = event.getRawY(); return true;
                default: return true;
            }
        });

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(16), 0, dp(8), 0);
        top.setBackgroundColor(0xee14252c);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        top.addView(icon, new LinearLayout.LayoutParams(dp(34), dp(34)));
        TextView title = text("fWave", 20, Color.WHITE);
        title.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, -2, 1);
        titleLp.leftMargin = dp(12); top.addView(title, titleLp);
        TextView menu = text("⋮", 30, Color.WHITE);
        menu.setGravity(Gravity.CENTER);
        top.addView(menu, new LinearLayout.LayoutParams(dp(44), dp(52)));
        menu.setOnClickListener(v -> showMainMenu(menu));
        rootLayout.addView(top, new LinearLayout.LayoutParams(-1, dp(56)));
        root.addView(rootLayout, new FrameLayout.LayoutParams(-1, -1));

        mapText = text("Обходов: 0   Точек: 0", 12, Color.WHITE);
        mapText.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        mapText.setPadding(dp(12), dp(7), dp(12), dp(7));
        mapText.setBackground(roundPanel(0xb8203038));
        FrameLayout.LayoutParams statsLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        statsLp.setMargins(0, dp(66), dp(12), 0);
        root.addView(mapText, statsLp);

        signalText = text("— dB", 16, Color.WHITE);
        signalText.setGravity(Gravity.CENTER);
        signalText.setTypeface(null, Typeface.BOLD);
        signalText.setPadding(dp(15), dp(10), dp(15), dp(10));
        signalText.setBackground(roundPanel(0xb8203038));
        FrameLayout.LayoutParams signalLp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.LEFT);
        signalLp.setMargins(dp(12), 0, 0, dp(12));
        root.addView(signalText, signalLp);

        LinearLayout panel = new LinearLayout(this);
        panel.setPadding(dp(14), dp(5), dp(14), dp(12));
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xee0c171d);
        statusText = text("", 12, 0xffb8c8ce);
        statusText.setVisibility(View.GONE);
        startStopButton = new Button(this);
        startStopButton.setAllCaps(false);
        startStopButton.setText("СТАРТ");
        startStopButton.setTextSize(16);
        startStopButton.setTypeface(null, Typeface.BOLD);
        startStopButton.setTextColor(Color.WHITE);
        startStopButton.setPadding(dp(28), dp(8), dp(28), dp(8));
        startStopButton.setBackground(roundButton(0xff01a98f));
        startStopButton.setOnClickListener(v -> { if (passActive) finishPass(); else setAnchor(); });
        LinearLayout.LayoutParams buttonLp = new LinearLayout.LayoutParams(dp(150), dp(48));
        buttonLp.gravity = Gravity.CENTER_HORIZONTAL;
        buttonLp.topMargin = dp(3);
        panel.addView(startStopButton, buttonLp);
        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        root.addView(panel, panelParams);

        applyTheme();
        cameraFrame.bringToFront();
        setContentView(root);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
            view.setPadding(0, bars.top, 0, bars.bottom);
            return insets;
        });
        root.requestApplyInsets();
    }

    private int themedColor(int attribute, int fallback) {
        android.util.TypedValue value = new android.util.TypedValue();
        return getTheme().resolveAttribute(attribute, value, true) ? value.data : fallback;
    }

    private Button dialogButton(String title) {
        Button button = new Button(this);
        button.setAllCaps(false); button.setText(title); button.setTextColor(Color.WHITE);
        button.setBackground(roundButton(themedColor(android.R.attr.colorAccent, 0xff01bea7)));
        button.setMinHeight(dp(44));
        return button;
    }

    private GradientDrawable roundButton(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(32)); return d;
    }

    private GradientDrawable roundPanel(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(28)); return d;
    }

    private void showMainMenu(View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        if (!samples.isEmpty() || !passes.isEmpty() || !wallCache.isEmpty())
            popup.getMenu().add("Очистить").setIcon(android.R.drawable.ic_menu_delete);
        popup.getMenu().add("История").setIcon(android.R.drawable.ic_menu_recent_history);
        popup.getMenu().add("Настройки").setIcon(android.R.drawable.ic_menu_preferences);
        popup.getMenu().add("О приложении").setIcon(android.R.drawable.ic_menu_info_details);
        try {
            java.lang.reflect.Field field = popup.getClass().getDeclaredField("mPopup");
            field.setAccessible(true);
            Object helper = field.get(popup);
            helper.getClass().getDeclaredMethod("setForceShowIcon", boolean.class).invoke(helper, true);
        } catch (Exception ignored) { }
        popup.setOnMenuItemClickListener(item -> {
            String name = item.getTitle().toString();
            if (name.equals("Очистить")) confirmClear();
            else if (name.equals("История")) showHistory();
            else if (name.equals("Настройки")) showSettings();
            else showAbout();
            return true;
        });
        popup.show();
    }

    private void applyTheme() {
        int accent = wallpaperColors && android.os.Build.VERSION.SDK_INT >= 31
                ? getColor(android.R.color.system_accent1_500) : 0xff01bea7;
        if (startStopButton != null) startStopButton.setBackground(roundButton(passActive ? 0xffd94343 : accent));
        getWindow().setStatusBarColor(0xff101b20);
        getWindow().setNavigationBarColor(0xff101b20);
        getWindow().getDecorView().setSystemUiVisibility(0);
    }

    private void confirmClear() {
        new AlertDialog.Builder(this).setTitle("Очистить измерение?")
                .setMessage("Текущая карта и все несохранённые данные будут удалены. История останется.")
                .setNegativeButton("Отмена", null).setPositiveButton("Очистить", (d,w) -> clearMeasurement()).show();
    }

    private void clearMeasurement() {
        if (passActive) finishPass();
        samples.clear(); passes.clear(); wallCache.clear();
        wallSegments.set(new ArrayList<>()); mergedWalls.set(new ArrayList<>());
        firstAnchor = null; passAnchor = null; passActive = false; sampleCount = 0;
        wallAngleSet = false; mapWallAngle = 0; mapReady = false;
        poseInitialized = false; jumpPending = false; poseOffsetX = poseOffsetZ = 0;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        startStopButton.setText("СТАРТ"); applyTheme();
        logEvent("Готово к новому измерению");
        renderMapStats(); mapView.invalidate(); logEvent("Текущее измерение очищено");
    }

    private void showSettings() {
        LinearLayout box = new LinearLayout(this); box.setPadding(dp(22), dp(12), dp(22), dp(4));
        box.setOrientation(LinearLayout.VERTICAL);
        TextView label = text("Длина достраивания угла: " + String.format(Locale.US, "%.1f м", cornerExtension), 15, themedColor(android.R.attr.textColorPrimary, Color.WHITE));
        box.addView(label);
        SeekBar seek = new SeekBar(this); seek.setMax(20); seek.setProgress(Math.max(0, Math.min(20, Math.round((cornerExtension - 0.5f) * 10))));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int p, boolean u) {
                cornerExtension = 0.5f + p * 0.1f; label.setText("Длина достраивания угла: " + String.format(Locale.US, "%.1f м", cornerExtension));
            }
            public void onStartTrackingTouch(SeekBar b) { }
            public void onStopTrackingTouch(SeekBar b) { }
        });
        box.addView(seek);
        android.widget.Switch theme = new android.widget.Switch(this);
        theme.setText("Цвет акцента из обоев"); theme.setTextColor(themedColor(android.R.attr.textColorPrimary, Color.WHITE)); theme.setChecked(wallpaperColors);
        theme.setPadding(0, dp(12), 0, dp(8));
        box.addView(theme);
        new AlertDialog.Builder(this).setTitle("Настройки").setView(box)
                .setNegativeButton("Отмена", (d,w) -> { cornerExtension = preferences.getFloat("corner_extension", 1.4f); wallpaperColors = preferences.getBoolean("wallpaper_colors", true); })
                .setPositiveButton("Сохранить", (d,w) -> {
                    wallpaperColors = theme.isChecked();
                    preferences.edit().putFloat("corner_extension", cornerExtension).putBoolean("wallpaper_colors", wallpaperColors).apply();
                    applyTheme(); logEvent("Настройки изменены: достраивание " + cornerExtension + " м, wallpaper colors " + wallpaperColors);
                }).show();
    }

    private void showAbout() {
        LinearLayout box = new LinearLayout(this); box.setPadding(dp(20), dp(12), dp(20), dp(8)); box.setOrientation(LinearLayout.VERTICAL);
        ImageView icon = new ImageView(this); icon.setImageResource(R.mipmap.ic_launcher);
        LinearLayout iconRow = new LinearLayout(this); iconRow.setGravity(Gravity.CENTER); iconRow.addView(icon, new LinearLayout.LayoutParams(dp(76), dp(76))); box.addView(iconRow);
        TextView version = text("fWave " + BuildConfig.VERSION_NAME, 18, themedColor(android.R.attr.textColorPrimary, Color.WHITE)); version.setGravity(Gravity.CENTER); box.addView(version);
        TextView link = text("github.com/ffps/fwave", 14, 0xff70cbbb); link.setGravity(Gravity.CENTER);
        link.setOnClickListener(v -> openUrl("https://github.com/ffps/fwave")); box.addView(link);
        Button update = dialogButton("Проверить обновление");
        update.setOnClickListener(v -> checkForUpdate(update)); box.addView(update);
        Button log = dialogButton("Журнал диагностики"); log.setOnClickListener(v -> showLog()); box.addView(log);
        new AlertDialog.Builder(this).setTitle("О приложении").setView(box).setPositiveButton("Закрыть", null).show();
    }

    private void showLog() {
        TextView content = text(diagnosticLog.length() == 0 ? "Журнал пока пуст." : diagnosticLog.toString(), 12, themedColor(android.R.attr.textColorPrimary, Color.WHITE));
        content.setTextIsSelectable(true); content.setPadding(dp(16), dp(12), dp(16), dp(12));
        content.setTypeface(Typeface.MONOSPACE);
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        scroll.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(360)));
        new AlertDialog.Builder(this).setTitle("Журнал").setView(scroll).setNeutralButton("Очистить", (d,w) -> { diagnosticLog.setLength(0); logEvent("Журнал очищен"); })
                .setPositiveButton("Закрыть", null).show();
    }

    private void logEvent(String message) {
        String line = new java.text.SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new java.util.Date()) + "  " + message + "\n";
        diagnosticLog.append(line);
        if (diagnosticLog.length() > 50000) diagnosticLog.delete(0, diagnosticLog.length() - 50000);
        android.util.Log.i("fWave", message);
    }

    private void openUrl(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception e) { Toast.makeText(this, "Не удалось открыть ссылку", Toast.LENGTH_SHORT).show(); }
    }

    private void checkForUpdate(Button button) {
        button.setEnabled(false); button.setText("Проверка...");
        new Thread(() -> {
            String target = null; String latest = null; String error = null;
            try {
                HttpURLConnection c = (HttpURLConnection)new URL("https://api.github.com/repos/ffps/fwave/releases/latest").openConnection();
                c.setConnectTimeout(7000); c.setReadTimeout(7000); c.setRequestProperty("Accept", "application/vnd.github+json");
                java.io.InputStream in = c.getInputStream(); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096]; int n; while ((n=in.read(buf))>0) out.write(buf,0,n); in.close(); c.disconnect();
                JSONObject json = new JSONObject(out.toString("UTF-8")); latest = json.optString("tag_name", "");
                target = json.optString("html_url", "https://github.com/ffps/fwave/releases");
            } catch (Exception e) { error = e.getClass().getSimpleName(); }
            final String t=target, v=latest, err=error;
            runOnUiThread(() -> {
                button.setEnabled(true); button.setText("Проверить обновление");
                if (err != null) Toast.makeText(this, "Ошибка проверки: " + err, Toast.LENGTH_LONG).show();
                else if (v.equals("v" + BuildConfig.VERSION_NAME)) new AlertDialog.Builder(this).setMessage("Установлена последняя версия " + v).setPositiveButton("OK", null).show();
                else new AlertDialog.Builder(this).setMessage("Доступна версия " + v).setNegativeButton("Позже", null).setPositiveButton("Открыть релиз", (d,w) -> openUrl(t)).show();
            });
        }).start();
    }

    private void loadHistory() {
        try {
            JSONArray a = new JSONArray(preferences.getString("history", "[]"));
            for (int i=0;i<a.length();i++) history.add(a.getJSONObject(i));
        } catch (Exception e) { logEvent("Не удалось прочитать историю: " + e.getMessage()); }
    }

    private void persistHistory() {
        JSONArray a = new JSONArray(); for (JSONObject item : history) a.put(item);
        preferences.edit().putString("history", a.toString()).apply();
    }

    private JSONObject snapshotMeasurement() {
        try {
            JSONObject item = new JSONObject(); item.put("id", System.currentTimeMillis());
            item.put("date", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new java.util.Date()));
            item.put("points", samples.size()); item.put("passes", passes.size());
            JSONArray pts = new JSONArray();
            for (Sample p : samples) { JSONObject o=new JSONObject(); o.put("x",p.x); o.put("y",p.y); o.put("rssi",p.rssi); o.put("time",p.time); o.put("pass",p.passIndex); pts.put(o); }
            item.put("samples", pts);
            JSONArray ws = new JSONArray();
            for (MergedWall w : mergedWalls.get()) { JSONObject o=new JSONObject(); o.put("x1",w.x1); o.put("y1",w.y1); o.put("x2",w.x2); o.put("y2",w.y2); o.put("support",w.support); ws.put(o); }
            item.put("walls", ws); item.put("wallAngle", mapWallAngle);
            return item;
        } catch (Exception e) { logEvent("Ошибка формирования snapshot: " + e); return null; }
    }

    private void saveHistoryEntry() {
        JSONObject item = snapshotMeasurement(); if (item == null || samples.isEmpty()) return;
        history.add(0, item); while (history.size() > 50) history.remove(history.size()-1);
        persistHistory(); logEvent("Измерение сохранено в историю: " + item.optString("date"));
    }

    private void showHistory() {
        if (history.isEmpty()) { new AlertDialog.Builder(this).setTitle("История").setMessage("Сохранённых измерений пока нет.").setPositiveButton("OK", null).show(); return; }
        String[] labels = new String[history.size()];
        for (int i=0;i<history.size();i++) { JSONObject h=history.get(i); labels[i]=h.optString("date") + " · " + h.optInt("points") + " точек · " + h.optInt("passes") + " обходов"; }
        new AlertDialog.Builder(this).setTitle("История измерений").setItems(labels, (d,which) -> showHistoryItem(which)).setNegativeButton("Закрыть", null).show();
    }

    private void showHistoryItem(int index) {
        JSONObject item = history.get(index);
        String[] actions = {"Посмотреть карту", "Выгрузить JSON", "Удалить"};
        new AlertDialog.Builder(this).setTitle(item.optString("date")).setItems(actions, (d,which) -> {
            if (which==0) showHistoryMap(item);
            else if (which==1) exportHistory(item);
            else new AlertDialog.Builder(this).setMessage("Удалить измерение из истории?").setNegativeButton("Отмена",null).setPositiveButton("Удалить",(x,w)->{history.remove(index);persistHistory();showHistory();}).show();
        }).show();
    }

    private void showHistoryMap(JSONObject item) {
        HistoryMapView view = new HistoryMapView(this, item);
        new AlertDialog.Builder(this).setTitle(item.optString("date")).setView(view).setPositiveButton("Закрыть",null).show();
    }

    private void exportHistory(JSONObject item) {
        exportPending = item;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT); intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json"); intent.putExtra(Intent.EXTRA_TITLE, "fWave-" + item.optLong("id") + ".json");
        startActivityForResult(intent, EXPORT_REQUEST);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode==EXPORT_REQUEST && resultCode==RESULT_OK && data!=null && exportPending!=null) {
            try (OutputStream out=getContentResolver().openOutputStream(data.getData())) { out.write(exportPending.toString(2).getBytes("UTF-8")); Toast.makeText(this,"JSON сохранён",Toast.LENGTH_SHORT).show(); }
            catch(Exception e) { Toast.makeText(this,"Ошибка экспорта: "+e.getMessage(),Toast.LENGTH_LONG).show(); }
            exportPending=null;
        }
    }

    private class HistoryMapView extends View {
        final JSONObject item; final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        HistoryMapView(Context c, JSONObject data) { super(c); item=data; setBackgroundColor(0xff101f26); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas); JSONArray pts=item.optJSONArray("samples"), ws=item.optJSONArray("walls");
            if (pts==null || pts.length()==0) { p.setColor(Color.WHITE); canvas.drawText("Нет точек",dp(20),dp(40),p); return; }
            float minX=-5,maxX=5,minY=-5,maxY=5;
            for(int i=0;i<pts.length();i++){JSONObject o=pts.optJSONObject(i);minX=Math.min(minX,(float)o.optDouble("x"));maxX=Math.max(maxX,(float)o.optDouble("x"));minY=Math.min(minY,(float)o.optDouble("y"));maxY=Math.max(maxY,(float)o.optDouble("y"));}
            float scale=Math.min((getWidth()-dp(24))/Math.max(10,maxX-minX),(getHeight()-dp(24))/Math.max(10,maxY-minY));
            canvas.save();canvas.translate(getWidth()/2f,getHeight()/2f);canvas.scale(scale,scale);canvas.translate(-(minX+maxX)/2f,-(minY+maxY)/2f);
            if(ws!=null)for(int i=0;i<ws.length();i++){JSONObject o=ws.optJSONObject(i);p.setColor(o.optInt("support")==0?0xffb8e6c4:0xff78939d);p.setStrokeWidth(.15f);canvas.drawLine((float)o.optDouble("x1"),(float)o.optDouble("y1"),(float)o.optDouble("x2"),(float)o.optDouble("y2"),p);}
            for(int i=0;i<pts.length();i++){JSONObject o=pts.optJSONObject(i);int r=o.optInt("rssi");p.setColor(r>=-55?0xff21c77a:r>=-67?0xffffc247:0xfff05b55);canvas.drawCircle((float)o.optDouble("x"),(float)o.optDouble("y"),dp(3)/scale,p);}
            canvas.restore();
        }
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
            logEvent("ARCore запущен (" + cameraDescription + ")");
        } catch (Exception e) {
            logEvent("Ошибка ARCore: " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == CAMERA_REQUEST && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startAr();
        else logEvent("Отказано в разрешении на камеру: ARCore не сможет позиционировать телефон.");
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
            logEvent("Нет AR-трекинга: медленно перемещайте телефон, чтобы ARCore увидел окружение.");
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
                logEvent("Телефон наклонён: для начала измерения направьте камеру вертикально и повторите.");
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
        startStopButton.setText("СТОП");
        applyTheme();
        logEvent("Обход начат");
        logEvent(passes.isEmpty() ? "Первый обход начат" : "Повторный обход начат: совмещение по стартовой точке");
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
        saveHistoryEntry();
        startStopButton.setText("СТАРТ");
        applyTheme();
        logEvent("Обход завершён, точек: " + sampleCount);
        logEvent("Обход сохранён. Можно начать следующий.");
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
            signalText.setText(String.format(Locale.US, "%d dB", rssi));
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
        final double maxExtension = cornerExtension;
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

                double offsetB = (-ux * b.x1 - uy * b.y1
                        - ux * b.x2 - uy * b.y2) * 0.5;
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
                    addCornerPiece(display, walls, bLo, atB, vx, vy, -ux, -uy, offsetB);
                } else if (atB > bHi + 0.05) {
                    addCornerPiece(display, walls, bHi, atB, vx, vy, -ux, -uy, offsetB);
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
        else if (session != null) try { session.resume(); } catch (CameraNotAvailableException e) { logEvent("Камера недоступна: " + e.getMessage()); }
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
            boolean showHint = samples.isEmpty() && !passActive;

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

            paint.setStrokeCap(Paint.Cap.SQUARE);
            List<MergedWall> solidWalls = mergedWalls.get();
            for (MergedWall wall : solidWalls) {
                paint.setColor(wall.support == 0 ? 0xffb8e6c4 : 0xff78939d);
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
            if (showHint) {
                String[] lines = {"Нажмите СТАРТ.", "Телефон держите вертикально.", "Двигайтесь медленно."};
                paint.setColor(0xbfe8f0f2);
                paint.setTextSize(dp(15));
                paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                paint.setTextAlign(Paint.Align.CENTER);
                float lineHeight = dp(27);
                float startY = h * 0.5f - lineHeight;
                for (int i = 0; i < lines.length; i++)
                    canvas.drawText(lines[i], w * 0.5f, startY + i * lineHeight, paint);
                paint.setTextAlign(Paint.Align.LEFT);
                paint.setTypeface(Typeface.DEFAULT);
            }
        }
    }
}