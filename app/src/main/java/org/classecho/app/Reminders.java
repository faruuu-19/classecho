package org.classecho.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import org.json.*;
import java.time.*;
import java.util.*;

final class Reminders {
    static final String CHANNEL="deadlines";
    static boolean permitted(Context c) {
        NotificationManager n=c.getSystemService(NotificationManager.class); channel(c);
        return (Build.VERSION.SDK_INT<33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)
                && n.areNotificationsEnabled() && n.getNotificationChannel(CHANNEL).getImportance()!=NotificationManager.IMPORTANCE_NONE;
    }
    static void channel(Context c) { c.getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"Approved deadlines",NotificationManager.IMPORTANCE_DEFAULT)); }
    static void notifyUncertainDates(Context c,Db db,long lecture) {
        final String reviewChannel="date_review";
        NotificationManager manager=c.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(reviewChannel,"Date confirmation",NotificationManager.IMPORTANCE_DEFAULT));
        for(Db.Row removed:db.rows("SELECT id FROM task WHERE lecture=? AND state='duplicate'",lecture))manager.cancel("date_review",(int)removed.n("id"));
        if((Build.VERSION.SDK_INT>=33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
                || !manager.areNotificationsEnabled()) return;
        Db.Row l=db.lecture(lecture);
        LocalDate reference=Instant.ofEpochMilli(l.n("created")).atZone(ZoneId.of(l.s("tz"))).toLocalDate();
        android.content.SharedPreferences sent=c.getSharedPreferences("date_review",Context.MODE_PRIVATE);
        for(Db.Row task:db.tasks(lecture)) {
            if(!task.s("state").equals("draft")) continue;
            DateRules.Proposal proposal=DateRules.propose(task.s("due_phrase"),reference);
            if(!proposal.ambiguous && !proposal.dates.isEmpty() && task.s("conflict").isEmpty()) continue;
            String key="task:"+task.n("id"), signature=task.s("due_phrase")+"|"+task.s("quote")+"|"+task.n("source_rev");
            if(signature.equals(sent.getString(key,""))) continue;
            String question=proposal.dates.isEmpty()?"Which date did you mean? Tap to enter a date.":
                "Did you mean "+DateRules.display(proposal.dates.get(0))+"? Tap to confirm or change the date.";
            Intent intent=new Intent(c,MainActivity.class).setData(Uri.parse("classecho://date-review/"+task.n("id")))
                .putExtra("lecture",lecture).putExtra("review_task",task.n("id"));
            PendingIntent open=PendingIntent.getActivity(c,0,intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            manager.notify("date_review",(int)task.n("id"),new Notification.Builder(c,reviewChannel)
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(task.s("title"))
                .setContentText(question).setStyle(new Notification.BigTextStyle().bigText(question))
                .setContentIntent(open).setAutoCancel(true).build());
            sent.edit().putString(key,signature).apply();
        }
    }
    static PendingIntent alarm(Context c,long id) {
        Intent i=new Intent(c,ReminderReceiver.class).setAction("org.classecho.REMIND").setData(Uri.parse("classecho://reminder/"+id)).putExtra("id",id);
        return PendingIntent.getBroadcast(c,0,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    static boolean approved(Db.Row task) { return task.s("state").equals("approved") || task.s("state").equals("needs_recheck"); }
    static void approve(Context c,Db db,long taskId,String title,String date,String time,List<Integer> offsets,String reviewer,boolean confirmed) {
        if(!confirmed) throw new IllegalArgumentException("Check that you reviewed the source and date before confirming.");
        if(title.trim().isEmpty()) throw new IllegalArgumentException("Enter a task title.");
        Db.Row t=db.one("SELECT t.*,l.tz,l.revision AS current_rev FROM task t JOIN lecture l ON l.id=t.lecture WHERE t.id=?",taskId);
        if(t.isEmpty() || t.s("state").equals("stale") || t.s("state").equals("needs_recheck") || t.n("source_rev")!=t.n("current_rev")) throw new IllegalArgumentException("Refresh the evidence from the corrected transcript before approving.");
        if(!date.isEmpty()) LocalDate.parse(date); if(!time.isEmpty()) LocalTime.parse(time);
        if(date.isEmpty() && (!time.isEmpty() || !offsets.isEmpty())) throw new IllegalArgumentException("A confirmed date is required for reminders.");
        if(offsets.size()>4) throw new IllegalArgumentException("Choose at most four reminders.");
        for(int offset:offsets) if(offset<0 || (time.isEmpty() && offset!=0 && offset!=1)) throw new IllegalArgumentException("Invalid reminder offset");
        List<Long> fire=DateRules.reminders(date,time,t.s("tz"),offsets);
        final long rev=t.n("revision")+1; final JSONArray selected=new JSONArray(offsets);
        db.transaction(()-> {
            db.cancelReminders(taskId);
            db.update("task",taskId,"title",title.trim(),"date",date,"time",time,"time_source",time.isEmpty()?"none":time.equals(DateRules.time(t.s("quote")))?"stated":"user_selected",
                "revision",rev,"source_rev",t.n("current_rev"),"reviewer",reviewer.trim(),"approved_at",System.currentTimeMillis(),"state","approved","offsets",selected);
            for(long at:fire) {
                long id=db.add("reminder","task",taskId,"task_revision",rev,"fire",at,"title",title.trim(),"body","Due "+date+(time.isEmpty()?" (time not stated)":" "+time)+" · "+t.s("tz"),"state",at<=System.currentTimeMillis()?"skipped_past":"schedule_pending");
                if(at>System.currentTimeMillis()) db.add("outbox","reminder",id,"op","schedule");
            }
        });
        reconcile(c,db);
    }
    static synchronized void reconcile(Context c,Db db) {
        channel(c); AlarmManager manager=c.getSystemService(AlarmManager.class);
        // Cancellation first; each PendingIntent has a deterministic URI and retries replace it.
        for(Db.Row op:db.rows("SELECT * FROM outbox WHERE op='cancel' AND state='pending' AND attempts<5 ORDER BY id")) {
            Db.Row r=db.one("SELECT * FROM reminder WHERE id=?",op.n("reminder"));
            try {
                if(op.s("op").equals("cancel")) { manager.cancel(alarm(c,r.n("id"))); c.getSystemService(NotificationManager.class).cancel((int)r.n("id")); db.update("reminder",r.n("id"),"state","cancelled","error",""); }
                db.update("outbox",op.n("id"),"state","done","error","");
            } catch(Exception e) { db.update("outbox",op.n("id"),"attempts",op.n("attempts")+1,"error",e.toString()); db.update("reminder",r.n("id"),"error",e.toString()); }
        }
        boolean permission=permitted(c); long now=System.currentTimeMillis();
        for(Db.Row r:db.rows("SELECT * FROM reminder WHERE state NOT IN ('cancelled','cancel_pending','fired','time_passed','skipped_past')")) {
            Db.Row task=db.one("SELECT * FROM task WHERE id=?",r.n("task"));
            if(task.isEmpty() || !approved(task) || task.n("revision")!=r.n("task_revision")) {
                manager.cancel(alarm(c,r.n("id"))); db.update("reminder",r.n("id"),"state","cancelled"); continue;
            }
            if(r.n("fire")<=now) { db.update("reminder",r.n("id"),"state","time_passed"); continue; }
            if(!permission) { manager.cancel(alarm(c,r.n("id"))); db.update("reminder",r.n("id"),"state","blocked_permission"); continue; }
            Db.Row op=db.one("SELECT * FROM outbox WHERE reminder=? AND op='schedule'",r.n("id"));
            if(op.n("attempts")>=5) { db.update("reminder",r.n("id"),"state","failed","error",op.s("error")); continue; }
            try {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,r.n("fire"),alarm(c,r.n("id")));
                db.update("reminder",r.n("id"),"state","scheduled","error","");
                if(!op.isEmpty()) db.update("outbox",op.n("id"),"state","done","error","");
            } catch(Exception e) {
                db.update("reminder",r.n("id"),"state","failed","error",e.toString());
                if(!op.isEmpty()) db.update("outbox",op.n("id"),"state","pending","attempts",op.n("attempts")+1,"error",e.toString());
            }
        }
        db.exec("UPDATE outbox SET state='done' WHERE op='schedule' AND state='pending' AND reminder IN (SELECT id FROM reminder WHERE state IN ('cancelled','fired','time_passed','skipped_past'))");
    }
}
