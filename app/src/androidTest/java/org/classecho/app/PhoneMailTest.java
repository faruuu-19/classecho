package org.classecho.app;
import android.test.InstrumentationTestCase;
import android.content.Context;
import org.json.*;
import java.io.*;
import java.time.*;

/** Fake Google transport only: these tests never contact Google or send real emails. */
public final class PhoneMailTest extends InstrumentationTestCase {
    Context context;PhoneMail mail;JSONObject content,roster;File audio;String id;
    final class FakeGoogle implements PhoneMail.Google {
        int uploads,sends,grants;boolean fail;String lastBody;
        public void ensureAccess(){}
        public JSONObject roster(String ignored){return roster;}
        public String upload(JSONObject payload,File file){uploads++;return "test-private-file";}
        public void grant(String file,String email){grants++;}
        public String send(String email,String subject,String body)throws Exception{if(fail)throw new IOException("Simulated uncertain network result");sends++;lastBody=body;return "message-"+sends;}
    }
    @Override protected void setUp()throws Exception{super.setUp();context=getInstrumentation().getTargetContext();context.deleteDatabase("phone-mail-test.db");mail=new PhoneMail(context,"phone-mail-test.db");
        roster=Db.obj("id","course1","name","CS","students",new JSONArray().put(Db.obj("email","one@example.edu","name","One")).put(Db.obj("email","two@example.edu","name","Two")),"missing_emails",0);
        String date=LocalDate.now().plusDays(10).toString();
        content=Db.obj("title","Stacks","course_id","course1","timezone","Asia/Karachi","email",Db.obj("subject","Stacks lecture","introduction","Dear students,","closing","Regards","summary","Stacks follow last in, first out.","format","english_summary_v1"),"tasks",new JSONArray().put(Db.obj("id","quiz1","title","Quiz","date",date,"time","17:00","offsets",new JSONArray().put(60))));
        audio=File.createTempFile("mail-test-",".wav",context.getCacheDir());try(FileOutputStream out=new FileOutputStream(audio)){out.write(new byte[64]);}
    }
    @Override protected void tearDown()throws Exception{if(id!=null){Db.Row row=mail.one("SELECT audio FROM draft WHERE id=?",id);if(!row.s("audio").isEmpty())new File(row.s("audio")).delete();}audio.delete();mail.close();context.deleteDatabase("phone-mail-test.db");super.tearDown();}
    String preview()throws Exception{id=mail.create("teacher@example.edu",content,roster).getString("id");return id;}
    void queue()throws Exception{preview();mail.attach("teacher@example.edu",id,audio);mail.queue("teacher@example.edu",id,roster);}
    public void testPreviewIsLocalAndDoesNotQueueMail()throws Exception{JSONObject preview=mail.create("teacher@example.edu",content,roster);id=preview.getString("id");assertTrue(preview.getString("email_preview").contains("Stacks follow last in"));assertEquals(0,mail.one("SELECT COUNT(*) n FROM job").n("n"));assertFalse(mail.work(account->new FakeGoogle()));}
    public void testSendPersistsSeparatesRemindersAndIsIdempotent()throws Exception{queue();mail.queue("teacher@example.edu",id,roster);assertEquals(4,mail.one("SELECT COUNT(*) n FROM job").n("n"));FakeGoogle google=new FakeGoogle();assertTrue(mail.work(account->google));assertTrue(mail.work(account->google));assertTrue(mail.work(account->google));assertFalse(mail.work(account->google));assertEquals(1,google.uploads);assertEquals(2,google.sends);assertEquals(2,google.grants);assertEquals(2,mail.counts(id,"recording").getInt("sent"));assertEquals(2,mail.counts(id,"reminder").getInt("pending"));assertTrue(google.lastBody.contains("https://drive.google.com/file/d/test-private-file/view"));}
    public void testUncertainSendIsNotRetried()throws Exception{queue();FakeGoogle google=new FakeGoogle();mail.work(account->google);google.fail=true;mail.work(account->google);assertEquals(1,mail.counts(id,"recording").getInt("uncertain"));google.fail=false;mail.work(account->google);assertFalse(mail.work(account->google));assertEquals(1,google.sends);}
    public void testChangedRosterRequiresNewPreview()throws Exception{preview();mail.attach("teacher@example.edu",id,audio);JSONObject changed=new JSONObject(roster.toString());changed.put("students",new JSONArray());try{mail.queue("teacher@example.edu",id,changed);fail("Changed recipients accepted");}catch(IOException expected){}assertEquals(0,mail.one("SELECT COUNT(*) n FROM job").n("n"));}
    public void testOtherAccountCannotSendOrReadDraft()throws Exception{preview();try{mail.draft(id,"other@example.edu");fail("Cross-account draft access");}catch(IOException expected){}assertEquals(0,mail.deliveries("other@example.edu").getJSONArray("deliveries").length());}
    public void testCancelPreventsUnsentJobs()throws Exception{queue();mail.cancel("teacher@example.edu",id);assertFalse(mail.work(account->new FakeGoogle()));assertEquals(4,mail.counts(id,"").getInt("cancelled"));}
}
