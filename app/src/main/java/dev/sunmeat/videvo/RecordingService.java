package dev.sunmeat.videvo;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Log;
import android.util.Range;
import androidx.camera.core.*;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.*;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LifecycleService;
import java.util.Locale;

public final class RecordingService extends LifecycleService {
    static final String START="dev.sunmeat.videvo.START", STOP="dev.sunmeat.videvo.STOP";
    static volatile boolean active=false, stopping=false, audioSilenced=false, confirmed=false;
    static volatile int audioLevel=0;
    static volatile long bytes=0;
    static volatile String status="Ready", format="SDR", lastUri="";
    private static RecordingService current;
    private static final String CHANNEL="recording", TAG="Videvo";
    private static final int NOTIFICATION=100;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private ProcessCameraProvider provider;
    private VideoCapture<Recorder> capture;
    private Camera camera;
    private Recording recording;
    private boolean destroyed, finished, stopRequested, silentAllowed, microphone, audioWasUnavailable;
    private boolean front, stabilize, hdr, torch;
    private int rotation, quality, fps, ev, attempt, generation;
    private float zoom;
    private long lastProgress, lastNotification, durationNanos;
    private int lastAudioState=-1;
    static Camera recordingCamera(){return current==null?null:current.camera;}
    // The Activity owns only its idle preview. Recording never depends on a UI surface.
    static void showPreview(Preview.SurfaceProvider ignored){}
    static void log(Context context,String line){
        Log.i(TAG,line);
        android.content.SharedPreferences p=context.getSharedPreferences("diagnostics",MODE_PRIVATE);
        String old=p.getString("log","");
        String next=old+"\n"+new java.text.SimpleDateFormat("HH:mm:ss.SSS",Locale.ROOT).format(new java.util.Date())+" "+line;
        p.edit().putString("log",next.substring(Math.max(0,next.length()-16000))).apply();
    }
    static String diagnostics(Context c){return "Videvo 0.4.0 | "+Build.MANUFACTURER+" "+Build.MODEL+" | Android "+Build.VERSION.RELEASE+"\n"+c.getSharedPreferences("diagnostics",MODE_PRIVATE).getString("log","");}

    @Override public int onStartCommand(Intent intent,int flags,int id){
        super.onStartCommand(intent,flags,id);
        if(intent==null){stopSelf();return START_NOT_STICKY;}
        if(STOP.equals(intent.getAction())){requestStop();return START_NOT_STICKY;}
        if(!START.equals(intent.getAction())||active)return START_NOT_STICKY;
        current=this;active=true;stopping=false;confirmed=false;audioSilenced=false;audioLevel=0;bytes=0;
        front=intent.getBooleanExtra("front",false);rotation=intent.getIntExtra("rotation",0);quality=intent.getIntExtra("quality",2);fps=intent.getIntExtra("fps",0);
        stabilize=intent.getBooleanExtra("stabilize",false);hdr=intent.getBooleanExtra("hdr",false);zoom=intent.getFloatExtra("zoom",1f);ev=intent.getIntExtra("ev",0);torch=intent.getBooleanExtra("torch",false);
        microphone=intent.getBooleanExtra("microphone",true);silentAllowed=intent.getBooleanExtra("silentFallback",false);
        status="Starting camera…";lastProgress=SystemClock.elapsedRealtime();
        log(this,"START front="+front+" quality="+quality+" fps="+fps+" hdr="+hdr+" mic="+microphone+" silentFallback="+silentAllowed);
        try{
            getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"Video recording",NotificationManager.IMPORTANCE_LOW));
            startForeground(NOTIFICATION,notification(status),ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA|(microphone?ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE:0));
            var future=ProcessCameraProvider.getInstance(this);
            future.addListener(()->{if(destroyed||finished||stopRequested)return;try{provider=future.get();startAttempt();}catch(Exception e){fail("Camera provider",e);}},ContextCompat.getMainExecutor(this));
            handler.postDelayed(watchdog,1000);
        }catch(Exception e){fail("Foreground service",e);}
        return START_NOT_STICKY;
    }
    private Notification notification(String message){
        PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,RecordingService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_record).setContentTitle("Videvo · "+(microphone?"Camera + microphone":"Camera only")).setContentText(message).setStyle(new Notification.BigTextStyle().bigText(message)).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE).addAction(new Notification.Action.Builder(null,"Stop & save",stop).build()).build();
    }
    private void notifyStatus(){try{getSystemService(NotificationManager.class).notify(NOTIFICATION,notification(status));}catch(RuntimeException e){log(this,"Notification: "+e);}}
    private void startAttempt(){
        if(finished||destroyed||stopRequested)return;
        final int token=++generation;
        attempt++;confirmed=false;bytes=0;durationNanos=0;lastAudioState=-1;audioWasUnavailable=false;lastProgress=SystemClock.elapsedRealtime();
        try{
            CameraSelector selector=front?CameraSelector.DEFAULT_FRONT_CAMERA:CameraSelector.DEFAULT_BACK_CAMERA;
            if(!provider.hasCamera(selector))throw new IllegalStateException("Selected camera unavailable");
            CameraInfo info=selector.filter(provider.getAvailableCameraInfos()).get(0);
            boolean safe=attempt>1;
            Quality q=safe?Quality.FHD:quality==1?Quality.UHD:quality==2?Quality.FHD:quality==3?Quality.HD:Quality.HIGHEST;
            QualitySelector qs=q==Quality.HIGHEST?QualitySelector.from(Quality.HIGHEST):QualitySelector.from(q,FallbackStrategy.lowerQualityOrHigherThan(q));
            Recorder recorder=new Recorder.Builder().setQualitySelector(qs).build();
            VideoCapabilities caps=Recorder.getVideoCapabilities(info);
            DynamicRange range=!safe&&hdr&&caps.getSupportedDynamicRanges().contains(DynamicRange.HLG_10_BIT)?DynamicRange.HLG_10_BIT:DynamicRange.SDR;
            format=(range.equals(DynamicRange.SDR)?"SDR":"HLG10")+(safe?" · compatibility":"");
            VideoCapture.Builder<Recorder> builder=new VideoCapture.Builder<>(recorder).setTargetRotation(rotation).setDynamicRange(range);
            if(!safe&&fps!=0)builder.setTargetFrameRate(new Range<>(fps,fps));
            if(!safe&&stabilize&&caps.isStabilizationSupported())builder.setVideoStabilizationEnabled(true);
            capture=builder.build();
            camera=provider.bindToLifecycle(this,selector,capture);
            camera.getCameraInfo().getCameraState().observe(this,state->{if(token==generation&&!finished&&state.getError()!=null){log(this,"Camera state "+state.getType()+" error="+state.getError().getCode()+" cause="+state.getError().getCause());}});
            ZoomState zs=camera.getCameraInfo().getZoomState().getValue();
            if(zs!=null)camera.getCameraControl().setZoomRatio(Math.max(zs.getMinZoomRatio(),Math.min(zs.getMaxZoomRatio(),zoom)));
            ExposureState es=camera.getCameraInfo().getExposureState();
            if(es.isExposureCompensationSupported()){Range<Integer> er=es.getExposureCompensationRange();camera.getCameraControl().setExposureCompensationIndex(Math.max(er.getLower(),Math.min(er.getUpper(),ev)));}
            if(camera.getCameraInfo().hasFlashUnit())camera.getCameraControl().enableTorch(torch);
            ContentValues values=new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME,"Videvo_"+System.currentTimeMillis()+".mp4");
            values.put(MediaStore.Video.Media.MIME_TYPE,"video/mp4");
            values.put(MediaStore.Video.Media.RELATIVE_PATH,Environment.DIRECTORY_MOVIES+"/Videvo");
            MediaStoreOutputOptions options=new MediaStoreOutputOptions.Builder(getContentResolver(),MediaStore.Video.Media.EXTERNAL_CONTENT_URI).setContentValues(values).build();
            PendingRecording pending=recorder.prepareRecording(this,options);
            if(microphone)pending=pending.withAudioEnabled();
            // No AudioManager focus requests; music playback is independent.
            status=attempt==1?"Waiting for video frames…":microphone?"Retrying compatibility mode…":"Retrying WITHOUT microphone…";
            notifyStatus();log(this,"Attempt "+attempt+" "+format+" mic="+microphone);
            recording=pending.start(ContextCompat.getMainExecutor(this),event->{if(token!=generation||destroyed||finished)return;onEvent(event);});
        }catch(Exception e){log(this,"Attempt failed: "+e);releaseCapture();retryOrFinish("Camera start failed: "+e.getMessage());}
    }
    private void onEvent(VideoRecordEvent event){
        if(event instanceof VideoRecordEvent.Start){log(this,"Encoder started; awaiting nonzero video stats");return;}
        if(event instanceof VideoRecordEvent.Status){
            long newBytes=event.getRecordingStats().getNumBytesRecorded(), newDuration=event.getRecordingStats().getRecordedDurationNanos();
            if(newBytes>bytes&&newDuration>durationNanos)lastProgress=SystemClock.elapsedRealtime();
            bytes=newBytes;durationNanos=newDuration;
            AudioStats audio=event.getRecordingStats().getAudioStats();
            int state=audio.getAudioState();
            if(state!=lastAudioState){lastAudioState=state;log(this,"Audio state="+state+" (active="+AudioStats.AUDIO_STATE_ACTIVE+", silenced="+AudioStats.AUDIO_STATE_SOURCE_SILENCED+")");}
            audioSilenced=microphone&&state!=AudioStats.AUDIO_STATE_ACTIVE;
            if(audioSilenced&&durationNanos>2_000_000_000L)audioWasUnavailable=true;
            double amplitude=audio.getAudioAmplitude();audioLevel=Double.isFinite(amplitude)?(int)Math.round(Math.max(0,Math.min(1,amplitude))*100):0;
            if(bytes>0&&durationNanos>0&&!confirmed){confirmed=true;log(this,"First recording data: "+bytes+" bytes");}
            if(!stopRequested&&confirmed){
                long sec=durationNanos/1_000_000_000L;
                status=String.format(Locale.ROOT,"REC %02d:%02d%s",sec/60,sec%60,!microphone?" · NO MIC":audioSilenced?" · MIC SILENCED":"");
                if(SystemClock.elapsedRealtime()-lastNotification>1000){lastNotification=SystemClock.elapsedRealtime();notifyStatus();}
            }
            return;
        }
        if(event instanceof VideoRecordEvent.Finalize){
            VideoRecordEvent.Finalize f=(VideoRecordEvent.Finalize)event;recording=null;
            Uri uri=f.getOutputResults().getOutputUri();long size=f.getRecordingStats().getNumBytesRecorded();
            log(this,"Finalize error="+f.getError()+" bytes="+size+" duration="+f.getRecordingStats().getRecordedDurationNanos()+" cause="+f.getCause()+" uri="+uri);
            releaseCapture();
            if(!Uri.EMPTY.equals(uri)&&size>0){verifyOutput(uri,f.getError());return;}
            if(!Uri.EMPTY.equals(uri)){try{getContentResolver().delete(uri,null,null);}catch(Exception ignored){}}
            retryOrFinish("No video saved (error "+f.getError()+")");
        }
    }
    private void verifyOutput(Uri uri,int error){
        status="Checking saved MP4…";stopping=true;notifyStatus();
        final boolean missingMic=audioWasUnavailable||!microphone;
        new Thread(()->{
            String result;boolean valid=false;
            try(MediaMetadataRetriever mm=new MediaMetadataRetriever()){
                mm.setDataSource(this,uri);
                String video=mm.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO);
                String audio=mm.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO);
                String duration=mm.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                String width=mm.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
                String height=mm.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
                valid="yes".equalsIgnoreCase(video)&&duration!=null&&Long.parseLong(duration)>0;
                log(this,"MP4 verification video="+video+" audio="+audio+" ms="+duration+" resolution="+width+"x"+height);
                result=valid?"Saved "+width+"×"+height+(error!=0?" · interrupted":"")+((missingMic||!"yes".equalsIgnoreCase(audio))?" · MIC missing/silenced":""):"MP4 has no valid video";
            }catch(Exception e){result="MP4 could not be verified: "+e.getMessage();log(this,result);}
            final String message=result;final boolean ok=valid;
            handler.post(()->{if(finished||destroyed)return;if(ok){lastUri=uri.toString();getSharedPreferences("diagnostics",MODE_PRIVATE).edit().putString("lastUri",lastUri).apply();finish(message);}else{finish(message+" · check gallery");}});
        },"Videvo-MP4-check").start();
    }
    private void retryOrFinish(String reason){
        if(!stopRequested&&attempt<2){status="Retrying with safe video settings…";notifyStatus();handler.postDelayed(this::startAttempt,700);}
        else if(!stopRequested&&attempt==2&&microphone&&silentAllowed){microphone=false;audioSilenced=true;status="Microphone unavailable; retrying silent video";notifyStatus();handler.postDelayed(this::startAttempt,700);}
        else finish(reason);
    }
    private final Runnable watchdog=new Runnable(){public void run(){
        if(finished||destroyed)return;
        if(!stopRequested&&!stopping&&SystemClock.elapsedRealtime()-lastProgress>15000&&lastProgress!=0){
            log(RecordingService.this,"No recording progress for 15s; confirmed="+confirmed);
            if(recording!=null){status="No frames; finalizing…";notifyStatus();recording.stop();lastProgress=SystemClock.elapsedRealtime();}else if(provider==null){finish("Camera initialization timeout");return;}
        }
        handler.postDelayed(this,1000);
    }};
    private void requestStop(){
        if(!active){stopSelf();return;}if(stopRequested||stopping)return;
        stopRequested=true;stopping=true;status="Saving…";notifyStatus();
        if(recording!=null)recording.stop();else finish("Recording cancelled before frames arrived");
    }
    private void releaseCapture(){
        if(camera!=null)camera.getCameraInfo().getCameraState().removeObservers(this);
        camera=null;if(provider!=null&&capture!=null)provider.unbind(capture);capture=null;
    }
    private void fail(String phase,Exception e){log(this,phase+": "+e);finish(phase+" failed: "+e.getMessage());}
    private void finish(String message){
        if(finished)return;finished=true;handler.removeCallbacksAndMessages(null);status=message;log(this,message);releaseCapture();
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    @Override public void onDestroy(){
        destroyed=true;handler.removeCallbacksAndMessages(null);
        if(recording!=null){recording.stop();recording=null;}releaseCapture();
        if(current==this){current=null;active=false;stopping=false;confirmed=false;}
        if(!finished){status="Recording interrupted by Android";log(this,status);}
        super.onDestroy();
    }
}
