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

import androidx.activity.ComponentActivity;
import androidx.compose.ui.platform.ComposeView;
import com.google.ar.core.ArCoreApk;
import com.google.ar.core.Config;
import com.google.ar.core.CameraConfig;
import com.google.ar.core.CameraConfigFilter;
import com.google.ar.core.Coordinates2d;
import com.google.ar.core.Frame;
import com.google.ar.core.Plane;
import com.google.ar.core.PointCloud;
import com.google.ar.core.HitResult;
import com.google.ar.core.DepthPoint;
import com.google.ar.core.Point;
import com.google.ar.core.Session;
import com.google.ar.core.TrackingState;
import com.google.ar.core.exceptions.CameraNotAvailableException;
import com.google.ar.core.exceptions.UnavailableArcoreNotInstalledException;
import com.google.ar.core.exceptions.UnavailableApkTooOldException;
import com.google.ar.core.exceptions.UnavailableSdkTooOldException;
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

public class MainActivity extends ComponentActivity implements GLSurfaceView.Renderer {
    private static final int CAMERA_REQUEST = 10;
    private GLSurfaceView glView;
    private FwaveUiState uiState;
    private SharedPreferences preferences;
    private static final float ROOM_DOOR_WIDTH = 0.6f;
    private float cornerExtension = 1.4f;
    private boolean wallpaperColors = true;
    private final List<JSONObject> history = new ArrayList<>();
    private static final int EXPORT_REQUEST = 71;
    private JSONObject exportPending;
    private final StringBuilder diagnosticLog = new StringBuilder();
    private MapView mapView;
    private int cameraTextureId;
    private boolean textureAssigned;
    private boolean activityResumed;
    private int cameraProgram;
    private int overlayProgram;
    private int overlayPositionHandle, overlayMvpHandle, overlayColorHandle;
    private final AtomicReference<float[]> pendingPreviewTap = new AtomicReference<>();
    private FloatBuffer quadVertices, quadTexCoords;
    private final float[] ndcCoordinates = {-1f,-1f, 1f,-1f, -1f,1f, 1f,1f};
    private final float[] transformedCoordinates = new float[8];
    private volatile int surfaceWidth, surfaceHeight, displayRotation;
    private int previewX, previewY, previewWidth, previewHeight;
    private int geometryWidth, geometryHeight;
    private String cameraDescription = "задняя камера";
    private Session session;
    private boolean installRequested;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AtomicReference<PoseData> latestPose = new AtomicReference<>();
    private final AtomicReference<PoseData> lastGoodPose = new AtomicReference<>();
    private volatile long lastGoodPoseAtMs;
    private final List<Sample> samples = new ArrayList<>();
    private final List<Pass> passes = new ArrayList<>();
    private final List<Room> manualRooms = Collections.synchronizedList(new ArrayList<>());
    private final List<Room> pinnedRooms = Collections.synchronizedList(new ArrayList<>());
    private final List<CornerMark> pendingRoomCorners = new ArrayList<>();
    private final AtomicReference<List<Room>> autoRooms = new AtomicReference<>(new ArrayList<>());
    private final AtomicReference<List<MergedWall>> rawArWalls = new AtomicReference<>(new ArrayList<>());
    private final Set<String> suppressedAutoRooms = Collections.synchronizedSet(new HashSet<>());
    private boolean showDebugInfo;
    private boolean showDetectedPlanes;
    private boolean showFeaturePoints;
    private volatile long lastTrackingDiagnosticUpdateMs;
    private boolean initialHintVisible = true;
    private PoseData firstAnchor;
    private float mapForwardX, mapForwardZ;
    private float mapRightX, mapRightZ;
    // Map coordinate assigned to the current AR pose; lets a later pass resume from a tapped point.
    private float mapOriginX, mapOriginY;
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
        showDebugInfo = preferences.getBoolean("show_debug_info", false);
        showDetectedPlanes = preferences.getBoolean("show_ar_planes", false);
        showFeaturePoints = preferences.getBoolean("show_ar_points", false);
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
        mapView = new MapView(this);
        glView = new GLSurfaceView(this);
        glView.setEGLContextClientVersion(2);
        glView.setRenderer(this);
        glView.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        glView.setZOrderMediaOverlay(true);
        // GLSurfaceView handles native touch dispatch before Compose pointerInput.
        // Capture taps here so the camera preview can reliably request an ARCore hit-test.
        final float[] previewDown = new float[2];
        final float previewTouchSlop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        glView.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    previewDown[0] = event.getX();
                    previewDown[1] = event.getY();
                    return true;
                case MotionEvent.ACTION_UP:
                    float dx = event.getX() - previewDown[0];
                    float dy = event.getY() - previewDown[1];
                    if (dx * dx + dy * dy <= previewTouchSlop * previewTouchSlop) {
                        markCornerAtPreview(event.getX(), event.getY());
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_MOVE:
                    return true;
                default:
                    return true;
            }
        });
        uiState = new FwaveUiState(cornerExtension, wallpaperColors);
        ComposeView composeView = new ComposeView(this);
        FwaveComposeUi.install(composeView, this, uiState);
        setContentView(composeView);
        updateComposeState();
    }

    public View mapViewForCompose() { return mapView; }

    public void showHistoryFromCompose(int index) {
        if (index < 0 || index >= history.size()) return;
        mapView.showHistory(history.get(index));
        mapView.invalidate();
    }

    public void leaveHistoryFromCompose() {
        mapView.clearHistory();
        mapView.invalidate();
    }

    public void saveHistoryToDownloadsFromCompose(int index) {
        if (index < 0 || index >= history.size()) return;
        try {
            JSONObject item = history.get(index);
            roundExportCoordinates(item);
            String name = "fWave-" + item.optLong("id") + ".json";
            android.content.ContentValues values = new android.content.ContentValues();
            values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json");
            values.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS);
            android.net.Uri uri = getContentResolver().insert(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new java.io.IOException("Не удалось создать файл");
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new java.io.IOException("Не удалось открыть файл");
                out.write(item.toString(2).getBytes("UTF-8"));
            }
            Toast.makeText(this, "Сохранено в Download/" + name, Toast.LENGTH_LONG).show();
            logEvent("История экспортирована в Download/" + name);
        } catch (Exception e) {
            Toast.makeText(this, "Ошибка сохранения: " + e.getMessage(), Toast.LENGTH_LONG).show();
            logEvent("Ошибка экспорта истории: " + e);
        }
    }
    public View cameraViewForCompose() { return glView; }
    public String versionNameForCompose() { return BuildConfig.VERSION_NAME; }

    private void updateComposeState() {
        if (uiState == null) return;
        String rssi = lastRssi == Integer.MIN_VALUE ? "— dBm"
                : String.format(Locale.US, "%d dBm", lastRssi);
        String stats = String.format(Locale.US, "Обходов: %d · Точек: %d",
                passes.size() + (passActive ? 1 : 0), sampleCount);
        uiState.setMeasurement(rssi, stats, passActive,
                !samples.isEmpty() || !passes.isEmpty() || !wallCache.isEmpty());
        uiState.updateInitialHintVisibility(initialHintVisible);
        uiState.setSettings(cornerExtension, wallpaperColors, showDebugInfo);
        uiState.updateManualCornerCount(pendingRoomCorners.size());
    }

    public void onStartStopFromCompose() { if (passActive) finishPass(); else setAnchor(); }

    public void markCornerFromCompose() {
        if(!passActive||firstAnchor==null||!mapReady)return;
        PoseData pose=latestPose.get();
        if(pose==null||!pose.tracking){
            PoseData last=lastGoodPose.get();
            long age=android.os.SystemClock.elapsedRealtime()-lastGoodPoseAtMs;
            if(last!=null&&age>=0&&age<=3000)pose=last;
            else{
                Toast.makeText(this,"AR-трекинг временно недоступен. Повторите отметку позже.",Toast.LENGTH_SHORT).show();
                return;
            }
        }
        float dx=pose.x-firstAnchor.x,dz=pose.z-firstAnchor.z;
        float x=mapOriginX+dx*mapRightX+dz*mapRightZ;
        float y=mapOriginY+dx*mapForwardX+dz*mapForwardZ;
        addManualCorner(x,y,"телефон");
    }

    // Preview taps are converted to ARCore display coordinates and processed on the GL thread.
    public void markCornerAtPreview(float xPx,float yPx) {
        if(!passActive||firstAnchor==null||!mapReady||glView==null)return;
        int viewWidth=glView.getWidth(),viewHeight=glView.getHeight();
        if(viewWidth<=0||viewHeight<=0||surfaceWidth<=0||surfaceHeight<=0)return;
        float sx=xPx*surfaceWidth/viewWidth;
        float sy=yPx*surfaceHeight/viewHeight;
        float top=surfaceHeight-previewY-previewHeight;
        float hitX=sx-previewX;
        float hitY=sy-top;
        if(hitX<0||hitY<0||hitX>=previewWidth||hitY>=previewHeight)return;
        pendingPreviewTap.set(new float[]{hitX,hitY});
    }

    private void processPreviewHitTest(Frame frame) {
        float[] tap=pendingPreviewTap.getAndSet(null);
        if(tap==null||!passActive||firstAnchor==null||!mapReady)return;
        try {
            List<HitResult> hits=frame.hitTest(tap[0],tap[1]);
            HitResult chosen=null;
            for(HitResult hit:hits){
                com.google.ar.core.Trackable trackable=hit.getTrackable();
                if(trackable instanceof Plane){
                    Plane plane=(Plane)trackable;
                    if(plane.getType()==Plane.Type.VERTICAL
                            &&plane.getTrackingState()==TrackingState.TRACKING
                            &&plane.getSubsumedBy()==null
                            &&plane.isPoseInPolygon(hit.getHitPose())){
                        chosen=hit;
                        break;
                    }
                }else if(chosen==null&&(trackable instanceof DepthPoint||trackable instanceof Point)){
                    chosen=hit;
                }
            }
            if(chosen==null){
                handler.post(()->Toast.makeText(this,
                        "ARCore не нашёл поверхность в этой точке. Наведите на стену и попробуйте ещё раз.",
                        Toast.LENGTH_SHORT).show());
                return;
            }
            float[] world=chosen.getHitPose().getTranslation();
            float dx=world[0]+poseOffsetX-firstAnchor.x;
            float dz=world[2]+poseOffsetZ-firstAnchor.z;
            float x=mapOriginX+dx*mapRightX+dz*mapRightZ;
            float y=mapOriginY+dx*mapForwardX+dz*mapForwardZ;
            handler.post(()->addManualCorner(x,y,"касание превью"));
        }catch(Exception e){
            handler.post(()->Toast.makeText(this,"Не удалось определить точку ARCore.",Toast.LENGTH_SHORT).show());
            logEvent("Ошибка hitTest: "+e.getClass().getSimpleName()+": "+e.getMessage());
        }
    }

    private void addManualCorner(float x,float y,String source) {
        if(!passActive||firstAnchor==null||!mapReady)return;
        pendingRoomCorners.add(new CornerMark(x,y,0,0));
        int count=pendingRoomCorners.size();
        if(count<3){
            updateComposeState();mapView.postInvalidate();
            Toast.makeText(this,count==1?"Отметьте второй угол комнаты":"Отметьте третий угол комнаты",Toast.LENGTH_LONG).show();
            logEvent("Угол комнаты отмечен: "+source);
            return;
        }
        CornerMark p1=pendingRoomCorners.get(0),p2=pendingRoomCorners.get(1),p3=pendingRoomCorners.get(2);
        float rawAx=p2.x-p1.x,rawAy=p2.y-p1.y,len=(float)Math.hypot(rawAx,rawAy);
        if(len<1){
            pendingRoomCorners.remove(2);updateComposeState();mapView.postInvalidate();
            Toast.makeText(this,"Первая сторона слишком короткая. Первые две точки сохранены.",Toast.LENGTH_SHORT).show();return;
        }
        float angle=snapRoomAxisAngle((float)Math.atan2(rawAy,rawAx));
        float ux=(float)Math.cos(angle),uy=(float)Math.sin(angle);
        float p2x=p1.x+ux*len,p2y=p1.y+uy*len;
        float vx=-uy,vy=ux,bx=p3.x-p2x,by=p3.y-p2y,side=bx*vx+by*vy;
        if(Math.abs(side)<1){
            pendingRoomCorners.remove(2);updateComposeState();mapView.postInvalidate();
            Toast.makeText(this,"Третья точка слишком близко к первой стороне. Первые две сохранены — отойдите от неё минимум на 1 м.",Toast.LENGTH_LONG).show();return;
        }
        if(side<0){vx=-vx;vy=-vy;}
        float w=Math.abs(side),p3x=p2x+vx*w,p3y=p2y+vy*w,p4x=p1.x+vx*w,p4y=p1.y+vy*w;
        Room room=new Room(new float[]{p1.x,p2x,p3x,p4x},new float[]{p1.y,p2y,p3y,p4y});
        detectRoomDoorways(room,samples);manualRooms.add(room);pendingRoomCorners.clear();
        refreshRoomDisplay();updateComposeState();mapView.postInvalidate();
        logEvent(String.format(Locale.US,"Комната построена: %.2f × %.2f м (последняя отметка: %s)",len,w,source));
        Toast.makeText(this,"Комната добавлена",Toast.LENGTH_SHORT).show();
    }
    // Existing rooms establish the common wall direction for the whole floor plan.
    // Correct only small angular deviations; larger differences may be genuine geometry.
    private float snapRoomAxisAngle(float measuredAngle){
        List<Room> existing=new ArrayList<>(autoRooms.get());
        synchronized(manualRooms){existing.addAll(manualRooms);}
        if(existing.isEmpty())return measuredAngle;
        Room reference=existing.get(0);
        float referenceAngle=(float)Math.atan2(reference.y[1]-reference.y[0],reference.x[1]-reference.x[0]);
        double quarterTurn=Math.PI*.5;
        double turns=Math.rint((measuredAngle-referenceAngle)/quarterTurn);
        double snapped=referenceAngle+turns*quarterTurn;
        double difference=measuredAngle-snapped;
        while(difference>Math.PI)difference-=Math.PI*2;
        while(difference<-Math.PI)difference+=Math.PI*2;
        return Math.abs(difference)<=Math.toRadians(8)?(float)snapped:measuredAngle;
    }

    private boolean isRoomPinned(Room room){
        if(room==null||room.locked)return room!=null;
        String key=roomKey(room);
        synchronized(pinnedRooms){for(Room pinned:pinnedRooms)if(roomKey(pinned).equals(key))return true;}
        return false;
    }
    public void undoRoomFromCompose(){
        if(!pendingRoomCorners.isEmpty()){pendingRoomCorners.clear();updateComposeState();mapView.postInvalidate();logEvent("Построение комнаты отменено");return;}
        synchronized(manualRooms){
            for(int i=manualRooms.size()-1;i>=0;i--){
                Room room=manualRooms.get(i);
                if(!isRoomPinned(room)){
                    manualRooms.remove(i);refreshRoomDisplay();mapView.postInvalidate();logEvent("Последняя незакреплённая ручная комната отменена");return;
                }
            }
        }
        List<Room> list=new ArrayList<>(autoRooms.get());
        for(int i=list.size()-1;i>=0;i--){
            Room room=list.get(i);
            if(!isRoomPinned(room)){
                list.remove(i);suppressedAutoRooms.add(roomKey(room));autoRooms.set(list);
                refreshRoomDisplay();mapView.postInvalidate();logEvent("Последняя незакреплённая автоматическая комната отменена");return;
            }
        }
        Toast.makeText(this,"Нет незакреплённых комнат для отмены",Toast.LENGTH_SHORT).show();
    }
    private void refreshRoomDisplay(){
        List<Room> all=new ArrayList<>(autoRooms.get());synchronized(manualRooms){all.addAll(manualRooms);}List<MergedWall> edges=new ArrayList<>();
        for(Room room:all)for(int e=0;e<4;e++){float ax=room.x[e],ay=room.y[e],dx=room.x[(e+1)%4]-ax,dy=room.y[(e+1)%4]-ay,len=(float)Math.hypot(dx,dy),cursor=0;List<Doorway> doors=room.doorsForEdge(e);doors.sort((p,q)->Float.compare(p.position,q.position));
            for(Doorway d:doors){float lo=Math.max(cursor,d.position-d.width/2),hi=Math.min(len,d.position+d.width/2);if(lo>cursor+.08f)edges.add(new MergedWall(ax+dx*cursor/len,ay+dy*cursor/len,ax+dx*lo/len,ay+dy*lo/len,2));cursor=Math.max(cursor,hi);}
            if(len>cursor+.08f)edges.add(new MergedWall(ax+dx*cursor/len,ay+dy*cursor/len,ax+dx,ay+dy,2));}mergedWalls.set(edges);
    }
    // A doorway is accepted only when a continuous, same-pass route has stable samples
    // on both sides of the wall before and after crossing it.
    private void detectRoomDoorways(Room room,List<Sample> route){
        for(int e=0;e<4;e++){
            float ax=room.x[e],ay=room.y[e],wx=room.x[(e+1)%4]-ax,wy=room.y[(e+1)%4]-ay;
            float len=(float)Math.hypot(wx,wy);
            if(len<ROOM_DOOR_WIDTH)continue;
            for(int i=2;i<route.size()-1;i++){
                Sample before=route.get(i-2),p=route.get(i-1),q=route.get(i),after=route.get(i+1);
                if(before.passIndex!=p.passIndex||p.passIndex!=q.passIndex||q.passIndex!=after.passIndex)continue;
                float m0=(float)Math.hypot(p.x-before.x,p.y-before.y);
                float m1=(float)Math.hypot(q.x-p.x,q.y-p.y);
                float m2=(float)Math.hypot(after.x-q.x,after.y-q.y);
                if(m1<.08f||m0>1.5f||m1>1.5f||m2>1.5f)continue;
                float sideBefore=((before.x-ax)*wy-(before.y-ay)*wx)/len;
                float sideP=((p.x-ax)*wy-(p.y-ay)*wx)/len;
                float sideQ=((q.x-ax)*wy-(q.y-ay)*wx)/len;
                float sideAfter=((after.x-ax)*wy-(after.y-ay)*wx)/len;
                // AR samples can land very close to the wall line; require a small but real offset on both sides.
                if(sideP*sideQ>=0f||Math.abs(sideP)<.04f||Math.abs(sideQ)<.04f)continue;
                if(sideBefore*sideP<=0f||sideQ*sideAfter<=0f)continue;
                float den=(q.x-p.x)*wy-(q.y-p.y)*wx;
                if(Math.abs(den)<1e-6f)continue;
                float t=((ax-p.x)*wy-(ay-p.y)*wx)/den;
                float u=((ax-p.x)*(q.y-p.y)-(ay-p.y)*(q.x-p.x))/den;
                // The opening center is clamped below so a 0.6 m doorway always fits on the wall.
                // Do not reject a real crossing merely because it is close to a room corner.
                if(t<=0f||t>=1f||u<.03f||u>.97f)continue;
                float crossX=p.x+t*(q.x-p.x),crossY=p.y+t*(q.y-p.y);
                if(Math.hypot(before.x-crossX,before.y-crossY)>2.0||
                   Math.hypot(after.x-crossX,after.y-crossY)>2.0)continue;
                float pos=Math.max(ROOM_DOOR_WIDTH*.5f,Math.min(len-ROOM_DOOR_WIDTH*.5f,u*len));
                boolean duplicate=false;
                for(int di=0;di<room.doors.size();di++){
                    Doorway d=room.doors.get(di);
                    if(d.edge==e&&Math.abs(d.position-pos)<.6f){
                        room.doors.set(di,new Doorway(e,(d.position+pos)*.5f,ROOM_DOOR_WIDTH));
                        duplicate=true;break;
                    }
                }
                if(!duplicate)room.doors.add(new Doorway(e,pos,ROOM_DOOR_WIDTH));
            }
        }
    }
    private List<Room> findAutoRooms(List<WallSegment> walls){
        double ux=Math.cos(mapWallAngle),uy=Math.sin(mapWallAngle),vx=-uy,vy=ux;List<RoomLine> h=new ArrayList<>(),v=new ArrayList<>();
        for(WallSegment w:walls){if(w.support<3)continue;double x1=w.x1*ux+w.y1*uy,y1=w.x1*vx+w.y1*vy,x2=w.x2*ux+w.y2*uy,y2=w.x2*vx+w.y2*vy;if(w.axis==0)addRoomLine(h,(y1+y2)/2,Math.min(x1,x2),Math.max(x1,x2));else if(w.axis==1)addRoomLine(v,(x1+x2)/2,Math.min(y1,y2),Math.max(y1,y2));}
        List<Room> out=new ArrayList<>();synchronized(pinnedRooms){for(Room pinned:pinnedRooms)out.add(copyRoom(pinned));}for(int i=0;i<h.size();i++)for(int j=i+1;j<h.size();j++){RoomLine a=h.get(i),b=h.get(j);double height=Math.abs(a.offset-b.offset);if(height<1.5||height>20)continue;
            for(int k=0;k<v.size();k++)for(int n=k+1;n<v.size();n++){RoomLine c=v.get(k),d=v.get(n);double width=Math.abs(c.offset-d.offset);if(width<1.5||width>20)continue;double x1=Math.min(c.offset,d.offset),x2=Math.max(c.offset,d.offset),y1=Math.min(a.offset,b.offset),y2=Math.max(a.offset,b.offset);
                if(roomCoverage(a,x1,x2)<.62||roomCoverage(b,x1,x2)<.62||roomCoverage(c,y1,y2)<.62||roomCoverage(d,y1,y2)<.62)continue;
                double[] xx={x1,x2,x2,x1},yy={y1,y1,y2,y2};float[] xs=new float[4],ys=new float[4];for(int z=0;z<4;z++){xs[z]=(float)(ux*xx[z]+vx*yy[z]);ys[z]=(float)(uy*xx[z]+vy*yy[z]);}
                Room room=new Room(xs,ys);if(suppressedAutoRooms.contains(roomKey(room)))continue;detectRoomDoorways(room,samples);boolean duplicate=false;for(Room old:out)if(Math.hypot((room.x[0]+room.x[2]-old.x[0]-old.x[2])/2,(room.y[0]+room.y[2]-old.y[0]-old.y[2])/2)<.7)duplicate=true;if(!duplicate)out.add(room);}}return out;
    }
    private String roomKey(Room room){return Math.round((room.x[0]+room.x[2])*.5f*2)+":"+Math.round((room.y[0]+room.y[2])*.5f*2);}
    private Room copyRoom(Room room){Room copy=new Room(room.x.clone(),room.y.clone());copy.locked=room.locked;copy.doors.addAll(room.doors);return copy;}
    private void reanchorAtMapPoint(float x,float y){
        PoseData pose=latestPose.get();
        if(!passActive||pose==null||!pose.tracking){Toast.makeText(this,"Начните обход и дождитесь AR-трекинга",Toast.LENGTH_SHORT).show();return;}
        float horizontalLength=(float)Math.hypot(pose.forwardX,pose.forwardZ);
        if(horizontalLength<0.15f){Toast.makeText(this,"Направьте телефон вертикально и повторите",Toast.LENGTH_SHORT).show();return;}
        firstAnchor=pose;
        mapOriginX=x;mapOriginY=y;
        // The user has returned to the original start orientation; use the current heading as the map basis.
        mapForwardX=pose.forwardX/horizontalLength;mapForwardZ=pose.forwardZ/horizontalLength;
        mapRightX=mapForwardZ;mapRightZ=-mapForwardX;
        logEvent(String.format(Locale.US,"Начало нового отсчёта координат и ориентации: %.2f, %.2f м",x,y));
        Toast.makeText(this,"Начало и направление отсчёта обновлены",Toast.LENGTH_SHORT).show();mapView.invalidate();
    }
    private void lockRoom(Room room){if(room==null)return;room.locked=true;if(!manualRooms.contains(room)){boolean found=false;synchronized(pinnedRooms){for(Room r:pinnedRooms)if(roomKey(r).equals(roomKey(room))){found=true;break;}if(!found)pinnedRooms.add(copyRoom(room));}}refreshRoomDisplay();mapView.invalidate();logEvent("Комната закреплена");}
    private void deleteRoom(Room room){if(room==null)return;boolean manual=manualRooms.remove(room);synchronized(pinnedRooms){pinnedRooms.removeIf(r->roomKey(r).equals(roomKey(room)));}List<Room> list=new ArrayList<>(autoRooms.get());list.removeIf(r->roomKey(r).equals(roomKey(room)));autoRooms.set(list);if(!manual)suppressedAutoRooms.add(roomKey(room));refreshRoomDisplay();mapView.invalidate();logEvent("Комната удалена");}
    private void showRoomActions(Room room){if(room==null)return;LinearLayout actions=new LinearLayout(this);actions.setOrientation(LinearLayout.HORIZONTAL);actions.setGravity(Gravity.CENTER);actions.setPadding(dp(12),dp(4),dp(12),dp(4));AlertDialog dialog=new AlertDialog.Builder(this).setView(actions).create();ImageView lock=new ImageView(this);lock.setImageResource(room.locked?android.R.drawable.ic_lock_lock:android.R.drawable.ic_lock_idle_lock);lock.setPadding(dp(8),dp(8),dp(8),dp(8));lock.setContentDescription(room.locked?"Комната закреплена":"Закрепить комнату");lock.setOnClickListener(v->{dialog.dismiss();lockRoom(room);});ImageView delete=new ImageView(this);delete.setImageResource(android.R.drawable.ic_menu_delete);delete.setPadding(dp(8),dp(8),dp(8),dp(8));delete.setContentDescription("Удалить комнату");delete.setOnClickListener(v->{dialog.dismiss();deleteRoom(room);});actions.addView(lock,new LinearLayout.LayoutParams(dp(48),dp(48)));actions.addView(delete,new LinearLayout.LayoutParams(dp(48),dp(48)));dialog.show();if(dialog.getWindow()!=null)dialog.getWindow().setLayout(dp(136),WindowManager.LayoutParams.WRAP_CONTENT);}
    private void addRoomLine(List<RoomLine> lines,double offset,double lo,double hi){for(RoomLine l:lines)if(Math.abs(l.offset-offset)<.4){l.intervals.add(new double[]{lo,hi});return;}RoomLine l=new RoomLine(offset);l.intervals.add(new double[]{lo,hi});lines.add(l);}
    private double roomCoverage(RoomLine l,double lo,double hi){List<double[]> a=new ArrayList<>();for(double[] p:l.intervals){double x=Math.max(lo,p[0]),y=Math.min(hi,p[1]);if(y>x)a.add(new double[]{x,y});}a.sort((x,y)->Double.compare(x[0],y[0]));double covered=0,end=lo;for(double[] p:a){if(p[0]>end)covered+=p[1]-p[0];else if(p[1]>end)covered+=p[1]-end;end=Math.max(end,p[1]);}return covered/Math.max(.01,hi-lo);}
    public void clearMeasurementFromCompose() { clearMeasurement(); }
    public void openProjectFromCompose() { openUrl("https://github.com/ffps/fwave"); }
    public void openUrlFromCompose(String url) { openUrl(url); }

    public void saveSettingsFromCompose(float extension, boolean dynamicColors, boolean debugInfo) {
        cornerExtension = Math.max(0.5f, Math.min(2.5f, extension));
        wallpaperColors = dynamicColors;
        showDebugInfo = debugInfo;
        preferences.edit().putFloat("corner_extension", cornerExtension)
                .putBoolean("wallpaper_colors", wallpaperColors).putBoolean("show_debug_info", showDebugInfo).apply();
        updateComposeState();
        logEvent("Настройки изменены: достраивание " + cornerExtension
                + " м, wallpaper colors " + wallpaperColors);
    }

    public void clearLogFromCompose() {
        diagnosticLog.setLength(0);
        logEvent("Журнал очищен");
    }

    public void copyLogFromCompose() {
        android.content.ClipboardManager clipboard =
                (android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("fWave diagnostics", diagnosticLog.toString()));
            Toast.makeText(this, "Журнал скопирован", Toast.LENGTH_SHORT).show();
        }
    }

    public int historyCountForCompose() { return history.size(); }
    public String historyLabelForCompose(int index) {
        if (index < 0 || index >= history.size()) return "";
        JSONObject item = history.get(index);
        return item.optString("date") + " · " + item.optInt("points")
                + " точек · " + item.optInt("passes") + " обходов";
    }
    public String historyDateForCompose(int index) {
        return index >= 0 && index < history.size()
                ? history.get(index).optString("date") : "Измерение";
    }
    public View historyMapForCompose(int index) {
        if (index < 0 || index >= history.size()) return new View(this);
        return new HistoryMapView(this, history.get(index));
    }
    public void exportHistoryFromCompose(int index) {
        if (index >= 0 && index < history.size()) exportHistory(history.get(index));
    }
    public void deleteHistoryFromCompose(int index) {
        if (index >= 0 && index < history.size()) {
            history.remove(index);
            mapView.clearHistory();
            persistHistory();
            logEvent("Запись истории удалена");
        }
    }

    private void clearMeasurement() {
        if (passActive) finishPass();
        samples.clear(); passes.clear(); wallCache.clear(); manualRooms.clear(); pendingRoomCorners.clear(); autoRooms.set(new ArrayList<>()); rawArWalls.set(new ArrayList<>()); suppressedAutoRooms.clear();
        mapView.clearSelection();
        lastRssi = Integer.MIN_VALUE;
        wallSegments.set(new ArrayList<>()); mergedWalls.set(new ArrayList<>());
        firstAnchor = null; passActive = false; sampleCount = 0; mapOriginX = mapOriginY = 0f; pinnedRooms.clear();
        initialHintVisible = true;
        wallAngleSet = false; mapWallAngle = 0; mapReady = false;
        refreshRoomDisplay();
        poseInitialized = false; jumpPending = false; poseOffsetX = poseOffsetZ = 0;
        lastGoodPose.set(null); lastGoodPoseAtMs = 0;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateComposeState();
        logEvent("Готово к новому измерению");
        renderMapStats(); mapView.invalidate(); logEvent("Текущее измерение очищено");
    }

    private void logEvent(String message) {
        String line = new java.text.SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new java.util.Date()) + "  " + message + "\n";
        diagnosticLog.append(line);
        if (diagnosticLog.length() > 50000) diagnosticLog.delete(0, diagnosticLog.length() - 50000);
        android.util.Log.i("fWave", message);
        if (uiState != null) runOnUiThread(() -> uiState.updateLogText(diagnosticLog.toString()));
    }

    private void openUrl(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception e) { Toast.makeText(this, "Не удалось открыть ссылку", Toast.LENGTH_SHORT).show(); }
    }

    public void checkForUpdateFromCompose() {
        if (uiState != null) uiState.updateUpdateChecking(true);
        new Thread(() -> {
            String target = null, latest = null, error = null;
            try {
                HttpURLConnection c = (HttpURLConnection)new URL("https://api.github.com/repos/ffps/fwave/releases/latest").openConnection();
                c.setConnectTimeout(7000); c.setReadTimeout(7000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                java.io.InputStream in = c.getInputStream();
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close(); c.disconnect();
                JSONObject json = new JSONObject(out.toString("UTF-8"));
                latest = json.optString("tag_name", "");
                target = json.optString("html_url", "https://github.com/ffps/fwave/releases");
            } catch (Exception e) { error = e.getClass().getSimpleName(); }
            final String targetUrl = target, version = latest, failure = error;
            runOnUiThread(() -> {
                if (uiState == null) return;
                uiState.updateUpdateChecking(false);
                if (failure != null) uiState.setUpdateResult("Ошибка проверки обновлений: " + failure, "");
                else if (version.equals("v" + BuildConfig.VERSION_NAME))
                    uiState.setUpdateResult("Установлена последняя версия " + version, "");
                else uiState.setUpdateResult("Доступна версия " + version, targetUrl);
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

    private static double roundExportCoordinate(float value) {
        return Math.round((double)value * 10000.0) / 10000.0;
    }

    // Round both newly created and older history records at every export path.
    private void roundExportCoordinates(JSONObject item) {
        JSONArray points = item.optJSONArray("samples");
        if (points != null) for (int i = 0; i < points.length(); i++) {
            JSONObject point = points.optJSONObject(i);
            if (point == null) continue;
            try {
                point.put("x", Math.round(point.optDouble("x") * 10000.0) / 10000.0);
                point.put("y", Math.round(point.optDouble("y") * 10000.0) / 10000.0);
            } catch (Exception ignored) { }
        }
        JSONArray walls = item.optJSONArray("walls");
        if (walls != null) for (int i = 0; i < walls.length(); i++) {
            JSONObject wall = walls.optJSONObject(i);
            if (wall == null) continue;
            try {
                wall.put("x1", Math.round(wall.optDouble("x1") * 10000.0) / 10000.0);
                wall.put("y1", Math.round(wall.optDouble("y1") * 10000.0) / 10000.0);
                wall.put("x2", Math.round(wall.optDouble("x2") * 10000.0) / 10000.0);
                wall.put("y2", Math.round(wall.optDouble("y2") * 10000.0) / 10000.0);
            } catch (Exception ignored) { }
        }
    }

    private JSONObject snapshotMeasurement() {
        try {
            JSONObject item = new JSONObject(); item.put("id", System.currentTimeMillis());
            item.put("date", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new java.util.Date()));
            item.put("points", samples.size()); item.put("passes", passes.size());
            JSONArray pts = new JSONArray();
            for (Sample p : samples) { JSONObject o=new JSONObject(); o.put("x",roundExportCoordinate(p.x)); o.put("y",roundExportCoordinate(p.y)); o.put("rssi",p.rssi); o.put("time",p.time); o.put("pass",p.passIndex); pts.put(o); }
            item.put("samples", pts);
            JSONArray ws = new JSONArray();
            for (MergedWall w : mergedWalls.get()) { JSONObject o=new JSONObject(); o.put("x1",roundExportCoordinate(w.x1)); o.put("y1",roundExportCoordinate(w.y1)); o.put("x2",roundExportCoordinate(w.x2)); o.put("y2",roundExportCoordinate(w.y2)); o.put("support",w.support); ws.put(o); }
            item.put("walls", ws);
            JSONArray savedRooms = new JSONArray();
            List<Room> roomsToSave = new ArrayList<>(autoRooms.get());
            synchronized(manualRooms){roomsToSave.addAll(manualRooms);}
            for(Room room:roomsToSave){
                JSONObject savedRoom=new JSONObject();JSONArray xs=new JSONArray(),ys=new JSONArray(),doors=new JSONArray();
                for(int i=0;i<4;i++){xs.put(roundExportCoordinate(room.x[i]));ys.put(roundExportCoordinate(room.y[i]));}
                for(Doorway doorway:room.doors){JSONObject d=new JSONObject();d.put("edge",doorway.edge);d.put("position",roundExportCoordinate(doorway.position));d.put("width",ROOM_DOOR_WIDTH);doors.put(d);}
                savedRoom.put("x",xs);savedRoom.put("y",ys);savedRoom.put("doors",doors);savedRooms.put(savedRoom);
            }
            item.put("rooms",savedRooms);
            item.put("wallAngle", mapWallAngle);
            return item;
        } catch (Exception e) { logEvent("Ошибка формирования snapshot: " + e); return null; }
    }

    private void saveHistoryEntry() {
        JSONObject item = snapshotMeasurement(); if (item == null || samples.isEmpty()) return;
        history.add(0, item); while (history.size() > 50) history.remove(history.size()-1);
        persistHistory(); logEvent("Измерение сохранено в историю: " + item.optString("date"));
    }

    private void exportHistory(JSONObject item) {
        roundExportCoordinates(item);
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
            runOnUiThread(() -> Toast.makeText(this,
                    "AR-трекинг ещё не готов. Медленно перемещайте телефон и повторите.",
                    Toast.LENGTH_LONG).show());
            return;
        }
        if (passActive) { finishPass(); return; }
        if (firstAnchor == null) {
            firstAnchor = pose;
            mapOriginX = mapOriginY = 0f;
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
        pendingRoomCorners.clear();
        initialHintVisible = false;
        passActive = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateComposeState();
        logEvent("Обход начат");
        logEvent(passes.isEmpty() ? "Первый обход начат" : "Повторный обход начат");
        renderMapStats();
    }

    private void finishPass() {
        if (!passActive) return;
        passActive = false;
        pendingRoomCorners.clear();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        passes.add(new Pass(sampleCount));
        saveHistoryEntry();
        updateComposeState();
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
        float dx = pose.x - firstAnchor.x;
        float dz = pose.z - firstAnchor.z;
        float x = mapOriginX + dx * mapRightX + dz * mapRightZ;
        float y = mapOriginY + dx * mapForwardX + dz * mapForwardZ;
        samples.add(new Sample(x, y, rssi, now, passes.size()));
        if(!autoRooms.get().isEmpty()||!manualRooms.isEmpty()){
            for(Room room:autoRooms.get())detectRoomDoorways(room,samples);
            synchronized(manualRooms){for(Room room:manualRooms)detectRoomDoorways(room,samples);}
            refreshRoomDisplay();
        }
        mapView.postInvalidate();
        sampleCount++;
        runOnUiThread(() -> {
            updateComposeState();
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
        updateComposeState();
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
        String overlayVertex = "attribute vec4 aPosition; uniform mat4 uMvp; void main(){ gl_Position=uMvp*aPosition; gl_PointSize=5.0; }";
        String overlayFragment = "precision mediump float; uniform vec4 uColor; void main(){ gl_FragColor=uColor; }";
        int ovs=compileShader(GLES20.GL_VERTEX_SHADER,overlayVertex);
        int ofs=compileShader(GLES20.GL_FRAGMENT_SHADER,overlayFragment);
        overlayProgram=GLES20.glCreateProgram();
        GLES20.glAttachShader(overlayProgram,ovs);
        GLES20.glAttachShader(overlayProgram,ofs);
        GLES20.glLinkProgram(overlayProgram);
        overlayPositionHandle=GLES20.glGetAttribLocation(overlayProgram,"aPosition");
        overlayMvpHandle=GLES20.glGetUniformLocation(overlayProgram,"uMvp");
        overlayColorHandle=GLES20.glGetUniformLocation(overlayProgram,"uColor");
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
            processPreviewHitTest(frame);
            com.google.ar.core.Camera camera = frame.getCamera();
            frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, ndcCoordinates, Coordinates2d.TEXTURE_NORMALIZED, transformedCoordinates);
            quadTexCoords.position(0);
            quadTexCoords.put(transformedCoordinates).position(0);
            TrackingState trackingState = camera.getTrackingState();
            boolean tracking = trackingState == TrackingState.TRACKING;
            if (showDebugInfo) {
                String diagnostic = formatTrackingDiagnostic(camera, trackingState);
                long now = android.os.SystemClock.elapsedRealtime();
                if (now - lastTrackingDiagnosticUpdateMs >= 250) {
                    lastTrackingDiagnosticUpdateMs = now;
                    handler.post(() -> {
                        if (uiState != null) uiState.updateTrackingDiagnostic(diagnostic);
                    });
                }
            }
            if (tracking) {
                float[] t = camera.getPose().getTranslation();
                float[] forward = camera.getPose().rotateVector(new float[]{0f, 0f, -1f});
                updateStablePose(t[0], t[2], forward[0], forward[2], frame.getTimestamp());
                PoseData stablePose = latestPose.get();
                if (stablePose != null && stablePose.tracking) {
                    lastGoodPose.set(stablePose);
                    lastGoodPoseAtMs = android.os.SystemClock.elapsedRealtime();
                }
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
            if(showDetectedPlanes||showFeaturePoints)drawArOverlays(frame,camera);
        } catch (CameraNotAvailableException | IllegalStateException ignored) { }
    }

    private void drawArOverlays(Frame frame,com.google.ar.core.Camera camera) {
        if(overlayProgram==0)return;
        float[] view=new float[16],projection=new float[16],mvp=new float[16];
        camera.getViewMatrix(view,0);
        camera.getProjectionMatrix(projection,0,.05f,50f);
        android.opengl.Matrix.multiplyMM(mvp,0,projection,0,view,0);
        GLES20.glViewport(previewX,previewY,previewWidth,previewHeight);
        GLES20.glUseProgram(overlayProgram);
        GLES20.glUniformMatrix4fv(overlayMvpHandle,1,false,mvp,0);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA,GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glLineWidth(2f);
        if(showDetectedPlanes){
            for(Plane plane:session.getAllTrackables(Plane.class)){
                if(plane.getTrackingState()!=TrackingState.TRACKING||plane.getSubsumedBy()!=null)continue;
                FloatBuffer polygon=plane.getPolygon();
                if(polygon==null)continue;
                FloatBuffer vertices=polygon.duplicate();
                int count=vertices.remaining()/2;
                if(count<3)continue;
                float[] xyz=new float[count*3];
                for(int i=0;i<count;i++){
                    float lx=vertices.get(),lz=vertices.get();
                    float[] world=plane.getCenterPose().transformPoint(new float[]{lx,0f,lz});
                    xyz[i*3]=world[0];xyz[i*3+1]=world[1];xyz[i*3+2]=world[2];
                }
                FloatBuffer buffer=floatBuffer(xyz);
                GLES20.glUniform4f(overlayColorHandle,
                        plane.getType()==Plane.Type.VERTICAL?.20f:166f/255f,
                        plane.getType()==Plane.Type.VERTICAL?.88f:0f,
                        plane.getType()==Plane.Type.VERTICAL?1f:166f/255f,.95f);
                GLES20.glEnableVertexAttribArray(overlayPositionHandle);
                GLES20.glVertexAttribPointer(overlayPositionHandle,3,GLES20.GL_FLOAT,false,0,buffer);
                GLES20.glDrawArrays(GLES20.GL_LINE_LOOP,0,count);
                GLES20.glDisableVertexAttribArray(overlayPositionHandle);
            }
        }
        if(showFeaturePoints){
            PointCloud cloud=frame.acquirePointCloud();
            try{
                FloatBuffer points=cloud.getPoints();
                int count=points.remaining()/4;
                if(count>0){
                    points.position(0);
                    GLES20.glUniform4f(overlayColorHandle,1f,.78f,.18f,.95f);
                    GLES20.glEnableVertexAttribArray(overlayPositionHandle);
                    GLES20.glVertexAttribPointer(overlayPositionHandle,3,GLES20.GL_FLOAT,false,4*4,points);
                    GLES20.glDrawArrays(GLES20.GL_POINTS,0,count);
                    GLES20.glDisableVertexAttribArray(overlayPositionHandle);
                }
            }finally{cloud.release();}
        }
        GLES20.glDisable(GLES20.GL_BLEND);
    }

    private String formatTrackingDiagnostic(com.google.ar.core.Camera camera, TrackingState state) {
        if (state != TrackingState.TRACKING) {
            String status = "AR: " + state.name();
            if (state == TrackingState.PAUSED) {
                com.google.ar.core.TrackingFailureReason reason = camera.getTrackingFailureReason();
                if (reason != null && reason != com.google.ar.core.TrackingFailureReason.NONE) {
                    status += " · " + reason.name();
                }
            }
            return status;
        }

        com.google.ar.core.Pose pose = camera.getPose();
        float[] forward = pose.rotateVector(new float[]{0f, 0f, -1f});
        float[] up = pose.rotateVector(new float[]{0f, 1f, 0f});
        float horizontal = (float)Math.hypot(forward[0], forward[2]);
        float yaw = horizontal > 0.001f
                ? (float)Math.toDegrees(Math.atan2(forward[0], -forward[2])) : Float.NaN;
        float pitch = (float)Math.toDegrees(Math.atan2(forward[1], horizontal));

        float upProjection = up[0] * forward[0] + up[1] * forward[1] + up[2] * forward[2];
        float refUpX = -forward[0] * upProjection;
        float refUpY = 1f - forward[1] * upProjection;
        float refUpZ = -forward[2] * upProjection;
        float refLength = (float)Math.sqrt(refUpX * refUpX + refUpY * refUpY + refUpZ * refUpZ);
        float roll = Float.NaN;
        if (refLength > 0.001f) {
            refUpX /= refLength; refUpY /= refLength; refUpZ /= refLength;
            float crossX = refUpY * up[2] - refUpZ * up[1];
            float crossY = refUpZ * up[0] - refUpX * up[2];
            float crossZ = refUpX * up[1] - refUpY * up[0];
            float crossAlongForward = forward[0] * crossX + forward[1] * crossY + forward[2] * crossZ;
            float dot = refUpX * up[0] + refUpY * up[1] + refUpZ * up[2];
            roll = (float)Math.toDegrees(Math.atan2(crossAlongForward, dot));
        }

        return String.format(Locale.US, "AR: TRACKING%nYaw: %s°  Pitch: %+.0f°  Roll: %s°",
                Float.isNaN(yaw) ? "—" : String.format(Locale.US, "%+.0f", yaw),
                pitch,
                Float.isNaN(roll) ? "—" : String.format(Locale.US, "%+.0f", roll));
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
        // At 30 FPS this is roughly a 3 m/s maximum pose step, not a 9 m/s allowance.
        float limit = Math.max(0.08f, 2.0f * dt + 0.04f);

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
            } else if (fromCandidate <= Math.max(0.10f, 2.5f * dt + 0.04f)) {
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
        // Do not sample or map planes while a coordinate-origin jump is being resolved.
        latestPose.set(new PoseData(stablePoseX, stablePoseZ, forwardX, forwardZ, !jumpPending));
    }

    private void updateWallPlanes(Frame frame) {
        if (!mapReady || session == null || jumpPending) return;
        long timestamp = frame.getTimestamp();
        if (timestamp - lastPlaneUpdateNs < 100_000_000L) return;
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
                points[i][0] = mapOriginX + dx * mapRightX + dz * mapRightZ;
                points[i][1] = mapOriginY + dx * mapForwardX + dz * mapForwardZ;
            }

            if(showDebugInfo){List<MergedWall> raw=new ArrayList<>(rawArWalls.get());for(int i=0;i<count;i++){int n=(i+1)%count;raw.add(new MergedWall(points[i][0],points[i][1],points[n][0],points[n][1],0));}while(raw.size()>3000)raw.remove(0);rawArWalls.set(raw);}
            for (int i = 0; i < count; i++) {
                int next = (i + 1) % count;
                WallSegment segment = new WallSegment(points[i][0], points[i][1],
                        points[next][0], points[next][1]);
                float length = (float)Math.hypot(segment.x2 - segment.x1, segment.y2 - segment.y1);
                // Ignore short polygon edges: they are usually wall thickness/end caps, not room walls.
                if (length < 0.25f) continue;
                if (!wallAngleSet && length >= 0.8f) {
                    mapWallAngle = (float)Math.atan2(segment.y2 - segment.y1, segment.x2 - segment.x1);
                    wallAngleSet = true;
                }
                if (wallAngleSet && !isOccludedWall(segment)) addOrRefineGridWall(segment);
            }
        }

        while (wallCache.size() > 1000) {
            String first = wallCache.keySet().iterator().next();
            wallCache.remove(first);
        }
        List<WallSegment> current = new ArrayList<>();
        List<MergedWall> display = new ArrayList<>();
        for (WallSegment wall : wallCache.values()) {
            // A wall must be observed repeatedly before it becomes part of the room outline.
            if (wall.support < 2) continue;
            current.add(wall);
            display.add(new MergedWall(wall.x1, wall.y1, wall.x2, wall.y2, wall.support));
        }
        appendCornerExtensions(current, display);
        trimCornerTails(display);
        removeDuplicateWalls(display);
        autoRooms.set(findAutoRooms(current));
        refreshRoomDisplay();
        wallSegments.set(current);
        mapView.postInvalidate();
    }

    // A wall blocks any wall plane behind it from the phone's current position.
    // Test several points so a partially visible wall can still be accepted.
    private boolean isOccludedWall(WallSegment candidate) {
        PoseData pose = latestPose.get();
        if (pose == null || !pose.tracking || firstAnchor == null) return false;

        float dx = pose.x - firstAnchor.x;
        float dz = pose.z - firstAnchor.z;
        double cameraX = mapOriginX + dx * mapRightX + dz * mapRightZ;
        double cameraY = mapOriginY + dx * mapForwardX + dz * mapForwardZ;
        int blocked = 0;
        for (double fraction : new double[]{0.25, 0.5, 0.75}) {
            double targetX = candidate.x1 + (candidate.x2 - candidate.x1) * fraction;
            double targetY = candidate.y1 + (candidate.y2 - candidate.y1) * fraction;
            if (isPointOccluded(cameraX, cameraY, targetX, targetY)) blocked++;
        }
        return blocked >= 2;
    }

    private boolean isPointOccluded(double px, double py, double qx, double qy) {
        double rx = qx - px, ry = qy - py;
        for (WallSegment wall : wallCache.values()) {
            double sx = wall.x2 - wall.x1, sy = wall.y2 - wall.y1;
            double denominator = rx * sy - ry * sx;
            if (Math.abs(denominator) < 1e-8) continue;
            double ax = wall.x1 - px, ay = wall.y1 - py;
            double t = (ax * sy - ay * sx) / denominator;
            double u = (ax * ry - ay * rx) / denominator;
            if (t > 0.02 && t < 0.98 && u >= -0.02 && u <= 1.02) return true;
        }
        return false;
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
                double cornerX = ux * atA + vx * offsetA;
                double cornerY = uy * atA + vy * offsetA;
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

    // Remove short overhangs where a perpendicular wall clearly forms the corner.
    // Only trim when the crossing wall ends at the intersection and both walls are supported.
    private void trimCornerTails(List<MergedWall> display) {
        final double limit = cornerExtension;
        final double ux = Math.cos(mapWallAngle);
        final double uy = Math.sin(mapWallAngle);
        final double vx = -uy;
        final double vy = ux;

        for (int i = 0; i < display.size(); i++) {
            MergedWall first = display.get(i);
            if (first.support < 2) continue;
            for (int j = i + 1; j < display.size(); j++) {
                MergedWall second = display.get(j);
                if (second.support < 2) continue;

                double firstDx = first.x2 - first.x1;
                double firstDy = first.y2 - first.y1;
                double secondDx = second.x2 - second.x1;
                double secondDy = second.y2 - second.y1;
                int firstAxis = Math.abs(firstDx * ux + firstDy * uy)
                        >= Math.abs(firstDx * vx + firstDy * vy) ? 0 : 1;
                int secondAxis = Math.abs(secondDx * ux + secondDy * uy)
                        >= Math.abs(secondDx * vx + secondDy * vy) ? 0 : 1;
                if (firstAxis == secondAxis) continue;

                MergedWall a = firstAxis == 0 ? first : second;
                MergedWall b = firstAxis == 1 ? first : second;
                int aIndex = firstAxis == 0 ? i : j;
                int bIndex = firstAxis == 1 ? i : j;

                double offsetA = ((-uy) * a.x1 + ux * a.y1
                        + (-uy) * a.x2 + ux * a.y2) * 0.5;
                double offsetB = (-ux * b.x1 - uy * b.y1
                        - ux * b.x2 - uy * b.y2) * 0.5;
                double a1 = a.x1 * ux + a.y1 * uy;
                double a2 = a.x2 * ux + a.y2 * uy;
                double b1 = b.x1 * vx + b.y1 * vy;
                double b2 = b.x2 * vx + b.y2 * vy;
                double aLo = Math.min(a1, a2), aHi = Math.max(a1, a2);
                double bLo = Math.min(b1, b2), bHi = Math.max(b1, b2);
                double atA = -offsetB;
                double atB = offsetA;
                double distanceA = Math.min(Math.abs(atA - aLo), Math.abs(atA - aHi));
                double distanceB = Math.min(Math.abs(atB - bLo), Math.abs(atB - bHi));

                // A ends at the corner; shorten B if it continues a little past it.
                if (distanceA <= 0.20 && atB > bLo && atB < bHi
                        && Math.min(atB - bLo, bHi - atB) <= limit) {
                    double newLo = atB - bLo <= bHi - atB ? atB : bLo;
                    double newHi = atB - bLo <= bHi - atB ? bHi : atB;
                    display.set(bIndex, new MergedWall(
                            (float)(vx * newLo - ux * offsetB),
                            (float)(vy * newLo - uy * offsetB),
                            (float)(vx * newHi - ux * offsetB),
                            (float)(vy * newHi - uy * offsetB), b.support));
                }
                // B ends at the corner; shorten A if it continues a little past it.
                if (distanceB <= 0.20 && atA > aLo && atA < aHi
                        && Math.min(atA - aLo, aHi - atA) <= limit) {
                    double newLo = atA - aLo <= aHi - atA ? atA : aLo;
                    double newHi = atA - aLo <= aHi - atA ? aHi : atA;
                    display.set(aIndex, new MergedWall(
                            (float)(ux * newLo - uy * offsetA),
                            (float)(uy * newLo + ux * offsetA),
                            (float)(ux * newHi - uy * offsetA),
                            (float)(uy * newHi + ux * offsetA), a.support));
                }
            }
        }
    }

    private void addCornerPiece(List<MergedWall> display, List<WallSegment> walls,
                                double from, double to, double ux, double uy,
                                double nx, double ny, double offset) {
        // Do not synthesize short closures: they create impossible sub-metre rooms.
        double length = Math.abs(to - from);
        if (length < 1.0) return;
        float x1 = (float)(ux * from + nx * offset);
        float y1 = (float)(uy * from + ny * offset);
        float x2 = (float)(ux * to + nx * offset);
        float y2 = (float)(uy * to + ny * offset);

        // A closure is also rejected if it would create a corridor/room narrower than 1 m.
        double cx = (x2 - x1) / length, cy = (y2 - y1) / length;
        for (WallSegment existing : walls) {
            double ex = existing.x2 - existing.x1, ey = existing.y2 - existing.y1;
            double existingLength = Math.hypot(ex, ey);
            if (existingLength < 0.5) continue;
            double parallel = Math.abs(cx * ey / existingLength - cy * ex / existingLength);
            if (parallel > 0.08) continue;
            double separation = Math.abs(cx * (existing.y1 - y1) - cy * (existing.x1 - x1));
            if (separation >= 1.0) continue;
            double p1 = (existing.x1 - x1) * cx + (existing.y1 - y1) * cy;
            double p2 = (existing.x2 - x1) * cx + (existing.y2 - y1) * cy;
            double overlap = Math.min(length, Math.max(p1, p2)) - Math.max(0.0, Math.min(p1, p2));
            if (overlap > 0.20) return;
        }
        display.add(new MergedWall(x1, y1, x2, y2, 0));
        walls.add(new WallSegment(x1, y1, x2, y2));
    }

    // Collapse nearly coincident collinear fragments before rendering.
    private void removeDuplicateWalls(List<MergedWall> walls) {
        for (int i = 0; i < walls.size(); i++) {
            MergedWall a = walls.get(i);
            double adx = a.x2 - a.x1, ady = a.y2 - a.y1;
            double alen = Math.hypot(adx, ady);
            if (alen < 0.05) { walls.remove(i--); continue; }
            double ux = adx / alen, uy = ady / alen;
            for (int j = i + 1; j < walls.size(); j++) {
                MergedWall b = walls.get(j);
                double bdx = b.x2 - b.x1, bdy = b.y2 - b.y1;
                double blen = Math.hypot(bdx, bdy);
                if (blen < 0.05) { walls.remove(j--); continue; }
                double cross = ux * bdy / blen - uy * bdx / blen;
                if (Math.abs(cross) > 0.08) continue;
                double offset = Math.abs(ux * (b.y1 - a.y1) - uy * (b.x1 - a.x1));
                if (offset > 0.22) continue;
                double b1 = (b.x1 - a.x1) * ux + (b.y1 - a.y1) * uy;
                double b2 = (b.x2 - a.x1) * ux + (b.y2 - a.y1) * uy;
                double lo = Math.min(b1, b2), hi = Math.max(b1, b2);
                if (Math.min(alen, hi) - Math.max(0.0, lo) < 0.20) continue;
                double start = Math.min(0.0, lo), end = Math.max(alen, hi);
                int support = Math.max(a.support, b.support);
                a = new MergedWall((float)(a.x1 + ux * start), (float)(a.y1 + uy * start),
                        (float)(a.x1 + ux * end), (float)(a.y1 + uy * end), support);
                walls.set(i, a);
                walls.remove(j--);
                adx = a.x2 - a.x1; ady = a.y2 - a.y1;
                alen = Math.hypot(adx, ady);
                ux = adx / alen; uy = ady / alen;
            }
        }
    }

    // A measured route crossing a detected wall is evidence of a doorway.
    // Remove a 0.6 m opening centred on each crossing.
    private void applyDoorOpenings(List<MergedWall> walls, List<Sample> route) {
        if (route.size() < 2 || walls.isEmpty()) return;
        List<MergedWall> result = new ArrayList<>();
        for (MergedWall wall : walls) {
            double wx = wall.x2 - wall.x1, wy = wall.y2 - wall.y1;
            double length = Math.hypot(wx, wy);
            if (length < 0.65) { result.add(wall); continue; }
            List<Float> crossings = new ArrayList<>();
            for (int i = 1; i < route.size(); i++) {
                Sample p = route.get(i - 1), q = route.get(i);
                if (p.passIndex != q.passIndex) continue;
                double rx = q.x - p.x, ry = q.y - p.y;
                double denominator = rx * wy - ry * wx;
                if (Math.abs(denominator) < 1e-7) continue;
                double ax = wall.x1 - p.x, ay = wall.y1 - p.y;
                double t = (ax * wy - ay * wx) / denominator;
                double u = (ax * ry - ay * rx) / denominator;
                if (t >= 0.0 && t <= 1.0 && u >= 0.03 && u <= 0.97
                        && Math.hypot(rx, ry) >= 0.08) {
                    crossings.add((float)(u * length));
                }
            }
            if (crossings.isEmpty()) { result.add(wall); continue; }
            crossings.sort(Float::compare);
            List<Float> centres = new ArrayList<>();
            float sum = crossings.get(0);
            int count = 1;
            float previous = crossings.get(0);
            for (int i = 1; i < crossings.size(); i++) {
                float value = crossings.get(i);
                if (value - previous <= 0.60f) {
                    sum += value;
                    count++;
                } else {
                    centres.add(sum / count);
                    sum = value;
                    count = 1;
                }
                previous = value;
            }
            centres.add(sum / count);

            float cursor = 0f;
            for (float centre : centres) {
                float gapStart = Math.max(0f, centre - 0.30f);
                float gapEnd = Math.min((float)length, centre + 0.30f);
                if (gapStart - cursor >= 0.12f) {
                    result.add(new MergedWall(
                            (float)(wall.x1 + wx * cursor / length),
                            (float)(wall.y1 + wy * cursor / length),
                            (float)(wall.x1 + wx * gapStart / length),
                            (float)(wall.y1 + wy * gapStart / length), wall.support));
                }
                cursor = Math.max(cursor, gapEnd);
            }
            if (length - cursor >= 0.12f) {
                result.add(new MergedWall(
                        (float)(wall.x1 + wx * cursor / length),
                        (float)(wall.y1 + wy * cursor / length),
                        wall.x2, wall.y2, wall.support));
            }
        }
        walls.clear();
        walls.addAll(result);
    }

    private static class Doorway { final int edge; final float position,width; Doorway(int e,float p,float w){edge=e;position=p;width=w;} }
    private static class RoomLine { final double offset; final List<double[]> intervals=new ArrayList<>(); RoomLine(double o){offset=o;} }
    private static class Room { final float[] x,y; final List<Doorway> doors=new ArrayList<>(); boolean locked; Room(float[] x,float[] y){this.x=x;this.y=y;} List<Doorway> doorsForEdge(int e){List<Doorway> r=new ArrayList<>();for(Doorway d:doors)if(d.edge==e)r.add(d);return r;} }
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
        if (length < 0.25) return;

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
            if (offsetError >= 1.0) continue;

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
            // A second line within one metre is physically implausible in this room model.
            // Keep disconnected fragments on the nearest already established wall line.
            double snappedOffset = offset;
            double nearestParallelError = 1.0;
            for (WallSegment old : wallCache.values()) {
                if (old.axis != axis) continue;
                double oldOffset = (old.x1 * nx + old.y1 * ny
                        + old.x2 * nx + old.y2 * ny) * 0.5;
                double error = Math.abs(offset - oldOffset);
                if (error < nearestParallelError) {
                    nearestParallelError = error;
                    snappedOffset = oldOffset;
                }
            }
            WallSegment snapped = new WallSegment(
                    (float)(ux * lo + nx * snappedOffset), (float)(uy * lo + ny * snappedOffset),
                    (float)(ux * hi + nx * snappedOffset), (float)(uy * hi + ny * snappedOffset));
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
    private static class CornerMark {
        final float x, y, forwardX, forwardY;
        CornerMark(float x, float y, float forwardX, float forwardY) {
            this.x = x; this.y = y; this.forwardX = forwardX; this.forwardY = forwardY;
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
        private float lastX, lastY, downX, downY;
        private boolean dragging, touchMoved;
        private float lastScale = 1f, lastCenterX, lastCenterY, lastDrawAngle;
        private float userRotation;
        private boolean followTrajectory;
        private float lastGestureAngle, lastGestureMidX, lastGestureMidY;
        private int selectedSampleIndex = -1;
        private List<Sample> lastDrawSamples = new ArrayList<>();
        private List<Room> lastDrawRooms = new ArrayList<>();
        private JSONObject historyItem;

        void showHistory(JSONObject item) {
            historyItem = item;
            selectedSampleIndex = -1;
            userZoom = 1f;
            panX = panY = 0f;
            invalidate();
        }

        void clearHistory() {
            historyItem = null;
            selectedSampleIndex = -1;
            userZoom = 1f;
            panX = panY = 0f;
            invalidate();
        }

        void clearSelection() {
            selectedSampleIndex = -1;
            invalidate();
        }

        MapView(Context context) {
            super(context);
            setBackgroundColor(0xff101f26);
            followTrajectory = preferences.getBoolean("follow_trajectory", false);
            showDetectedPlanes = preferences.getBoolean("show_ar_planes", false);
            showFeaturePoints = preferences.getBoolean("show_ar_points", false);
            setContentDescription("Карта измерений. Кнопка в левом верхнем углу включает следование за траекторией.");
            scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector detector) {
                    userZoom = Math.max(0.5f, Math.min(24f, userZoom * detector.getScaleFactor()));
                    invalidate();
                    return true;
                }
            });
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            scaleDetector.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = lastX = event.getX();
                    downY = lastY = event.getY();
                    dragging = true;
                    touchMoved = false;
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    touchMoved = true;
                    if (event.getPointerCount() >= 2) {
                        lastGestureAngle = pointerAngle(event);
                        lastGestureMidX = (event.getX(0) + event.getX(1)) * .5f;
                        lastGestureMidY = (event.getY(0) + event.getY(1)) * .5f;
                    }
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (event.getPointerCount() > 1) {
                        touchMoved = true;
                        float angle = pointerAngle(event);
                        float delta = normalizeAngle(angle - lastGestureAngle);
                        float midX = (event.getX(0) + event.getX(1)) * .5f;
                        float midY = (event.getY(0) + event.getY(1)) * .5f;
                        if (!followTrajectory) {
                            userRotation -= delta;
                            panX += midX - lastGestureMidX;
                            panY += midY - lastGestureMidY;
                        }
                        lastGestureAngle = angle;
                        lastGestureMidX = midX;
                        lastGestureMidY = midY;
                        invalidate();
                    } else if (dragging && !scaleDetector.isInProgress()) {
                        float moveX = event.getX(), moveY = event.getY();
                        if (Math.hypot(moveX - downX, moveY - downY)
                                > android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                            touchMoved = true;
                        }
                        if (touchMoved && !followTrajectory) {
                            panX += moveX - lastX;
                            panY += moveY - lastY;
                            invalidate();
                        }
                        lastX = moveX; lastY = moveY;
                    }
                    return true;
                case MotionEvent.ACTION_POINTER_UP:
                    if (event.getPointerCount() > 1) {
                        int remaining = event.getActionIndex() == 0 ? 1 : 0;
                        lastX = downX = event.getX(remaining);
                        lastY = downY = event.getY(remaining);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (dragging && !touchMoved && !scaleDetector.isInProgress()) {
                        if (historyItem == null && event.getX() <= dp(58) && event.getY() <= dp(58)) {
                            followTrajectory = !followTrajectory;
                            preferences.edit().putBoolean("follow_trajectory", followTrajectory).apply();
                            if (followTrajectory) { panX = panY = 0f; userRotation = 0f; }
                            invalidate();
                        } else if(historyItem==null&&event.getX()<=dp(58)&&event.getY()>dp(55)&&event.getY()<=dp(104)) {
                            showDetectedPlanes=!showDetectedPlanes;
                            preferences.edit().putBoolean("show_ar_planes",showDetectedPlanes).apply();
                            invalidate();
                        } else if(historyItem==null&&event.getX()<=dp(58)&&event.getY()>dp(105)&&event.getY()<=dp(154)) {
                            showFeaturePoints=!showFeaturePoints;
                            preferences.edit().putBoolean("show_ar_points",showFeaturePoints).apply();
                            invalidate();
                        } else {
                            selectAt(event.getX(), event.getY());
                        }
                    }
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    touchMoved = true;
                    return true;
            }
            return true;
        }

        private float pointerAngle(MotionEvent event) {
            return (float)Math.atan2(event.getY(1) - event.getY(0), event.getX(1) - event.getX(0));
        }

        private float normalizeAngle(float angle) {
            while (angle > Math.PI) angle -= (float)(2.0 * Math.PI);
            while (angle < -Math.PI) angle += (float)(2.0 * Math.PI);
            return angle;
        }

        private void selectAt(float screenX,float screenY){
            if(lastScale<=0f||historyItem!=null)return;
            float dx=screenX-(getWidth()*.5f+panX),dy=screenY-(getHeight()*.5f+panY),cos=(float)Math.cos(lastDrawAngle),sin=(float)Math.sin(lastDrawAngle);
            float wx=lastCenterX+(cos*dx-sin*dy)/lastScale,wy=lastCenterY+(sin*dx+cos*dy)/lastScale;
            Room hit=null;for(Room room:lastDrawRooms)if(pointInRoom(wx,wy,room)){hit=room;break;}
            if(hit!=null){showRoomActions(hit);return;}
            int sampleIndex=findSampleAt(screenX,screenY);
            if(passActive&&sampleIndex==0){
                Sample first=lastDrawSamples.get(0);
                reanchorAtMapPoint(first.x,first.y);
                return;
            }
            selectSampleAt(screenX,screenY);
        }
        private boolean pointInRoom(float x,float y,Room room){boolean inside=false;for(int i=0,j=3;i<4;j=i++){float xi=room.x[i],yi=room.y[i],xj=room.x[j],yj=room.y[j];if(((yi>y)!=(yj>y))&&(x<(xj-xi)*(y-yi)/(yj-yi+1e-9f)+xi))inside=!inside;}if(inside)return true;float tolerance=dp(18)/Math.max(1f,lastScale);for(int i=0;i<4;i++){float ax=room.x[i],ay=room.y[i],bx=room.x[(i+1)%4],by=room.y[(i+1)%4],vx=bx-ax,vy=by-ay,t=Math.max(0,Math.min(1,((x-ax)*vx+(y-ay)*vy)/(vx*vx+vy*vy+1e-9f)));if(Math.hypot(x-(ax+t*vx),y-(ay+t*vy))<=tolerance)return true;}return false;}

        private int findSampleAt(float screenX,float screenY) {
            if(lastScale<=0f||lastDrawSamples.isEmpty())return -1;
            float dx=screenX-(getWidth()*.5f+panX),dy=screenY-(getHeight()*.5f+panY);
            float cos=(float)Math.cos(lastDrawAngle),sin=(float)Math.sin(lastDrawAngle);
            float worldX=lastCenterX+(cos*dx-sin*dy)/lastScale;
            float worldY=lastCenterY+(sin*dx+cos*dy)/lastScale;
            float bestDistance=dp(18)/lastScale;
            int bestIndex=-1;
            for(int i=0;i<lastDrawSamples.size();i++){
                Sample point=lastDrawSamples.get(i);
                float distance=(float)Math.hypot(point.x-worldX,point.y-worldY);
                if(distance<=bestDistance){bestDistance=distance;bestIndex=i;}
            }
            return bestIndex;
        }

        private void selectSampleAt(float screenX, float screenY) {
            if (lastScale <= 0f || lastDrawSamples.isEmpty()) return;
            int bestIndex=findSampleAt(screenX,screenY);
            selectedSampleIndex = bestIndex;
            if (bestIndex >= 0) {
                Sample selected = lastDrawSamples.get(bestIndex);
                Toast.makeText(MainActivity.this,
                        String.format(Locale.US, "RSSI: %d dBm", selected.rssi),
                        Toast.LENGTH_SHORT).show();
            }
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            boolean historyMode = historyItem != null;
            List<Sample> drawSamples = new ArrayList<>();
            List<MergedWall> drawWalls = new ArrayList<>();
            List<Room> drawRooms = new ArrayList<>();
            List<MergedWall> debugWalls = new ArrayList<>();
            float drawAngle = mapWallAngle;
            if (historyMode) {
                JSONArray points = historyItem.optJSONArray("samples");
                if (points != null) for (int i = 0; i < points.length(); i++) {
                    JSONObject o = points.optJSONObject(i);
                    if (o != null) drawSamples.add(new Sample(
                            (float)o.optDouble("x"), (float)o.optDouble("y"),
                            o.optInt("rssi"), o.optLong("time"), o.optInt("pass")));
                }
                JSONArray savedWalls = historyItem.optJSONArray("walls");
                if (savedWalls != null) for (int i = 0; i < savedWalls.length(); i++) {
                    JSONObject o = savedWalls.optJSONObject(i);
                    if (o != null) drawWalls.add(new MergedWall(
                            (float)o.optDouble("x1"), (float)o.optDouble("y1"),
                            (float)o.optDouble("x2"), (float)o.optDouble("y2"),
                            o.optInt("support")));
                }
                JSONArray savedRooms=historyItem.optJSONArray("rooms");
                if(savedRooms!=null)for(int i=0;i<savedRooms.length();i++){
                    JSONObject o=savedRooms.optJSONObject(i);if(o==null)continue;
                    JSONArray xs=o.optJSONArray("x"),ys=o.optJSONArray("y"),doors=o.optJSONArray("doors");
                    if(xs==null||ys==null||xs.length()!=4||ys.length()!=4)continue;
                    float[] rx=new float[4],ry=new float[4];for(int k=0;k<4;k++){rx[k]=(float)xs.optDouble(k);ry[k]=(float)ys.optDouble(k);}
                    Room room=new Room(rx,ry);
                    if(doors!=null)for(int k=0;k<doors.length();k++){JSONObject d=doors.optJSONObject(k);if(d!=null){int edge=d.optInt("edge",-1);if(edge>=0&&edge<4)room.doors.add(new Doorway(edge,(float)d.optDouble("position"),(float)d.optDouble("width",ROOM_DOOR_WIDTH)));}}
                    drawRooms.add(room);
                }
                drawAngle = (float)historyItem.optDouble("wallAngle");
            } else {
                drawSamples.addAll(samples);
                drawRooms.addAll(autoRooms.get()); synchronized(manualRooms){drawRooms.addAll(manualRooms);}
                if(showDebugInfo)debugWalls.addAll(rawArWalls.get());
            }
            boolean showHint = !historyMode && initialHintVisible;

            float minX = -5f, maxX = 5f, minY = -5f, maxY = 5f;
            for (Sample p : drawSamples) {
                minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
                minY = Math.min(minY, p.y); maxY = Math.max(maxY, p.y);
            }
            for (Room room : drawRooms) for (int i = 0; i < 4; i++) {
                minX = Math.min(minX, room.x[i]); maxX = Math.max(maxX, room.x[i]);
                minY = Math.min(minY, room.y[i]); maxY = Math.max(maxY, room.y[i]);
            }
            for(Room room:drawRooms)for(int i=0;i<4;i++){minX=Math.min(minX,room.x[i]);maxX=Math.max(maxX,room.x[i]);minY=Math.min(minY,room.y[i]);maxY=Math.max(maxY,room.y[i]);}
            for(Room room:drawRooms)for(int i=0;i<4;i++){minX=Math.min(minX,room.x[i]);maxX=Math.max(maxX,room.x[i]);minY=Math.min(minY,room.y[i]);maxY=Math.max(maxY,room.y[i]);}
            for (MergedWall wall : drawWalls) {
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
            if (!historyMode && followTrajectory && !drawSamples.isEmpty()) {
                Sample latest = drawSamples.get(drawSamples.size() - 1);
                centerX = latest.x;
                centerY = latest.y;
                float headingX = 0f, headingY = 0f;
                for (int i = drawSamples.size() - 2; i >= 0; i--) {
                    Sample previous = drawSamples.get(i);
                    if (previous.passIndex != latest.passIndex) break;
                    float dx = latest.x - previous.x, dy = latest.y - previous.y;
                    if (Math.hypot(dx, dy) >= .15f) { headingX = dx; headingY = dy; break; }
                }
                if (Math.hypot(headingX, headingY) < .01f) {
                    PoseData pose = latestPose.get();
                    if (pose != null && firstAnchor != null) {
                        headingX = pose.forwardX * mapRightX + pose.forwardZ * mapRightZ;
                        headingY = pose.forwardX * mapForwardX + pose.forwardZ * mapForwardZ;
                    }
                }
                if (Math.hypot(headingX, headingY) >= .01f)
                    drawAngle = (float)Math.atan2(headingY, headingX) + (float)(Math.PI * .5);
                panX = panY = 0f;
            } else {
                drawAngle += userRotation;
            }
            lastScale = scale;
            lastCenterX = centerX;
            lastCenterY = centerY;
            lastDrawAngle = drawAngle;
            lastDrawSamples = drawSamples;
            lastDrawRooms = drawRooms;

            canvas.save();
            canvas.translate(w * 0.5f + panX, h * 0.5f + panY);
            canvas.rotate((float)-Math.toDegrees(drawAngle));
            canvas.scale(scale, scale);
            canvas.translate(-centerX, -centerY);

            if (passActive && !historyMode) {
                paint.setColor(0xff29414a);
                paint.setStrokeWidth(dp(1) / scale);
                canvas.drawLine(-100f, 0f, 100f, 0f, paint);
                canvas.drawLine(0f, -100f, 0f, 100f, paint);
            }

            paint.setStrokeCap(Paint.Cap.SQUARE);
            paint.setColor(0xffb8e6c4);paint.setStrokeWidth(.18f);
            if(historyMode){for(MergedWall wall:drawWalls){paint.setColor(wall.support==0?0xffb8e6c4:0xff78939d);canvas.drawLine(wall.x1,wall.y1,wall.x2,wall.y2,paint);}}
            else{
                if(showDebugInfo){paint.setColor(0xff87939a);paint.setStrokeWidth(.035f);paint.setStyle(Paint.Style.STROKE);paint.setPathEffect(new android.graphics.DashPathEffect(new float[]{.12f,.10f},0));for(MergedWall debugWall:debugWalls)canvas.drawLine(debugWall.x1,debugWall.y1,debugWall.x2,debugWall.y2,paint);paint.setPathEffect(null);paint.setStyle(Paint.Style.FILL);}
                for(Room room:drawRooms)for(int e=0;e<4;e++){float ax=room.x[e],ay=room.y[e],dx=room.x[(e+1)%4]-ax,dy=room.y[(e+1)%4]-ay,len=(float)Math.hypot(dx,dy),cursor=0;List<Doorway> doors=room.doorsForEdge(e);doors.sort((p,q)->Float.compare(p.position,q.position));paint.setColor(0xffb8e6c4);paint.setStrokeWidth(.18f);for(Doorway d:doors){float lo=Math.max(cursor,d.position-d.width/2),hi=Math.min(len,d.position+d.width/2);if(lo>cursor+.08f)canvas.drawLine(ax+dx*cursor/len,ay+dy*cursor/len,ax+dx*lo/len,ay+dy*lo/len,paint);cursor=Math.max(cursor,hi);}if(len>cursor+.08f)canvas.drawLine(ax+dx*cursor/len,ay+dy*cursor/len,ax+dx,ay+dy,paint);}
            }
            // Door jambs make the 0.6 m opening visible in both live maps and history.
            paint.setColor(0xffb8e6c4);paint.setStrokeWidth(.10f);
            for(Room room:drawRooms)for(Doorway d:room.doors){
                int e=d.edge;float ax=room.x[e],ay=room.y[e],dx=room.x[(e+1)%4]-ax,dy=room.y[(e+1)%4]-ay,len=(float)Math.hypot(dx,dy);
                if(len<.01f)continue;float ux=dx/len,uy=dy/len,ix=-uy,iy=ux;
                float cx=(room.x[0]+room.x[1]+room.x[2]+room.x[3])*.25f,cy=(room.y[0]+room.y[1]+room.y[2]+room.y[3])*.25f;
                float midx=ax+ux*d.position,midy=ay+uy*d.position;
                if((cx-midx)*ix+(cy-midy)*iy<0){ix=-ix;iy=-iy;}
                float half=Math.min(d.width*.5f,len*.5f),l1=Math.max(0,d.position-half),l2=Math.min(len,d.position+half);
                canvas.drawLine(ax+ux*l1,ay+uy*l1,ax+ux*l1+ix*.12f,ay+uy*l1+iy*.12f,paint);
                canvas.drawLine(ax+ux*l2,ay+uy*l2,ax+ux*l2+ix*.12f,ay+uy*l2+iy*.12f,paint);
            }

            Sample previous = null;
            for (int i = 0; i < drawSamples.size(); i++) {
                Sample p = drawSamples.get(i);
                if (previous != null && previous.passIndex == p.passIndex) {
                    paint.setColor(0xff78939d);
                    paint.setStrokeWidth(dp(2) / scale);
                    canvas.drawLine(previous.x, previous.y, p.x, p.y, paint);
                }
                paint.setColor(p.rssi >= -55 ? 0xff21c77a : p.rssi >= -67 ? 0xffffc247 : 0xfff05b55);
                if(i==0){
                    float halfSize=dp(6)/(float)scale;
                    canvas.drawRect(p.x-halfSize,p.y-halfSize,p.x+halfSize,p.y+halfSize,paint);
                }else{
                    canvas.drawCircle(p.x,p.y,dp(3)/(float)scale,paint);
                }
                if (i == selectedSampleIndex) {
                    paint.setColor(Color.WHITE);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(dp(2) / scale);
                    canvas.drawCircle(p.x, p.y, dp(8) / scale, paint);
                    paint.setStyle(Paint.Style.FILL);
                }
                previous = p;
            }

            if (passActive && !historyMode) {
            }
            if(passActive&&!historyMode){paint.setColor(Color.WHITE);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2)/scale);canvas.drawCircle(mapOriginX,mapOriginY,dp(7)/scale,paint);paint.setStyle(Paint.Style.FILL);paint.setTextSize(dp(10)/scale);canvas.drawText("AP",mapOriginX+dp(9)/scale,mapOriginY-dp(7)/scale,paint);}
            if(passActive&&!pendingRoomCorners.isEmpty()&&!historyMode){paint.setColor(0xffffc247);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2)/scale);for(CornerMark c:pendingRoomCorners)canvas.drawCircle(c.x,c.y,dp(9)/scale,paint);paint.setStyle(Paint.Style.FILL);}
            if(passActive && pendingRoomCorners.size() == 2 && !historyMode) drawPendingRoomDraft(canvas, scale);
            canvas.restore();
            if (!historyMode) {
                drawFollowButton(canvas, w, h);
                drawOverlayToggle(canvas,dp(30),dp(80),showDetectedPlanes,true);
                drawOverlayToggle(canvas,dp(30),dp(130),showFeaturePoints,false);
            }
            if(showHint){String[] lines={"Включите освещение.","Встаньте у точки доступа.","Нажмите СТАРТ.","Телефон держите вертикально.","Двигайтесь медленно.","Телефон поворачивайте плавно."};paint.setColor(0xeef0f4f5);paint.setTextSize(dp(18));paint.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));paint.setTextAlign(Paint.Align.CENTER);float lineHeight=dp(25);float y=h*.5f-(lines.length-1)*lineHeight*.5f;for(String line:lines){canvas.drawText(line,w*.5f,y,paint);y+=lineHeight;}paint.setTextAlign(Paint.Align.LEFT);paint.setTypeface(Typeface.DEFAULT);}
        }

        private void drawPendingRoomDraft(Canvas canvas, float scale) {
            PoseData pose = latestPose.get();
            if (pose == null || !pose.tracking || firstAnchor == null) return;
            CornerMark p1 = pendingRoomCorners.get(0), p2 = pendingRoomCorners.get(1);
            float dx = pose.x - firstAnchor.x, dz = pose.z - firstAnchor.z;
            float px = mapOriginX + dx * mapRightX + dz * mapRightZ;
            float py = mapOriginY + dx * mapForwardX + dz * mapForwardZ;
            float rawAx = p2.x - p1.x, rawAy = p2.y - p1.y;
            float length = (float)Math.hypot(rawAx, rawAy);
            if (length < 1f) return;
            float angle = snapRoomAxisAngle((float)Math.atan2(rawAy, rawAx));
            float ux = (float)Math.cos(angle), uy = (float)Math.sin(angle);
            float p2x = p1.x + ux * length, p2y = p1.y + uy * length;
            float vx = -uy, vy = ux;
            float bx = px - p2x, by = py - p2y;
            float side = bx * vx + by * vy;
            if (Math.abs(side) < .35f) return;
            if (side < 0f) { vx = -vx; vy = -vy; }
            float p3x = p2x + vx * Math.abs(side), p3y = p2y + vy * Math.abs(side);
            float p4x = p1.x + vx * Math.abs(side), p4y = p1.y + vy * Math.abs(side);
            paint.setColor(0xff63d8ff);
            paint.setStyle(Paint.Style.FILL);
            float radius = dp(2) / scale;
            drawDottedLine(canvas, p1.x, p1.y, p2x, p2y, scale, radius);
            drawDottedLine(canvas, p2x, p2y, p3x, p3y, scale, radius);
            drawDottedLine(canvas, p3x, p3y, p4x, p4y, scale, radius);
            drawDottedLine(canvas, p4x, p4y, p1.x, p1.y, scale, radius);
        }

        private void drawDottedLine(Canvas canvas, float x1, float y1, float x2, float y2,
                                    float scale, float radius) {
            float dx = x2 - x1, dy = y2 - y1;
            float length = (float)Math.hypot(dx, dy);
            float spacing = dp(7) / scale;
            int steps = Math.max(1, (int)Math.ceil(length / Math.max(spacing, 0.001f)));
            for (int i = 0; i <= steps; i++) {
                float t = (float)i / steps;
                canvas.drawCircle(x1 + dx * t, y1 + dy * t, radius, paint);
            }
        }

        private void drawOverlayToggle(Canvas canvas,float cx,float cy,boolean enabled,boolean planes) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(enabled?0xffb8e6c4:0xe629414a);
            canvas.drawCircle(cx,cy,dp(21),paint);
            paint.setColor(enabled?0xff10252b:Color.WHITE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            if(planes){
                android.graphics.Path path=new android.graphics.Path();
                path.moveTo(cx-dp(11),cy-dp(6));path.lineTo(cx+dp(3),cy-dp(12));
                path.lineTo(cx+dp(12),cy-dp(6));path.lineTo(cx-dp(2),cy);
                path.close();canvas.drawPath(path,paint);
                path.reset();path.moveTo(cx-dp(11),cy+dp(1));path.lineTo(cx+dp(3),cy+dp(7));
                path.lineTo(cx+dp(12),cy+dp(1));canvas.drawPath(path,paint);
                canvas.drawLine(cx-dp(11),cy-dp(6),cx-dp(11),cy+dp(1),paint);
                canvas.drawLine(cx+dp(3),cy-dp(12),cx+dp(3),cy+dp(7),paint);
                canvas.drawLine(cx+dp(12),cy-dp(6),cx+dp(12),cy+dp(1),paint);
            }else{
                for(int row=-1;row<=1;row++)for(int col=-1;col<=1;col++){
                    canvas.drawCircle(cx+col*dp(7),cy+row*dp(7),dp(2),paint);
                }
            }
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawFollowButton(Canvas canvas, float width, float height) {
            float cx = dp(30), cy = dp(30), radius = dp(21);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(followTrajectory ? 0xffb8e6c4 : 0xe629414a);
            canvas.drawCircle(cx, cy, radius, paint);
            paint.setColor(followTrajectory ? 0xff10252b : Color.WHITE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            canvas.drawCircle(cx, cy, dp(13), paint);
            paint.setStyle(Paint.Style.FILL);
            android.graphics.Path arrow = new android.graphics.Path();
            arrow.moveTo(cx, cy - dp(13));
            arrow.lineTo(cx - dp(6), cy + dp(7));
            arrow.lineTo(cx, cy + dp(3));
            arrow.lineTo(cx + dp(6), cy + dp(7));
            arrow.close();
            canvas.drawPath(arrow, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }
}