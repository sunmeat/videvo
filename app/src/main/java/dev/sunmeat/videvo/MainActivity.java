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
    private Switch stabilize, hdr, microphone, silentFallback;
    private TextView captureNotice;
    private String previewError="";
    private Camera idleCamera;
    private Button torchButton;
    private SeekBar zoomBar, exposureBar;
    private TextView zoomLabel, exposureLabel;
    private boolean torchOn=false, syncing=false;
    private Camera controlsCamera;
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
            captureNotice.setVisibility(busy?View.VISIBLE:View.GONE);
            captureNotice.setText(RecordingService.confirmed?"RECORDING IN BACKGROUND\nVideo frames confirmed · safe to switch apps":RecordingService.stopping?"SAVING VIDEO":"WAIT FOR RECORDING\nDo not switch apps yet");
            status.setTextColor(active?RED:WHITE);
            action.setText(busy?"■   Stop & save":"●   Record");
            action.setEnabled(!starting&&!RecordingService.stopping);
            lens.setEnabled(!busy);
            resolution.setEnabled(!busy); fps.setEnabled(!busy); stabilize.setEnabled(!busy); hdr.setEnabled(!busy); microphone.setEnabled(!busy); silentFallback.setEnabled(!busy);
            syncControls();
            meter.setProgress(active?RecordingService.audioLevel:0);
            detail.setText(active?String.format(java.util.Locale.ROOT,"%.1f MB  ·  %s  ·  %s",RecordingService.bytes/1048576.0,RecordingService.audioSilenced?"MIC unavailable":"Audio status in log",RecordingService.format): "Music-friendly recording · SDR");
            if(!busy && idlePreview==null && resumed && provider!=null && hasCameraPermission()) startIdlePreview();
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
        viewfinder.setOnTouchListener((v,e)->{if(e.getAction()==MotionEvent.ACTION_UP){Camera c=selectedCamera();if(c!=null){MeteringPoint p=viewfinder.getMeteringPointFactory().createPoint(e.getX(),e.getY());c.getCameraControl().startFocusAndMetering(new FocusMeteringAction.Builder(p).build());v.performClick();}return true;}return true;});
        status=text("Ready",18,WHITE);status.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);status.setBackground(round(0xbf101116,12));status.setPadding(dp(12),dp(8),dp(12),dp(8));
        FrameLayout.LayoutParams badge=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.START);badge.setMargins(dp(12),dp(12),dp(12),dp(12));frame.addView(status,badge);
        captureNotice=text("",17,WHITE);captureNotice.setGravity(Gravity.CENTER);captureNotice.setBackgroundColor(0xff14151b);frame.addView(captureNotice,new FrameLayout.LayoutParams(-1,-1));captureNotice.setVisibility(View.GONE);frame.bringChildToFront(status);
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);panel.setBackground(round(PANEL,18));panel.setPadding(dp(12),dp(8),dp(12),dp(8));ScrollView settings=new ScrollView(this);settings.setFillViewport(false);settings.addView(panel);root.addView(settings,new LinearLayout.LayoutParams(-1,dp(220)));
        LinearLayout controls=new LinearLayout(this);
        resolution=selector(new String[]{"Auto / Max","4K UHD","1080p","720p"});fps=selector(new String[]{"Auto FPS","30 FPS","60 FPS"});
        resolution.setSelection(Math.max(0,Math.min(3,getPreferences(0).getInt("quality",2))));fps.setSelection(Math.max(0,Math.min(2,getPreferences(0).getInt("fps",0))));
        controls.addView(resolution,new LinearLayout.LayoutParams(0,dp(48),1));controls.addView(fps,new LinearLayout.LayoutParams(0,dp(48),1));panel.addView(controls);
        stabilize=new Switch(this);stabilize.setText("Stabilization when supported");stabilize.setTextColor(WHITE);stabilize.setChecked(getPreferences(0).getBoolean("stabilize",false));panel.addView(stabilize);
        hdr=new Switch(this);hdr.setText("HDR HLG10 · if supported");hdr.setTextColor(WHITE);hdr.setChecked(getPreferences(0).getBoolean("hdr",false));panel.addView(hdr);
        microphone=new Switch(this);microphone.setText("Record microphone");microphone.setTextColor(WHITE);microphone.setChecked(getPreferences(0).getBoolean("microphone",true));panel.addView(microphone);
        silentFallback=new Switch(this);silentFallback.setText("Allow silent fallback if recording fails");silentFallback.setTextColor(WHITE);silentFallback.setChecked(getPreferences(0).getBoolean("silentFallback",false));panel.addView(silentFallback);
        LinearLayout zoomRow=new LinearLayout(this);zoomLabel=text("Zoom",12,MUTED);zoomRow.addView(zoomLabel,new LinearLayout.LayoutParams(dp(85),-2));zoomBar=new SeekBar(this);zoomBar.setMax(100);zoomRow.addView(zoomBar,new LinearLayout.LayoutParams(0,dp(32),1));torchButton=button("Light",BG);zoomRow.addView(torchButton,new LinearLayout.LayoutParams(dp(72),dp(36)));panel.addView(zoomRow);
        LinearLayout evRow=new LinearLayout(this);exposureLabel=text("EV 0",12,MUTED);evRow.addView(exposureLabel,new LinearLayout.LayoutParams(dp(85),-2));exposureBar=new SeekBar(this);evRow.addView(exposureBar,new LinearLayout.LayoutParams(0,dp(32),1));panel.addView(evRow);
        zoomBar.setOnSeekBarChangeListener(listener(true));exposureBar.setOnSeekBarChangeListener(listener(false));torchButton.setOnClickListener(v->{Camera c=selectedCamera();if(c!=null&&c.getCameraInfo().hasFlashUnit()){torchOn=!torchOn;c.getCameraControl().enableTorch(torchOn);torchButton.setText(torchOn?"Light on":"Light");}});
        detail=text("",12,MUTED);panel.addView(detail);
        meter=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);meter.setMax(100);meter.setProgressTintList(ColorStateList.valueOf(0xff69d8ae));panel.addView(meter,new LinearLayout.LayoutParams(-1,dp(8)));
        LinearLayout buttons=new LinearLayout(this);buttons.setPadding(0,dp(12),0,0);root.addView(buttons);
        lens=button(front?"Front":"Rear",PANEL);lens.setOnClickListener(v->{front=!front;torchOn=false;lens.setText(front?"Front":"Rear");stopIdlePreview();startIdlePreview();});
        buttons.addView(lens,new LinearLayout.LayoutParams(dp(92),dp(56)));
        action=button("●   Record",RED);LinearLayout.LayoutParams ap=new LinearLayout.LayoutParams(0,dp(56),1);ap.leftMargin=dp(8);buttons.addView(action,ap);
        action.setOnClickListener(v->{
            if(RecordingService.active){startService(new Intent(this,RecordingService.class).setAction(RecordingService.STOP));return;}
            if(!hasPermissions()){requestPermissions(microphone.isChecked()?permissions:new String[]{Manifest.permission.CAMERA,Manifest.permission.POST_NOTIFICATIONS},1);return;}
            getPreferences(0).edit().putBoolean("front",front).putInt("quality",resolution.getSelectedItemPosition()).putInt("fps",fps.getSelectedItemPosition()).putBoolean("stabilize",stabilize.isChecked()).putBoolean("hdr",hdr.isChecked()).putBoolean("microphone",microphone.isChecked()).putBoolean("silentFallback",silentFallback.isChecked()).apply();
            Camera old=selectedCamera();ZoomState zs=old==null?null:old.getCameraInfo().getZoomState().getValue();float zoom=zs==null?1f:zs.getZoomRatio();int ev=old==null?0:old.getCameraInfo().getExposureState().getExposureCompensationIndex();
            starting=true;startTime=SystemClock.elapsedRealtime();stopIdlePreview();
            RecordingService.showPreview(viewfinder.getSurfaceProvider());
            int rate=fps.getSelectedItemPosition()==1?30:fps.getSelectedItemPosition()==2?60:0;
            Intent i=new Intent(this,RecordingService.class).setAction(RecordingService.START).putExtra("front",front).putExtra("rotation",getDisplay().getRotation()).putExtra("quality",resolution.getSelectedItemPosition()).putExtra("fps",rate).putExtra("stabilize",stabilize.isChecked()).putExtra("hdr",hdr.isChecked()).putExtra("zoom",zoom).putExtra("ev",ev).putExtra("torch",torchOn).putExtra("microphone",microphone.isChecked()).putExtra("silentFallback",silentFallback.isChecked());
            try{startForegroundService(i);}catch(RuntimeException e){starting=false;RecordingService.status="Start failed: "+e.getMessage();RecordingService.log(this,RecordingService.status);}
        });
        LinearLayout extras=new LinearLayout(this);Button diagnostics=button("Copy diagnostics",PANEL);diagnostics.setOnClickListener(v->{((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText("Videvo diagnostics",RecordingService.diagnostics(this)));Toast.makeText(this,"Diagnostics copied",Toast.LENGTH_SHORT).show();});extras.addView(diagnostics,new LinearLayout.LayoutParams(0,dp(44),1));Button last=button("Open last video",PANEL);last.setOnClickListener(v->{String uri=getSharedPreferences("diagnostics",0).getString("lastUri","");if(uri.isEmpty()){Toast.makeText(this,"No verified video yet",Toast.LENGTH_SHORT).show();return;}try{startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse(uri),"video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));}catch(Exception e){Toast.makeText(this,"Video unavailable",Toast.LENGTH_SHORT).show();}});extras.addView(last,new LinearLayout.LayoutParams(0,dp(44),1));root.addView(extras);
        if(!hasCameraPermission())requestPermissions(permissions,1);
    }
    private void connectCamera(){
        if(!hasCameraPermission()||starting)return;
        var future=ProcessCameraProvider.getInstance(this);
        future.addListener(()->{try{provider=future.get();startIdlePreview();}catch(Exception e){status.setText("Preview unavailable");}},ContextCompat.getMainExecutor(this));
    }
    private void startIdlePreview(){
        if(!resumed||provider==null||RecordingService.active||starting||idlePreview!=null||!hasCameraPermission())return;
        try{
            idlePreview=new Preview.Builder().build();idlePreview.setSurfaceProvider(viewfinder.getSurfaceProvider());
            idleCamera=provider.bindToLifecycle(this,front?CameraSelector.DEFAULT_FRONT_CAMERA:CameraSelector.DEFAULT_BACK_CAMERA,idlePreview);
            syncControls();
        }catch(Exception e){idlePreview=null;RecordingService.log(this,"Idle preview: "+e);status.setText("Preview unavailable");}
    }
    private void stopIdlePreview(){if(provider!=null&&idlePreview!=null)provider.unbind(idlePreview);idlePreview=null;idleCamera=null;}
    private Camera selectedCamera(){return RecordingService.active?RecordingService.recordingCamera():idleCamera;}
    private void syncControls(){
        Camera c=selectedCamera();boolean ready=c!=null;zoomBar.setEnabled(ready);torchButton.setEnabled(ready&&c.getCameraInfo().hasFlashUnit());exposureBar.setEnabled(ready&&c.getCameraInfo().getExposureState().isExposureCompensationSupported());
        if(c==controlsCamera)return;controlsCamera=c;if(!ready)return;
        syncing=true;
        ZoomState z=c.getCameraInfo().getZoomState().getValue();if(z!=null){zoomBar.setProgress(Math.round(z.getLinearZoom()*100));zoomLabel.setText(String.format(java.util.Locale.ROOT,"%.1f×",z.getZoomRatio()));}
        ExposureState es=c.getCameraInfo().getExposureState();android.util.Range<Integer> er=es.getExposureCompensationRange();exposureBar.setMax(Math.max(0,er.getUpper()-er.getLower()));exposureBar.setProgress(es.getExposureCompensationIndex()-er.getLower());exposureLabel.setText("EV "+es.getExposureCompensationIndex());
        torchOn=Integer.valueOf(TorchState.ON).equals(c.getCameraInfo().getTorchState().getValue());torchButton.setText(torchOn?"Light on":"Light");syncing=false;
    }
    private SeekBar.OnSeekBarChangeListener listener(boolean zoom){return new SeekBar.OnSeekBarChangeListener(){
        public void onStartTrackingTouch(SeekBar b){}
        public void onStopTrackingTouch(SeekBar b){}
        public void onProgressChanged(SeekBar b,int p,boolean user){if(!user||syncing)return;Camera c=selectedCamera();if(c==null)return;
            if(zoom){float f=p/100f;c.getCameraControl().setLinearZoom(f);ZoomState z=c.getCameraInfo().getZoomState().getValue();if(z!=null){float ratio=1f/(1f/z.getMinZoomRatio()+f*(1f/z.getMaxZoomRatio()-1f/z.getMinZoomRatio()));zoomLabel.setText(String.format(java.util.Locale.ROOT,"%.1f×",ratio));}}
            else{ExposureState es=c.getCameraInfo().getExposureState();if(es.isExposureCompensationSupported()){int idx=es.getExposureCompensationRange().getLower()+p;c.getCameraControl().setExposureCompensationIndex(idx);exposureLabel.setText(String.format(java.util.Locale.ROOT,"EV %+.1f",idx*es.getExposureCompensationStep().floatValue()));}}
        }
    };}
    private boolean hasCameraPermission(){return checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED;}
    private boolean hasPermissions(){return hasCameraPermission()&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED&&(!microphone.isChecked()||checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED);}
    @Override public void onRequestPermissionsResult(int request,String[] names,int[] results){super.onRequestPermissionsResult(request,names,results);if(request==1&&hasCameraPermission())connectCamera();}
    @Override protected void onResume(){super.onResume();resumed=true;RecordingService.showPreview(viewfinder.getSurfaceProvider());connectCamera();handler.post(refresh);}
    @Override protected void onPause(){resumed=false;handler.removeCallbacks(refresh);stopIdlePreview();RecordingService.showPreview(null);super.onPause();}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable round(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private TextView text(String t,int size,int color){TextView v=new TextView(this);v.setText(t);v.setTextSize(size);v.setTextColor(color);v.setPadding(0,dp(4),0,dp(4));return v;}
    private Button button(String t,int color){Button b=new Button(this);b.setText(t);b.setAllCaps(false);b.setTextColor(WHITE);b.setBackgroundTintList(ColorStateList.valueOf(color));b.setBackground(round(color,16));return b;}
    private Spinner selector(String[] labels){Spinner s=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,labels);a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);s.setAdapter(a);return s;}
}
