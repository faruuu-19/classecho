package org.classecho.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** The phone keeps a revocable relay session, never Google's client secret or refresh token. */
final class ClassroomClient {
    private final Context context;
    private final SharedPreferences prefs;
    private DirectGoogle google;
    ClassroomClient(Context context){this.context=context.getApplicationContext();prefs=context.getSharedPreferences("classroom",0);}
    String server(){return "https://www.googleapis.com";}
    boolean configured(){return true;}
    boolean connected(){return !prefs.getString("native_account","").isEmpty();}
    String email(){return prefs.getString("native_account","");}
    boolean pending(){return false;}
    String courseId(){return connected()?prefs.getString("course_id",""):"";}
    String courseName(){return prefs.getString("course_name","");}
    void chooseCourse(String id,String name){prefs.edit().putString("course_id",id).putString("course_name",name).apply();}
    void clear(){google=null;prefs.edit().remove("native_account").remove("email").remove("session").remove("pair").remove("course_id").remove("course_name").apply();}
    void cancelRequest(){if(google!=null)google.cancel();}
    com.google.android.gms.tasks.Task<com.google.android.gms.auth.api.identity.AuthorizationResult> authorize(){return DirectGoogle.authorize(context,"",true);}
    JSONObject accept(com.google.android.gms.auth.api.identity.AuthorizationResult result)throws Exception {
        DirectGoogle chosen=new DirectGoogle(context,"");JSONObject profile=chosen.identify(result);String account=profile.getString("email");
        if(!account.equalsIgnoreCase(prefs.getString("email",email())))prefs.edit().remove("course_id").remove("course_name").apply();
        prefs.edit().putString("native_account",account).putString("email",account).remove("session").remove("pair").remove("endpoint").remove("server").apply();google=new DirectGoogle(context,account);
        int imported;try(PhoneMail mail=new PhoneMail(context)){imported=mail.importLegacy(account);mail.unblock(account);}return Db.obj("status","connected","email",account,"imported_reminders",imported);
    }
    private DirectGoogle api()throws IOException{if(!connected())throw new IOException("Connect your Google teaching account first");if(google==null)google=new DirectGoogle(context,email());return google;}
    JSONObject upload(String id,File file)throws Exception{try(PhoneMail mail=new PhoneMail(context)){mail.attach(email(),id,file);}return Db.obj("status","prepared");}
    JSONObject call(String method,String path,JSONObject data)throws Exception {
        if(path.equals("/classes")){
            JSONArray courses=api().classes();for(int i=0;i<courses.length();i++){JSONObject course=courses.getJSONObject(i);course.put("archived",course.optString("courseState").equals("ARCHIVED"));}return Db.obj("classes",courses);
        }
        if(path.equals("/class/lookup"))return api().roster(data.getString("course_id"));
        try(PhoneMail mail=new PhoneMail(context)){
            if(path.equals("/drafts")&&method.equals("POST"))return mail.create(email(),data,api().roster(data.getString("course_id")));
            if(path.equals("/deliveries"))return mail.deliveries(email());
            if(path.startsWith("/drafts/")){String[] parts=path.split("/");if(parts.length!=4)throw new IOException("Invalid email action");String id=parts[2];Db.Row row=mail.draft(id,email());
                if(parts[3].equals("cancel")){mail.cancel(email(),id);return Db.obj("status","cancelled");}
                if(parts[3].equals("send")){JSONObject payload=new JSONObject(row.s("payload"));mail.queue(email(),id,api().roster(payload.getString("course_id")));return Db.obj("status","queued","id",id);}
            }
            if(path.equals("/logout"))return Db.obj("status","signed_out");
            if(path.equals("/disconnect")){
                com.google.android.gms.tasks.Tasks.await(com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(context).revokeAccess(com.google.android.gms.auth.api.identity.RevokeAccessRequest.builder().setAccount(new android.accounts.Account(email(),"com.google")).setScopes(DirectGoogle.scopes()).build()),45,java.util.concurrent.TimeUnit.SECONDS);
                mail.cancelAccount(email());return Db.obj("status","disconnected");
            }
        }
        throw new IOException("Unknown Classroom action");
    }
    static void copy(InputStream in,OutputStream out) throws IOException {byte[] block=new byte[256*1024];int n;while((n=in.read(block))!=-1)out.write(block,0,n);}
    static JSONObject content(Db db,long lecture) throws Exception {
        JSONObject content=emailContent(db,lecture);
        // Unconfirmed draft tasks are excluded from the export payload. Only
        // drafts that still carry a real human-decision flag (stale evidence,
        // conflicts) block sending so a stale deadline cannot leak out.
        JSONArray drafts=content.getJSONArray("date_drafts");
        for(int i=0;i<drafts.length();i++){
            JSONObject d=drafts.getJSONObject(i);
            if(d.optString("state").equals("stale")||!d.optString("conflict").isEmpty())
                throw new IOException("Review or exclude the detected dates in the Email tab before sending.");
        }
        Exports.requireApproved(db,lecture);return content;
    }
    static JSONObject emailContent(Db db,long lecture) throws Exception {
        Db.Row l=db.lecture(lecture);JSONArray notes=new JSONArray(),tasks=new JSONArray(),transcript=new JSONArray(),dateDrafts=new JSONArray(),eventSources=new JSONArray(),noteSources=new JSONArray();
        JSONArray saved=Db.array(l.s("notes"));for(int i=0;i<saved.length();i++)notes.put(saved.getJSONObject(i).optString("text"));
        for(int i=0;l.n("notes_rev")==l.n("revision") && i<saved.length();i++){JSONObject note=saved.getJSONObject(i);noteSources.put(Db.obj("id",note.optLong("segment"),"text",note.optString("text"),"origin",note.optString("origin")));}
        for(Db.Row t:db.tasks(lecture)) if(t.s("state").equals("approved"))tasks.put(Db.obj("id",Long.toString(t.n("id")),"title",t.s("title"),"date",t.s("date"),"time",t.s("time"),"offsets",Db.array(t.s("offsets")),"state",t.s("state"),"due_phrase",t.s("due_phrase")));
        for(Db.Row t:db.tasks(lecture)) if(!t.s("state").equals("approved") && !t.s("state").equals("rejected"))
            dateDrafts.put(Db.obj("id",t.n("id"),"title",t.s("title"),"due_phrase",t.s("due_phrase"),"date",t.s("date"),"time",t.s("time"),"state",t.s("state")));
        for(Db.Row t:db.tasks(lecture)) {
            JSONArray ids=Db.array(t.s("segment_ids"));StringBuilder evidence=new StringBuilder();
            for(int i=0;i<ids.length();i++){Db.Row source=db.one("SELECT text FROM segment WHERE id=? AND lecture=?",ids.optLong(i),lecture);
                if(!source.isEmpty()){if(evidence.length()>0)evidence.append('\n');evidence.append(source.s("text"));}}
            eventSources.put(Db.obj("id",t.n("id"),"title",t.s("title"),"due_phrase",t.s("due_phrase"),"date",t.s("date"),"time",t.s("time"),"quote",evidence.toString(),"source_ids",ids));
        }
        for(Db.Row segment:db.segments(lecture))transcript.put(Db.obj("id",segment.n("id"),"start_ms",segment.n("start_ms"),"end_ms",segment.n("end_ms"),"text",RomanUrdu.display(segment.s("text"))));
        long duration=db.one("SELECT COALESCE(SUM(bytes),0)/32 AS duration FROM part WHERE lecture=?",lecture).n("duration");
        java.time.ZonedDateTime start=java.time.Instant.ofEpochMilli(l.n("created")).atZone(java.time.ZoneId.of(l.s("tz")));
        return Db.obj("title",l.s("title"),"notes",notes,"tasks",tasks,"timezone",l.s("tz"),"transcript",transcript,
            "note_sources",noteSources,"date_drafts",dateDrafts,"event_sources",eventSources,"lecture_id",lecture,"revision",l.n("revision"),"course_name",l.s("course_name"),"lecture_date",start.toLocalDate().toString(),
            "start_time",start.toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")),
            "end_time",start.plusNanos(duration*1000000L).toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")));
    }
    static File recording(Context context,Db db,long lecture) throws Exception {
        List<Db.Row> parts=db.rows("SELECT * FROM part WHERE lecture=? ORDER BY base_ms,id",lecture);long total=0;
        for(Db.Row p:parts){File f=new File(p.s("path"));if(!f.isFile() || f.length()!=p.n("bytes") || f.length()%2!=0)throw new IOException("A recording part is missing or incomplete");total+=f.length();}
        if(total==0 || total>1_999_999_956L)throw new IOException("Recording must be under 2 GB");
        File output=File.createTempFile("class-email-",".wav",context.getCacheDir());
        try(OutputStream out=new BufferedOutputStream(new FileOutputStream(output))){
            java.nio.ByteBuffer header=java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            header.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt((int)total+36).put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short)1).putShort((short)1).putInt(16000).putInt(32000).putShort((short)2).putShort((short)16).put("data".getBytes(StandardCharsets.US_ASCII)).putInt((int)total);out.write(header.array());
            for(Db.Row p:parts)try(InputStream in=new FileInputStream(p.s("path"))){copy(in,out);}
        }catch(Exception e){output.delete();throw e;}return output;
    }
}
