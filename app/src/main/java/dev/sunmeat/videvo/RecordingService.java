package dev.sunmeat.videvo;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.provider.MediaStore;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.Preview;
import android.util.Range;
import androidx.camera.core.Camera;
import androidx.camera.core.DynamicRange;
import androidx.camera.core.ZoomState;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.*;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LifecycleService;
import com.google.common.util.concurrent.ListenableFuture;

public final class RecordingService extends LifecycleService {
    static final String START = "dev.sunmeat.videvo.START", STOP = "dev.sunmeat.videvo.STOP";
    static volatile boolean active = false;
    static volatile int audioLevel = 0;
    static volatile long bytes = 0;
    static volatile boolean audioSilenced = false;
    private static Preview.SurfaceProvider screen;
    private static RecordingService current;
    private Preview preview;
    private Camera camera;
    static volatile String format = "SDR";
    static Camera recordingCamera() { return current == null ? null : current.camera; }
    static void showPreview(Preview.SurfaceProvider surface) {
        screen = surface;
        if (current != null && current.preview != null) current.preview.setSurfaceProvider(surface);
    }
    static volatile String status = "Ready";
    private static final String CHANNEL = "recording";
    private static final int NOTIFICATION = 100;
    private ProcessCameraProvider provider;
    private Recording recording;
    private boolean stopping;
    private boolean destroyed;

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        super.onStartCommand(intent, flags, id);
        if (intent == null) { stopSelf(); return START_NOT_STICKY; }
        if (STOP.equals(intent.getAction())) {
            if (active && !stopping) {
                stopping = true;
                status = "Saving…";
                if (recording != null) recording.stop(); else finish("Recording cancelled");
            } else if (!active) stopSelf();
            return START_NOT_STICKY;
        }
        if (!START.equals(intent.getAction()) || active) return START_NOT_STICKY;
        active = true;
        current = this;
        audioLevel = 0;
        bytes = 0;
        audioSilenced = false;
        stopping = false;
        status = "Starting camera…";
        try {
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Video recording", NotificationManager.IMPORTANCE_LOW));
            startForeground(NOTIFICATION, notification("Starting camera…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            startCamera(intent.getBooleanExtra("front", false), intent.getIntExtra("rotation", 0), intent.getIntExtra("quality", 0), intent.getIntExtra("fps", 0), intent.getBooleanExtra("stabilize", true), intent.getBooleanExtra("hdr", false), intent.getFloatExtra("zoom", 1f), intent.getIntExtra("ev", 0), intent.getBooleanExtra("torch", false));
        } catch (Exception e) { finish("Start failed: " + e.getMessage()); }
        return START_NOT_STICKY;
    }
    private Notification notification(String message) {
        PendingIntent open = PendingIntent.getActivity(this, 1, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 2, new Intent(this, RecordingService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_record).setContentTitle("Videvo · Camera + microphone")
            .setContentText(message).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(new Notification.Action.Builder(null, "Stop and save", stop).build()).build();
    }
    private void startCamera(boolean front, int rotation, int quality, int fps, boolean stabilize, boolean hdr, float zoom, int ev, boolean torch) {
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            if (destroyed || stopping || !active) return;
            try {
                provider = future.get();
                CameraSelector selector = front ? CameraSelector.DEFAULT_FRONT_CAMERA : CameraSelector.DEFAULT_BACK_CAMERA;
                if (!provider.hasCamera(selector)) throw new IllegalStateException("Selected camera unavailable");
                Quality requested = quality == 1 ? Quality.UHD : quality == 2 ? Quality.FHD : quality == 3 ? Quality.HD : Quality.HIGHEST;
                QualitySelector qs = quality == 0 ? QualitySelector.from(Quality.HIGHEST) : QualitySelector.from(requested, FallbackStrategy.lowerQualityOrHigherThan(requested));
                Recorder recorder = new Recorder.Builder().setQualitySelector(qs).build();
                androidx.camera.core.CameraInfo info = selector.filter(provider.getAvailableCameraInfos()).get(0);
                VideoCapabilities capabilities = Recorder.getVideoCapabilities(info);
                DynamicRange range = hdr && capabilities.getSupportedDynamicRanges().contains(DynamicRange.HLG_10_BIT) ? DynamicRange.HLG_10_BIT : DynamicRange.SDR;
                format = range.equals(DynamicRange.SDR) ? "SDR" : "HLG10";
                VideoCapture.Builder<Recorder> builder = new VideoCapture.Builder<>(recorder).setTargetRotation(rotation).setDynamicRange(range);
                if (fps != 0) builder.setTargetFrameRate(new Range<>(fps, fps));
                if (stabilize && Recorder.getVideoCapabilities(info).isStabilizationSupported()) builder.setVideoStabilizationEnabled(true);
                VideoCapture<Recorder> capture = builder.build();
                preview = new Preview.Builder().setTargetRotation(rotation).build();
                preview.setSurfaceProvider(screen);
                try {
                    camera = provider.bindToLifecycle(this, selector, preview, capture);
                } catch (IllegalArgumentException unsupported) {
                    provider.unbind(preview, capture);
                    // Prefer a valid video stream over unsupported requested FPS/stabilization.
                    capture = VideoCapture.withOutput(recorder);
                    capture.setTargetRotation(rotation);
                    camera = provider.bindToLifecycle(this, selector, preview, capture);
                    format = "SDR · Auto FPS";
                    status = "Camera selected automatic FPS";
                }
                if (camera != null) {
                    ZoomState zs = camera.getCameraInfo().getZoomState().getValue();
                    if (zs != null) camera.getCameraControl().setZoomRatio(Math.max(zs.getMinZoomRatio(), Math.min(zs.getMaxZoomRatio(), zoom)));
                    android.util.Range<Integer> er = camera.getCameraInfo().getExposureState().getExposureCompensationRange();
                    if (camera.getCameraInfo().getExposureState().isExposureCompensationSupported()) camera.getCameraControl().setExposureCompensationIndex(Math.max(er.getLower(), Math.min(er.getUpper(), ev)));
                    if (camera.getCameraInfo().hasFlashUnit()) camera.getCameraControl().enableTorch(torch);
                }
                ContentValues values = new ContentValues();
                values.put(MediaStore.Video.Media.DISPLAY_NAME, "Videvo_" + System.currentTimeMillis() + ".mp4");
                values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Videvo");
                MediaStoreOutputOptions options = new MediaStoreOutputOptions.Builder(getContentResolver(), MediaStore.Video.Media.EXTERNAL_CONTENT_URI).setContentValues(values).build();
                // Intentionally never request audio focus; other players can keep playing.
                recording = recorder.prepareRecording(this, options).withAudioEnabled().start(ContextCompat.getMainExecutor(this), event -> {
                    if (destroyed) return;
                    if (event instanceof VideoRecordEvent.Start) {
                        if (!stopping) {
                            status = "Recording · 00:00";
                            getSystemService(NotificationManager.class).notify(NOTIFICATION, notification("Recording in progress"));
                        }
                    } else if (event instanceof VideoRecordEvent.Status && !stopping) {
                        bytes = event.getRecordingStats().getNumBytesRecorded();
                        AudioStats audio = event.getRecordingStats().getAudioStats();
                        double amplitude = audio.getAudioAmplitude();
                        audioLevel = Double.isFinite(amplitude) ? (int)Math.round(Math.max(0, Math.min(1, amplitude))*100) : 0;
                        audioSilenced = audio.getAudioState() != AudioStats.AUDIO_STATE_ACTIVE;
                        long sec = event.getRecordingStats().getRecordedDurationNanos() / 1_000_000_000L;
                        status = String.format(java.util.Locale.ROOT, "Recording · %02d:%02d", sec / 60, sec % 60);
                    } else if (event instanceof VideoRecordEvent.Finalize) {
                        VideoRecordEvent.Finalize result = (VideoRecordEvent.Finalize) event;
                        recording = null;
                        finish(result.hasError() ? "Recording ended with error " + result.getError() + " — check gallery" : "Saved to Movies/Videvo");
                    }
                });
            } catch (Exception e) { finish("Camera failed: " + e.getMessage()); }
        }, ContextCompat.getMainExecutor(this));
    }
    private void finish(String message) {
        stopping = true;
        status = message;
        active = false;
        camera = null;
        if (provider != null) provider.unbindAll();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
    @Override public void onDestroy() {
        destroyed = true;
        if (current == this) current = null;
        if (recording != null) { recording.stop(); recording = null; }
        if (provider != null) provider.unbindAll();
        if (active) { active = false; status = "Recording interrupted"; }
        super.onDestroy();
    }
}
