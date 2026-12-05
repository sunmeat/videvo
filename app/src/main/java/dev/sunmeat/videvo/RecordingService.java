package dev.sunmeat.videvo;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.provider.MediaStore;
import androidx.camera.core.CameraSelector;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.*;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LifecycleService;
import com.google.common.util.concurrent.ListenableFuture;

public final class RecordingService extends LifecycleService {
    static final String START = "dev.sunmeat.videvo.START", STOP = "dev.sunmeat.videvo.STOP";
    static volatile boolean active = false;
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
        stopping = false;
        status = "Starting camera…";
        try {
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Video recording", NotificationManager.IMPORTANCE_LOW));
            startForeground(NOTIFICATION, notification("Starting camera…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            startCamera(intent.getBooleanExtra("front", false), intent.getIntExtra("rotation", 0));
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
    private void startCamera(boolean front, int rotation) {
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            if (destroyed || stopping || !active) return;
            try {
                provider = future.get();
                CameraSelector selector = front ? CameraSelector.DEFAULT_FRONT_CAMERA : CameraSelector.DEFAULT_BACK_CAMERA;
                if (!provider.hasCamera(selector)) throw new IllegalStateException("Selected camera unavailable");
                Recorder recorder = new Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.HIGHEST)).build();
                VideoCapture<Recorder> capture = VideoCapture.withOutput(recorder);
                capture.setTargetRotation(rotation);
                provider.bindToLifecycle(this, selector, capture);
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
        if (provider != null) provider.unbindAll();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
    @Override public void onDestroy() {
        destroyed = true;
        if (recording != null) { recording.stop(); recording = null; }
        if (provider != null) provider.unbindAll();
        if (active) { active = false; status = "Recording interrupted"; }
        super.onDestroy();
    }
}
