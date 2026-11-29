package org.classecho.app;

import android.app.job.*;
import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import org.json.*;
import java.io.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Private, durable, per-account mail outbox. Only an explicit Send queues messages. */
final class PhoneMail extends SQLiteOpenHelper {
    interface Google {JSONObject roster(String id)throws Exception;String upload(JSONObject payload,File file)throws Exception;void grant(String file,String email)throws Exception;String send(String email,String subject,String body)throws Exception;void ensureAccess()throws Exception;}
    interface Factory {Google create(String account);}
    final Context context;
    PhoneMail(Context context){this(context,"phone-mail.db");}
    PhoneMail(Context context,String name){super(context,name,null,1);this.context=context.getApplicationContext();}
    @Override public void onCreate(SQLiteDatabase db){db.execSQL("CREATE TABLE draft(id TEXT PRIMARY KEY,account TEXT NOT NULL,state TEXT NOT NULL,payload TEXT NOT NULL,audio TEXT NOT NULL DEFAULT '',drive TEXT NOT NULL DEFAULT '',error TEXT NOT NULL DEFAULT '',created INTEGER NOT NULL)");db.execSQL("CREATE TABLE job(id INTEGER PRIMARY KEY,draft TEXT NOT NULL,email TEXT NOT NULL,kind TEXT NOT NULL,task TEXT NOT NULL,fire INTEGER NOT NULL,state TEXT NOT NULL DEFAULT 'pending',message TEXT NOT NULL DEFAULT '',error TEXT NOT NULL DEFAULT '',UNIQUE(draft,email,kind,task,fire))");db.execSQL("CREATE INDEX job_due ON job(state,fire)");}
    @Override public void onUpgrade(SQLiteDatabase db,int old,int next){}
    synchronized List<Db.Row> rows(String sql,Object...args){List<Db.Row> rows=new ArrayList<>();String[] values=new String[args.length];for(int i=0;i<args.length;i++)values[i]=String.valueOf(args[i]);try(Cursor c=getReadableDatabase().rawQuery(sql,values)){while(c.moveToNext()){Db.Row row=new Db.Row();for(int i=0;i<c.getColumnCount();i++)row.put(c.getColumnName(i),c.isNull(i)?null:c.getType(i)==Cursor.FIELD_TYPE_INTEGER?c.getLong(i):c.getString(i));rows.add(row);}}return rows;}
    Db.Row one(String sql,Object...args){List<Db.Row> all=rows(sql,args);return all.isEmpty()?new Db.Row():all.get(0);}
    synchronized void exec(String sql,Object...args){getWritableDatabase().execSQL(sql,args);}
    Db.Row draft(String id,String account)throws IOException {Db.Row row=one("SELECT * FROM draft WHERE id=? AND account=?",id,account);if(row.isEmpty())throw new IOException("This email belongs to a different account or no longer exists");return row;}
    static String day(String value){return value.isEmpty()?"Date not specified":LocalDate.parse(value).format(DateTimeFormatter.ofPattern("d MMMM uuuu",Locale.ENGLISH));}
    static String body(JSONObject payload,String link,JSONObject reminder)throws Exception {
        JSONObject email=payload.getJSONObject("email");StringBuilder text=new StringBuilder();
        if(reminder!=null)text.append("Dear students,\n\nThis is a reminder about the following confirmed date:\n\n").append(reminder.getString("title")).append("\nDate: ").append(day(reminder.getString("date"))).append(reminder.optString("time").isEmpty()?" (time not specified)":" at "+reminder.getString("time")).append("\nTimezone: ").append(payload.getString("timezone"));
        else {
            text.append("Important dates and events\n");JSONArray tasks=payload.getJSONArray("tasks");
            if(tasks.length()==0)text.append("No confirmed dates are included in this update.\n");
            for(int i=0;i<tasks.length();i++){JSONObject t=tasks.getJSONObject(i);text.append("- ").append(t.getString("title")).append(": ").append(day(t.getString("date"))).append(t.optString("time").isEmpty()?" (time not specified)":" at "+t.getString("time")).append('\n');}
            text.append("Timezone: ").append(payload.getString("timezone")).append("\n\n").append(email.getString("introduction")).append("\n\nLecture: ").append(payload.getString("title"));
            if(email.optString("format").equals("english_summary_v1"))text.append("\nLecture summary\n").append(email.getString("summary"));
            else {text.append("\nLecture transcript\n");JSONArray transcript=payload.optJSONArray("transcript");if(transcript!=null)for(int i=0;i<transcript.length();i++)text.append(transcript.getJSONObject(i).optString("text")).append('\n');}
        }
        return text.append("\n\nRecording: ").append(link).append("\n\n").append(email.getString("closing")).toString();
    }
    static JSONObject validate(JSONObject source,long now)throws Exception {
        JSONObject p=new JSONObject(source.toString());String title=p.optString("title").trim();if(title.isEmpty()||title.length()>200||title.contains("\r")||title.contains("\n"))throw new IOException("Enter a lecture title under 200 characters");
        ZoneId.of(p.getString("timezone"));JSONObject email=p.getJSONObject("email");
        for(String field:new String[]{"subject","introduction","closing","summary"}){String value=email.optString(field).trim();if(value.isEmpty()||value.contains("\u0000"))throw new IOException("Review a complete email before sending");if(field.equals("subject")&&(value.length()>200||value.contains("\r")||value.contains("\n")))throw new IOException("Email subject must be one line under 200 characters");}
        JSONArray tasks=p.getJSONArray("tasks");Set<String> seen=new HashSet<>();
        for(int i=0;i<tasks.length();i++){JSONObject task=tasks.getJSONObject(i);if(!seen.add(task.getString("id")))throw new IOException("Duplicate event ID");String taskTitle=task.getString("title");if(taskTitle.trim().isEmpty()||taskTitle.length()>600||taskTitle.contains("\r")||taskTitle.contains("\n"))throw new IOException("Enter a short event title on one line");String date=task.getString("date"),time=task.optString("time");if(!date.isEmpty())LocalDate.parse(date);if(!time.isEmpty()){LocalTime.parse(time);if(date.isEmpty())throw new IOException("An event time needs a confirmed date");}
            JSONArray offsets=task.optJSONArray("offsets");List<Integer> selected=new ArrayList<>();if(offsets!=null)for(int j=0;j<offsets.length();j++){int offset=offsets.getInt(j);if(offset<0||offset>525600||selected.size()>=4||(time.isEmpty()&&offset!=0&&offset!=1))throw new IOException("Invalid reminder interval");selected.add(offset);}
            if(date.isEmpty()&&!selected.isEmpty())throw new IOException("Confirm the event date before scheduling reminders");
            JSONArray fires=new JSONArray();if(!date.isEmpty())for(long fire:new LinkedHashSet<>(DateRules.reminders(date,time,p.getString("timezone"),selected)))if(fire>now)fires.put(fire);task.put("fires",fires);
        }
        return p;
    }
    JSONObject create(String account,JSONObject source,JSONObject roster)throws Exception {
        if(roster.getJSONArray("students").length()==0)throw new IOException("No student email addresses are available for this class");
        JSONObject payload=validate(source,System.currentTimeMillis());String id=UUID.randomUUID().toString();
        payload.put("course_id",roster.getString("id")).put("course_name",roster.getString("name")).put("students",roster.getJSONArray("students")).put("missing_emails",roster.optInt("missing_emails"));
        exec("INSERT INTO draft(id,account,state,payload,created) VALUES(?,?,'draft',?,?)",id,account,payload.toString(),System.currentTimeMillis());
        return new JSONObject(payload.toString()).put("id",id).put("email_preview",body(payload,"[Private recording link added after upload]",null));
    }
    void attach(String account,String id,File source)throws Exception {
        Db.Row draft=draft(id,account);if(!draft.s("state").equals("draft"))throw new IOException("This email was already queued");
        File folder=new File(context.getFilesDir(),"mail-audio");if(!folder.isDirectory()&&!folder.mkdirs())throw new IOException("Cannot prepare the recording");
        File target=new File(folder,id+".wav"),partial=new File(folder,id+".partial");
        try(InputStream in=new FileInputStream(source);OutputStream out=new FileOutputStream(partial)){ClassroomClient.copy(in,out);}
        if(!partial.renameTo(target))throw new IOException("Unable to save the recording for sending");exec("UPDATE draft SET audio=? WHERE id=? AND account=?",target.getAbsolutePath(),id,account);
    }
    void queue(String account,String id,JSONObject currentRoster)throws Exception {
        Db.Row row=draft(id,account);if(row.s("state").equals("queued")||row.s("state").equals("preparing"))return;
        if(!row.s("state").equals("draft"))throw new IOException("This email cannot be sent in its current state");
        JSONObject p=new JSONObject(row.s("payload"));if(!p.getJSONArray("students").toString().equals(currentRoster.getJSONArray("students").toString())||p.optInt("missing_emails")!=currentRoster.optInt("missing_emails"))throw new IOException("The class roster changed. Review a fresh email preview.");
        if(row.s("audio").isEmpty()||!new File(row.s("audio")).isFile())throw new IOException("Prepare the lecture recording first");
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();try{
            JSONArray students=p.getJSONArray("students"),tasks=p.getJSONArray("tasks");
            for(int i=0;i<students.length();i++){String email=students.getJSONObject(i).getString("email");exec("INSERT OR IGNORE INTO job(draft,email,kind,task,fire) VALUES(?,?,'recording','',0)",id,email);
                for(int j=0;j<tasks.length();j++){JSONObject task=tasks.getJSONObject(j);JSONArray fires=task.getJSONArray("fires");for(int k=0;k<fires.length();k++)if(fires.getLong(k)>System.currentTimeMillis())exec("INSERT OR IGNORE INTO job(draft,email,kind,task,fire) VALUES(?,?,'reminder',?,?)",id,email,task.getString("id"),fires.getLong(k));}
            }
            exec("UPDATE draft SET state='queued',error='' WHERE id=?",id);db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        schedule(context);
    }
    void cancel(String account,String id)throws Exception {Db.Row row=draft(id,account);exec("UPDATE job SET state='cancelled' WHERE draft=? AND state IN ('pending','blocked_auth')",id);exec("UPDATE draft SET state='cancelled' WHERE id=?",id);if(!row.s("audio").isEmpty())new File(row.s("audio")).delete();schedule(context);}
    void cancelAccount(String account){exec("UPDATE job SET state='cancelled' WHERE state IN ('pending','blocked_auth') AND draft IN (SELECT id FROM draft WHERE account=?)",account);exec("UPDATE draft SET state='cancelled' WHERE account=?",account);schedule(context);}
    JSONObject counts(String id,String kind)throws Exception {JSONObject counts=new JSONObject();for(Db.Row r:rows("SELECT state,COUNT(*) n FROM job WHERE draft=?"+(kind.isEmpty()?"":" AND kind=?")+" GROUP BY state",kind.isEmpty()?new Object[]{id}:new Object[]{id,kind}))counts.put(r.s("state"),r.n("n"));return counts;}
    JSONObject deliveries(String account)throws Exception {JSONArray out=new JSONArray();for(Db.Row row:rows("SELECT * FROM draft WHERE account=? ORDER BY created DESC LIMIT 50",account)){JSONObject p=new JSONObject(row.s("payload"));out.put(Db.obj("id",row.s("id"),"title",p.getString("title"),"course",p.getString("course_name"),"state",row.s("state"),"counts",counts(row.s("id"),""),"recording_counts",counts(row.s("id"),"recording"),"reminder_counts",counts(row.s("id"),"reminder"),"error",row.s("error")));}return Db.obj("deliveries",out);}
    int importLegacy(String account)throws Exception {
        File transfer=new File(context.getFilesDir(),"legacy-mail-transfer.json");if(!transfer.isFile())return 0;
        JSONObject document=new JSONObject(new String(java.nio.file.Files.readAllBytes(transfer.toPath()),java.nio.charset.StandardCharsets.UTF_8));
        if(document.optInt("version")!=1)throw new IOException("Unsupported previous-email transfer");
        if(document.optLong("expires")<System.currentTimeMillis())return 0;
        JSONArray drafts=document.getJSONArray("drafts"),receipt=new JSONArray();int imported=0;SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try {
            for(int i=0;i<drafts.length();i++){JSONObject old=drafts.getJSONObject(i);if(!account.equalsIgnoreCase(old.getString("account")))continue;
                String id="relay-"+old.getString("id");JSONObject payload=old.getJSONObject("payload");JSONArray jobs=old.getJSONArray("jobs"),students=payload.getJSONArray("students");Set<String> recipients=new HashSet<>();for(int j=0;j<students.length();j++)recipients.add(students.getJSONObject(j).getString("email"));
                exec("INSERT OR IGNORE INTO draft(id,account,state,payload,drive,created) VALUES(?,?,'queued',?,?,?)",id,account,payload.toString(),old.getString("drive"),old.getLong("created"));
                for(int j=0;j<jobs.length();j++){JSONObject job=jobs.getJSONObject(j);if(!recipients.contains(job.getString("email")))throw new IOException("A transferred recipient no longer matches the reviewed class");
                    exec("INSERT OR IGNORE INTO job(draft,email,kind,task,fire) VALUES(?,?,?,?,?)",id,job.getString("email"),job.getString("kind"),job.getString("task"),job.getLong("fire"));receipt.put(job.getLong("legacy_id"));imported++;
                }
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        File ack=new File(context.getFilesDir(),"legacy-mail-receipt.json");java.nio.file.Files.write(ack.toPath(),Db.obj("account",account,"jobs",receipt).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));return imported;
    }
    static void schedule(Context context){
        if(MailDeliveryService.running.get())return;
        try(PhoneMail mail=new PhoneMail(context)){JobScheduler scheduler=context.getSystemService(JobScheduler.class);Db.Row next=mail.one("SELECT MIN(j.fire) fire,COUNT(*) n FROM job j JOIN draft d ON d.id=j.draft WHERE j.state='pending' AND d.state IN ('queued','preparing')");if(next.n("n")==0){scheduler.cancel(4601);return;}
            long delay=Math.max(0,next.n("fire")-System.currentTimeMillis());
            JobInfo.Builder builder=new JobInfo.Builder(4601,new ComponentName(context,MailDeliveryService.class)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).setBackoffCriteria(30000,JobInfo.BACKOFF_POLICY_EXPONENTIAL);
            if(delay>0)builder.setMinimumLatency(delay);
            else if(android.os.Build.VERSION.SDK_INT>=31)builder.setExpedited(true);
            else if(android.os.Build.VERSION.SDK_INT>=28)builder.setImportantWhileForeground(true);
            if(scheduler.schedule(builder.build())==JobScheduler.RESULT_FAILURE){
                if(android.os.Build.VERSION.SDK_INT>=31)builder.setExpedited(false);
                scheduler.schedule(builder.build());
            }
        }catch(RuntimeException ignored){}
    }
    void recoverInterrupted(){exec("UPDATE job SET state='uncertain',error='Check Google Sent mail before resending' WHERE state='sending'");exec("UPDATE draft SET state='queued' WHERE state='preparing'");}
    void unblock(String account){exec("UPDATE job SET state='pending',error='' WHERE state='blocked_auth' AND draft IN (SELECT id FROM draft WHERE account=?)",account);schedule(context);}
    boolean work(Factory factory)throws Exception {
        Db.Row row=one("SELECT d.* FROM draft d WHERE d.state IN ('queued','preparing') AND EXISTS(SELECT 1 FROM job j WHERE j.draft=d.id AND j.state='pending' AND j.fire<=?) ORDER BY created LIMIT 1",System.currentTimeMillis());if(row.isEmpty())return false;
        Google google=factory.create(row.s("account"));String id=row.s("id");JSONObject payload=new JSONObject(row.s("payload"));
        try{google.ensureAccess();}catch(DirectGoogle.AuthorizationNeeded error){exec("UPDATE job SET state='blocked_auth',error='Connect Google again to resume sending' WHERE draft=? AND state='pending'",id);exec("UPDATE draft SET error='Connect Google again to resume sending' WHERE id=?",id);throw error;}
        if(row.s("drive").isEmpty()||row.s("state").equals("preparing")){
            exec("UPDATE draft SET state='preparing' WHERE id=? AND state!='cancelled'",id);
            try {
                JSONObject roster=google.roster(payload.getString("course_id"));if(!roster.getJSONArray("students").toString().equals(payload.getJSONArray("students").toString())||roster.optInt("missing_emails")!=payload.optInt("missing_emails")){exec("UPDATE job SET state='cancelled' WHERE draft=? AND state='pending'",id);exec("UPDATE draft SET state='cancelled',error='Class roster changed. Review a fresh preview.' WHERE id=?",id);return true;}
                String file=row.s("drive");if(file.isEmpty()){file=google.upload(payload,new File(row.s("audio")));exec("UPDATE draft SET drive=? WHERE id=?",file,id);}
                JSONArray students=payload.getJSONArray("students");for(int i=0;i<students.length();i++){if(draft(id,row.s("account")).s("state").equals("cancelled"))return true;google.grant(file,students.getJSONObject(i).getString("email"));}
                exec("UPDATE draft SET state='queued',error='' WHERE id=? AND state!='cancelled'",id);new File(row.s("audio")).delete();return true;
            }catch(Exception error){exec("UPDATE draft SET state='preparing',error='Recording preparation interrupted; waiting to retry' WHERE id=? AND state!='cancelled'",id);throw error;}
        }
        Db.Row job=one("SELECT * FROM job WHERE draft=? AND state='pending' AND fire<=? ORDER BY fire,id LIMIT 1",id,System.currentTimeMillis());if(job.isEmpty())return false;
        JSONObject task=null;JSONArray tasks=payload.getJSONArray("tasks");for(int i=0;i<tasks.length();i++)if(tasks.getJSONObject(i).getString("id").equals(job.s("task")))task=tasks.getJSONObject(i);
        String subject=task==null?payload.getJSONObject("email").getString("subject"):"Reminder: "+task.getString("title");String text=body(payload,"https://drive.google.com/file/d/"+row.s("drive")+"/view",task);
        // Persist before the external side effect. Uncertain sends are never retried automatically.
        synchronized(this){if(getWritableDatabase().update("job",Db.values("state","sending"),"id=? AND state='pending'",new String[]{Long.toString(job.n("id"))})==0)return true;}
        try {String message=google.send(job.s("email"),subject,text);exec("UPDATE job SET state='sent',message=? WHERE id=?",message,job.n("id"));}
        catch(Exception error){exec("UPDATE job SET state='uncertain',error='Check Google Sent mail before resending' WHERE id=?",job.n("id"));}
        if(job.s("kind").equals("recording")&&one("SELECT COUNT(*) n FROM job WHERE draft=? AND kind='recording' AND state IN ('pending','sending')",id).n("n")==0)MailDeliveryService.notifyResult(context,id,payload.getString("title"),counts(id,"recording"));
        return true;
    }
}
