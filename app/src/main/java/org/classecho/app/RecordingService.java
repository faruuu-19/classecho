package org.classecho.app;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;

/** User-started microphone capture remains visible and protected after minimizing. */
public final class RecordingService extends Service {
    private static final int ID=4302;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private LectureRecorder recorder;private PowerManager.WakeLock wake;
    private final Runnable refresh=new Runnable(){public void run(){if(!recorder.recording){stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return;}getSystemService(NotificationManager.class).notify(ID,notification());handler.postDelayed(this,1500);}};
    private Notification notification(){
        PendingIntent open=PendingIntent.getActivity(this,ID,new Intent(this,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        PendingIntent pause=PendingIntent.getService(this,ID,new Intent(this,RecordingService.class).setAction("pause"),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,"recording").setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle(recorder.paused?"Recording paused":"Recording lecture")
            .setContentText("ClassEcho · "+Exports.stamp(recorder.baseMs+recorder.samples/16)).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(new Notification.Action.Builder(null,recorder.paused?"Resume":"Pause",pause).build()).build();
    }
    @Override public void onCreate(){super.onCreate();recorder=((ClassEchoApp)getApplication()).recorder;getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("recording","Lecture recording",NotificationManager.IMPORTANCE_LOW));}
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(!recorder.recording){stopSelf();return START_NOT_STICKY;}
        if(intent!=null&&"pause".equals(intent.getAction()))recorder.paused=!recorder.paused;
        if(Build.VERSION.SDK_INT>=30)startForeground(ID,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);else startForeground(ID,notification());
        if(wake==null){wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"ClassEcho:recording");wake.acquire(6*60*60*1000L);}
        handler.removeCallbacks(refresh);handler.post(refresh);return START_NOT_STICKY;
    }
    @Override public void onDestroy(){handler.removeCallbacks(refresh);if(recorder!=null&&recorder.recording)try{recorder.stop(true);}catch(java.io.IOException ignored){}if(wake!=null&&wake.isHeld())wake.release();super.onDestroy();}
    @Override public IBinder onBind(Intent intent){return null;}
}
