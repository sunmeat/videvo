package dev.sunmeat.videvo;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.activity.ComponentActivity;
import androidx.camera.core.*;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

public final class MainActivity extends ComponentActivity {
    private static final int BG=0xff101116, PANEL=0xff20222b, WHITE=0xfff5f5f8, MUTED=0xffb5b7c4, RED=0xffed5265;
    private final String[] permissions={Manifest.permission.CAMERA,Manifest.permission.RECORD_AUDIO,Manifest.permission.POST_NOTIFICATIONS};
    private final Handler handler=new Handler(Looper.getMainLooper());
    private TextView status, detail;
    private Button action, lens;
    private Spinner resolution, fps;
    private Switch stabilize;
    private ProgressBar meter;
    private PreviewView viewfinder;
    private ProcessCameraProvider provider;
    private Preview idlePreview;
    private boolean front=false, resumed=false, starting=false;
    private int previewGeneration=0;
    private long startTime;
    private final Runnable refresh=new Runnable() {
        public void run() {
            boolean active=RecordingService.active;
            if(active || SystemClock.elapsedRealtime()-startTime>5000) starting=false;
            boolean busy=active||starting;
            status.setText(starting?"Starting…":RecordingService.status);
            status.setTextColor(active?RED:WHITE);
            action.setText(busy?"■   Stop & save":"●   Record");
            action.setEnabled(!starting);
            lens.setEnabled(!busy);
            resolution.setEnabled(!busy); fps.setEnabled(!busy); stabilize.setEnabled(!busy);
            meter.setProgress(active?RecordingService.audioLevel:0);
            detail.setText(active?String.format(java.util.Locale.ROOT,"%.1f MB  ·  %s",RecordingService.bytes/1048576.0,RecordingService.audioSilenced?"MIC unavailable":"MIC"): "Music-friendly recording · SDR");
            if(!busy && idlePreview==null && resumed && provider!=null && hasPermissions()) startIdlePreview();
            handler.postDelayed(this,250);
        }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        front=getPreferences(0).getBoolean("front",false);
        getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG);
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(BG);
        root.setPadding(dp(20),dp(12),dp(20),dp(12));
        root.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            root.setPadding(dp(20)+safe.left,dp(12)+safe.top,dp(20)+safe.right,dp(12)+safe.bottom);
            return insets;
        });
        setContentView(root);
        TextView brand=text("VIDEVO",27,WHITE);brand.setTypeface(Typeface.DEFAULT,Typeface.BOLD);brand.setLetterSpacing(.16f); root.addView(brand);
        root.addView(text("Record the vibe.",13,MUTED));
        FrameLayout frame=new FrameLayout(this); frame.setBackground(round(PANEL,20));frame.setClipToOutline(true);
        LinearLayout.LayoutParams fp=new LinearLayout.LayoutParams(-1,0,1);fp.topMargin=dp(14);fp.bottomMargin=dp(12);root.addView(frame,fp);
        viewfinder=new PreviewView(this);viewfinder.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        viewfinder.setScaleType(PreviewView.ScaleType.FIT_CENTER);frame.addView(viewfinder,new FrameLayout.LayoutParams(-1,-1));
        status=text("Ready",18,WHITE);status.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);status.setBackground(round(0xbf101116,12));status.setPadding(dp(12),dp(8),dp(12),dp(8));
        FrameLayout.LayoutParams badge=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.START);badge.setMargins(dp(12),dp(12),dp(12),dp(12));frame.addView(status,badge);
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);panel.setBackground(round(PANEL,18));panel.setPadding(dp(12),dp(8),dp(12),dp(8));root.addView(panel);
        LinearLayout controls=new LinearLayout(this);
        resolution=selector(new String[]{"Auto / Max","4K UHD","1080p","720p"});fps=selector(new String[]{"Auto FPS","30 FPS","60 FPS"});
        resolution.setSelection(Math.max(0,Math.min(3,getPreferences(0).getInt("quality",0))));fps.setSelection(Math.max(0,Math.min(2,getPreferences(0).getInt("fps",0))));
        controls.addView(resolution,new LinearLayout.LayoutParams(0,dp(48),1));controls.addView(fps,new LinearLayout.LayoutParams(0,dp(48),1));panel.addView(controls);
        stabilize=new Switch(this);stabilize.setText("Stabilization when supported");stabilize.setTextColor(WHITE);stabilize.setChecked(getPreferences(0).getBoolean("stabilize",true));panel.addView(stabilize);
        detail=text("",12,MUTED);panel.addView(detail);
        meter=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);meter.setMax(100);meter.setProgressTintList(ColorStateList.valueOf(0xff69d8ae));panel.addView(meter,new LinearLayout.LayoutParams(-1,dp(8)));
        LinearLayout buttons=new LinearLayout(this);buttons.setPadding(0,dp(12),0,0);root.addView(buttons);
        lens=button(front?"Front":"Rear",PANEL);lens.setOnClickListener(v->{front=!front;lens.setText(front?"Front":"Rear");stopIdlePreview();startIdlePreview();});
        buttons.addView(lens,new LinearLayout.LayoutParams(dp(92),dp(56)));
        action=button("●   Record",RED);LinearLayout.LayoutParams ap=new LinearLayout.LayoutParams(0,dp(56),1);ap.leftMargin=dp(8);buttons.addView(action,ap);
        action.setOnClickListener(v->{
            if(RecordingService.active){startService(new Intent(this,RecordingService.class).setAction(RecordingService.STOP));return;}
            if(!hasPermissions()){requestPermissions(permissions,1);return;}
            getPreferences(0).edit().putBoolean("front",front).putInt("quality",resolution.getSelectedItemPosition()).putInt("fps",fps.getSelectedItemPosition()).putBoolean("stabilize",stabilize.isChecked()).apply();
            starting=true;startTime=SystemClock.elapsedRealtime();stopIdlePreview();
            RecordingService.showPreview(viewfinder.getSurfaceProvider());
            int rate=fps.getSelectedItemPosition()==1?30:fps.getSelectedItemPosition()==2?60:0;
            Intent i=new Intent(this,RecordingService.class).setAction(RecordingService.START).putExtra("front",front).putExtra("rotation",getDisplay().getRotation()).putExtra("quality",resolution.getSelectedItemPosition()).putExtra("fps",rate).putExtra("stabilize",stabilize.isChecked());
            try{startForegroundService(i);}catch(RuntimeException e){starting=false;status.setText(e.getMessage());}
        });
        root.addView(text("Background recording · stop from notification",12,MUTED));
        if(!hasPermissions())requestPermissions(permissions,1);
    }
    private void connectCamera(){
        if(!hasPermissions()||RecordingService.active||starting)return;
        var future=ProcessCameraProvider.getInstance(this);
        future.addListener(()->{try{provider=future.get();startIdlePreview();}catch(Exception e){status.setText("Preview unavailable");}},ContextCompat.getMainExecutor(this));
    }
    private void startIdlePreview(){
        if(!resumed||provider==null||RecordingService.active||starting||idlePreview!=null||!hasPermissions())return;
        try{
            idlePreview=new Preview.Builder().build();idlePreview.setSurfaceProvider(viewfinder.getSurfaceProvider());
            provider.bindToLifecycle(this,front?CameraSelector.DEFAULT_FRONT_CAMERA:CameraSelector.DEFAULT_BACK_CAMERA,idlePreview);
        }catch(Exception e){idlePreview=null;status.setText("Preview unavailable");}
    }
    private void stopIdlePreview(){if(provider!=null&&idlePreview!=null)provider.unbind(idlePreview);idlePreview=null;}
    private boolean hasPermissions(){for(String p:permissions)if(checkSelfPermission(p)!=PackageManager.PERMISSION_GRANTED)return false;return true;}
    @Override public void onRequestPermissionsResult(int request,String[] names,int[] results){super.onRequestPermissionsResult(request,names,results);if(request==1&&hasPermissions())connectCamera();}
    @Override protected void onResume(){super.onResume();resumed=true;RecordingService.showPreview(viewfinder.getSurfaceProvider());connectCamera();handler.post(refresh);}
    @Override protected void onPause(){resumed=false;handler.removeCallbacks(refresh);stopIdlePreview();RecordingService.showPreview(null);super.onPause();}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable round(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private TextView text(String t,int size,int color){TextView v=new TextView(this);v.setText(t);v.setTextSize(size);v.setTextColor(color);v.setPadding(0,dp(4),0,dp(4));return v;}
    private Button button(String t,int color){Button b=new Button(this);b.setText(t);b.setAllCaps(false);b.setTextColor(WHITE);b.setBackgroundTintList(ColorStateList.valueOf(color));b.setBackground(round(color,16));return b;}
    private Spinner selector(String[] labels){Spinner s=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,labels);a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);s.setAdapter(a);return s;}
}
