package org.classecho.app;
import android.app.*;
import android.app.job.*;
import android.content.*;
import android.os.Build;
import org.json.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Android persists and reschedules this network-constrained outbox across reboots. */
public final class MailDeliveryService extends JobService {
    static final AtomicBoolean running=new AtomicBoolean();private volatile boolean stopped;private final Map<String,DirectGoogle> clients=new HashMap<>();
    @Override public boolean onStartJob(JobParameters params){stopped=false;running.set(true);
        new Thread(()->{boolean retry=false;
            try(PhoneMail mail=new PhoneMail(this)){
                mail.recoverInterrupted();
                while(!stopped && mail.work(account->{synchronized(clients){return clients.computeIfAbsent(account,a->new DirectGoogle(this,a));}})){}
            }catch(DirectGoogle.AuthorizationNeeded error){notifyAuth(this);}catch(Exception error){retry=true;}
            finally{running.set(false);if(!stopped){jobFinished(params,retry);if(!retry)PhoneMail.schedule(this);}}
        },"phone-mail-delivery").start();return true;
    }
    @Override public boolean onStopJob(JobParameters params){stopped=true;synchronized(clients){for(DirectGoogle client:clients.values())client.cancel();}return true;}
    static void notifyAuth(Context context){
        Intent open=new Intent(context,MainActivity.class).putExtra("open_classroom",true);
        post(context,"mail_auth",1,"Connect Google to resume emails","Pending messages are saved on this phone.",open);
    }
    static void notifyResult(Context context,String id,String lecture,JSONObject counts){
        boolean allSent=counts.optInt("uncertain")==0&&counts.optInt("blocked_auth")==0;
        Intent open=new Intent(context,MainActivity.class).putExtra("open_deliveries",true);
        post(context,"mail_result:"+id,1,allSent?"Class emails sent":"Check email delivery",lecture+" · "+counts.optInt("sent")+" sent"+(allSent?"":" · Check Google Sent mail before retrying"),open);
    }
    private static void post(Context context,String tag,int id,String title,String text,Intent open){
        NotificationManager manager=context.getSystemService(NotificationManager.class);manager.createNotificationChannel(new NotificationChannel("mail_results","Email delivery",NotificationManager.IMPORTANCE_DEFAULT));
        if(Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)return;
        open.setData(android.net.Uri.parse("classecho://"+tag));PendingIntent tap=PendingIntent.getActivity(context,0,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        manager.notify(tag,id,new Notification.Builder(context,"mail_results").setSmallIcon(android.R.drawable.stat_notify_more).setContentTitle(title).setContentText(text).setContentIntent(tap).setAutoCancel(true).build());
    }
}
