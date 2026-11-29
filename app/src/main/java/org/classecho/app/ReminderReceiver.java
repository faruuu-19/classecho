package org.classecho.app;
import android.app.*;
import android.content.*;

public class ReminderReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context,Intent intent) {
        PendingResult result=goAsync();
        new Thread(()-> {
            Db db=new Db(context);
            try {
                if(!"org.classecho.REMIND".equals(intent.getAction())) { Reminders.reconcile(context,db); return; }
                Db.Row r=db.one("SELECT * FROM reminder WHERE id=?",intent.getLongExtra("id",0));
                Db.Row t=db.one("SELECT * FROM task WHERE id=?",r.n("task"));
                if(r.isEmpty() || !Reminders.approved(t) || t.n("revision")!=r.n("task_revision") || !r.s("state").equals("scheduled")) return;
                if(!Reminders.permitted(context)) { db.update("reminder",r.n("id"),"state","blocked_permission"); return; }
                Intent open=new Intent(context,MainActivity.class).putExtra("lecture",t.n("lecture"));
                PendingIntent tap=PendingIntent.getActivity(context,(int)r.n("id"),open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
                Notification n=new Notification.Builder(context,Reminders.CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(r.s("title")).setContentText(r.s("body")).setStyle(new Notification.BigTextStyle().bigText(r.s("body")))
                    .setContentIntent(tap).setAutoCancel(true).build();
                context.getSystemService(NotificationManager.class).notify((int)r.n("id"),n);
                db.update("reminder",r.n("id"),"state","fired");
            } finally { db.close(); result.finish(); }
        },"reminders").start();
    }
}
