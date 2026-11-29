package org.classecho.app;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.*;

/** Keeps user-started, checkpointed inference alive while the screen is off. */
public final class ProcessingService extends Service {
    private static final String CHANNEL="processing";
    private static final int ID=4301;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wake;
    private Pipeline pipeline;
    private final Runnable refresh=new Runnable() { public void run() {
        if(!pipeline.busy.get()) { stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return; }
        getSystemService(NotificationManager.class).notify(ID,notification());
        handler.postDelayed(this,1500);
    }};
    @Override public void onCreate() {
        super.onCreate();pipeline=((ClassEchoApp)getApplication()).pipeline;
        NotificationChannel channel=new NotificationChannel(CHANNEL,"Lecture processing",NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }
    static void finished(android.content.Context context,long lecture,String kind,String outcome,String detail){
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("job_results","Completed jobs",NotificationManager.IMPORTANCE_DEFAULT));
        if(Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)return;
        boolean email=kind.equals("email"),success=outcome.equals("complete");
        String title=success?(email?"Email draft ready":"Lecture processing complete"):outcome.equals("paused")?"Processing paused":outcome.equals("needs_review")?"Email draft needs review":"Processing needs attention";
        Intent open=new Intent(context,MainActivity.class).setData(android.net.Uri.parse("classecho://job/"+kind+"/"+lecture)).putExtra("lecture",lecture).putExtra("detail_tab",email?"Email":"Notes");
        PendingIntent tap=PendingIntent.getActivity(context,0,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification result=new Notification.Builder(context,"job_results").setSmallIcon(success?android.R.drawable.stat_notify_more:android.R.drawable.stat_notify_error)
            .setContentTitle(title).setContentText(success?(email?"Tap to review the draft before sending.":"Your notes and date candidates are saved. Tap to review."):detail)
            .setContentIntent(tap).setAutoCancel(true).build();
        manager.notify("job:"+kind,(int)lecture,result);
    }
    private Notification notification() {
        Intent open=new Intent(this,MainActivity.class).putExtra("lecture",pipeline.activeLecture).putExtra("detail_tab",pipeline.jobKind.equals("email")?"Email":"Notes");
        PendingIntent content=PendingIntent.getActivity(this,ID,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        PendingIntent pause=PendingIntent.getService(this,ID,new Intent(this,ProcessingService.class).setAction("pause"),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(pipeline.jobKind.equals("email")?"ClassEcho · Drafting email":"ClassEcho · Processing lecture").setContentText(pipeline.message)
            .setContentIntent(content).setOngoing(true).setOnlyAlertOnce(true)
            .setProgress(100,Math.max(0,pipeline.progress),pipeline.progress<0)
            .addAction(new Notification.Action.Builder(null,"Pause",pause).build()).build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(intent!=null && "pause".equals(intent.getAction())) { pipeline.cancel();return START_NOT_STICKY; }
        if(Build.VERSION.SDK_INT>=35) startForeground(ID,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING);
        else startForeground(ID,notification());
        if(wake==null) {
            wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"ClassEcho:processing");
            wake.acquire(6*60*60*1000L);
        }
        pipeline.startPending();handler.removeCallbacks(refresh);handler.post(refresh);
        return START_NOT_STICKY;
    }
    @Override public void onTimeout(int startId,int type) { pipeline.cancel();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf(); }
    @Override public void onDestroy() { handler.removeCallbacks(refresh);if(wake!=null && wake.isHeld())wake.release();super.onDestroy(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
