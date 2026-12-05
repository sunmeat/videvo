package dev.sunmeat.videvo;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.*;

public final class MainActivity extends Activity {
    private final String[] permissions = {Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS};
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private Button record, stop;
    private Switch front;
    private final Runnable refresh = new Runnable() {
        public void run() {
            status.setText(RecordingService.status);
            record.setEnabled(!RecordingService.active);
            stop.setEnabled(RecordingService.active);
            front.setEnabled(!RecordingService.active);
            handler.postDelayed(this, 500);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setPadding(dp(28), dp(48), dp(28), dp(40));
        root.setBackgroundColor(Color.rgb(16, 17, 21));
        setContentView(root);
        label(root, "VIDEVO", 42, 0xfffafafa);
        label(root, "Record the vibe.", 20, 0xffb8b9c5);
        label(root, "Camera + microphone · maximum supported SDR resolution", 16, 0xffb8b9c5);
        front = new Switch(this);
        front.setText("Front camera");
        root.addView(front);
        status = label(root, RecordingService.status, 20, 0xffff7580);
        record = new Button(this);
        record.setText("Start recording");
        record.setOnClickListener(v -> {
            if (!hasPermissions()) { requestPermissions(permissions, 1); return; }
            Intent intent = new Intent(this, RecordingService.class).setAction(RecordingService.START)
                .putExtra("front", front.isChecked()).putExtra("rotation", getDisplay().getRotation());
            try { startForegroundService(intent); record.setEnabled(false); }
            catch (RuntimeException e) { status.setText("Cannot start: " + e.getMessage()); }
        });
        root.addView(record);
        stop = new Button(this);
        stop.setText("Stop and save");
        stop.setOnClickListener(v -> startService(new Intent(this, RecordingService.class).setAction(RecordingService.STOP)));
        root.addView(stop);
        label(root, "Music stays playing. Recording continues when you switch apps. A system notification lets you stop at any time.", 15, 0xffb8b9c5);
        label(root, "Videos are saved in Movies/Videvo. Record only with appropriate consent.", 14, 0xffb8b9c5);
    }
    private boolean hasPermissions() {
        for (String permission : permissions) if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }
    @Override public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        super.onRequestPermissionsResult(request, names, results);
        if (request == 1) Toast.makeText(this, hasPermissions() ? "Ready — tap Start recording" : "Camera, microphone and notification permissions are required", Toast.LENGTH_LONG).show();
    }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private TextView label(LinearLayout parent, String text, int size, int color) {
        TextView view = new TextView(this);
        view.setText(text); view.setTextSize(size); view.setTextColor(color);
        view.setPadding(0, dp(8), 0, dp(12)); parent.addView(view); return view;
    }
    @Override protected void onResume() { super.onResume(); handler.post(refresh); }
    @Override protected void onPause() { handler.removeCallbacks(refresh); super.onPause(); }
}
