package org.classecho.app;
import android.test.InstrumentationTestCase;
import android.content.Context;
import org.classecho.llm.LocalLlm;
import org.json.*;
import java.io.*;
import java.time.*;
import java.util.*;

public class WorkflowTest extends InstrumentationTestCase {
    private Context context; private Db db; private long lecture,part,window,segment;
    @Override protected void setUp() throws Exception {
        super.setUp(); context=getInstrumentation().getTargetContext(); context.deleteDatabase("classecho-test.db"); db=new Db(context,"classecho-test.db");
        lecture=db.add("lecture","title","Algorithms","created",Instant.parse("2026-11-25T04:00:00Z").toEpochMilli(),"tz","Asia/Karachi");
        part=db.add("part","lecture",lecture,"path","test.pcm","base_ms",0,"state","closed");
        window=db.add("window","lecture",lecture,"part",part,"idx",0,"start_sample",0,"end_sample",16000,"base_ms",0,"silent",0,"state","done");
        segment=db.add("segment","lecture",lecture,"window",window,"part",part,"idx",0,"start_ms",0,"end_ms",1000,"offset_ms",0,"text","Assignment 2 is due Friday","original","Assignment 2 is due Friday");
    }
    @Override protected void tearDown() throws Exception {
        for(Db.Row r:db.rows("SELECT * FROM reminder")) {context.getSystemService(android.app.AlarmManager.class).cancel(Reminders.alarm(context,r.n("id")));context.getSystemService(android.app.NotificationManager.class).cancel((int)r.n("id"));}
        db.close(); context.deleteDatabase("classecho-test.db"); super.tearDown();
    }
    private long task() { return db.add("task","lecture",lecture,"taskkey","assignment:2","title","Assignment 2","quote","Assignment 2 is due Friday","segment_ids",new JSONArray().put(segment),"source_rev",1,"due_phrase","Friday","origin","rule_based_fallback"); }
    public void testDuplicateEventsMergeButDistinctDatesAndKindsRemain() throws Exception {
        long first=task();db.update("task",first,"due_phrase","January 13 2027");
        long second=db.add("task","lecture",lecture,"taskkey","llm-copy","title","Assignment 2 deadline","quote","Assignment 2 is due January 13 2027","segment_ids",new JSONArray().put(segment),"source_rev",1,"due_phrase","January 13 2027","origin","llm");
        long reminder=db.add("reminder","task",second,"task_revision",1,"fire",2000000000000L,"title","Assignment","body","Due");
        db.add("task","lecture",lecture,"taskkey","quiz","title","Quiz","quote","Quiz January 13 2027","segment_ids",new JSONArray().put(segment),"source_rev",1,"due_phrase","January 13 2027","origin","llm");
        db.add("task","lecture",lecture,"taskkey","assignment-later","title","Assignment 2","quote","Assignment 2 January 14 2027","segment_ids",new JSONArray().put(segment),"source_rev",1,"due_phrase","January 14 2027","origin","llm");
        assertEquals(3,db.tasks(lecture).size());
        assertEquals("duplicate",db.one("SELECT * FROM task WHERE id=?",second).s("state"));
        assertEquals("cancel_pending",db.one("SELECT * FROM reminder WHERE id=?",reminder).s("state"));
        assertEquals(3,db.tasks(lecture).size());
    }
    public void testReviewedEventSurvivesDuplicateDraft() throws Exception {
        long original=task();db.update("task",original,"due_phrase","January 13 2027");
        long reviewed=db.add("task","lecture",lecture,"taskkey","reviewed-copy","title","Assignment 2","quote","Assignment 2 is due January 13 2027","segment_ids",new JSONArray().put(segment),"source_rev",1,"due_phrase","January 13 2027","date","2027-01-13","state","approved","origin","llm");
        assertEquals(1,db.tasks(lecture).size());assertEquals(reviewed,db.tasks(lecture).get(0).n("id"));
        assertEquals("approved",db.tasks(lecture).get(0).s("state"));
    }
    public void testScannerRepairsOldFallbackCandidates() throws Exception {
        db.update("segment",segment,"text","Today we will be discussing stacks. Your quiz is on three December twenty twenty six, and your programming assignment is due on December seven twenty twenty six at five P M.");
        long obsolete=db.add("task","lecture",lecture,"taskkey","old-today","title","Today we will be discussing stacks.","quote","Today we will be discussing stacks.","segment_ids",new JSONArray().put(segment),"source_rev",1,"due_phrase","Today","origin","rule_based_fallback");
        new Pipeline(null,db).scanTasks(lecture);
        assertEquals(2,db.tasks(lecture).size());assertEquals("duplicate",db.one("SELECT * FROM task WHERE id=?",obsolete).s("state"));
        Db.Row assignment=db.one("SELECT * FROM task WHERE lecture=? AND taskkey='assignment'",lecture);
        assertEquals("17:00",DateRules.propose(assignment.s("due_phrase"),LocalDate.of(2026,11,27)).time);
        new Pipeline(null,db).scanTasks(lecture);assertEquals(2,db.tasks(lecture).size());
    }
    public void testNotesRecoveryRetainsRealCitationsAndRejectsInventedSources() throws Exception {
        Db.Row source=new Db.Row();source.put("id",73L);source.put("text","A stack follows last in, first out. Push adds an item to the top.");
        JSONObject raw=Db.obj("summary","Stacks follow last in, first out; push adds an item to the top.","source_ids",new JSONArray().put(73),"events",new JSONArray());
        JSONObject notes=NotesGenerator.validate(raw.toString(),Arrays.asList(source));
        assertEquals("llm",notes.getString("origin"));assertEquals(source.s("text"),notes.getJSONArray("notes").getJSONObject(0).getString("quote"));
        raw.put("source_ids",new JSONArray().put(999));try{NotesGenerator.validate(raw.toString(),Arrays.asList(source));fail("Invented citation accepted");}catch(IOException expected){}
    }
    public void testSpokenTimeDoesNotRejectGroundedGeneratedProse() throws Exception {
        JSONArray sources=new JSONArray().put(Db.obj("id",73,"text","Your programming assignment is due on December seven twenty twenty six at five P M."));
        JSONObject output=Db.obj("summary","The programming assignment is due on December 7, 2026 at 5 PM.","source_ids",new JSONArray().put(73),"events",new JSONArray());
        EmailGenerator.validate(output.toString(),sources,new JSONArray(),false);
        output.put("summary","The programming assignment is due on December 7, 2026 at 5:00 PM.");
        EmailGenerator.validate(output.toString(),sources,new JSONArray(),false);
        output.put("summary","The programming assignment is due on December 7, 2026 at 17:00.");
        EmailGenerator.validate(output.toString(),sources,new JSONArray(),false);
        output.put("summary","The programming assignment is due on December 7, 2026 at 6 PM.");
        try{EmailGenerator.validate(output.toString(),sources,new JSONArray(),false);fail("Unsupported time accepted");}catch(IOException expected){}
    }
    public void testValidatedSummaryCacheAvoidsAnotherModelPass() throws Exception {
        JSONArray sources=new JSONArray().put(Db.obj("id",900000073,"text","A stack follows last in, first out."));
        JSONObject output=Db.obj("summary","Stacks follow last in, first out.","source_ids",new JSONArray().put(900000073),"events",new JSONArray());
        String key="v1:"+Models.llmId(context)+":"+EmailDraft.key(Db.obj("transcript",sources));
        android.content.SharedPreferences cache=context.getSharedPreferences("grounded_summaries",0);
        try{cache.edit().putString(key,output.toString()).commit();
            assertEquals(output.getString("summary"),EmailGenerator.summarize(0,sources,context).getString("summary"));
        }finally{cache.edit().remove(key).commit();}
    }
    public void testCombinedEvidenceKeepsIndividualEventTypes() throws Exception {
        String quote="Your quiz is December 3 and your programming assignment is due December 7.";
        JSONArray events=new JSONArray().put(Db.obj("id",1,"title","quiz","quote",quote)).put(Db.obj("id",2,"title","assignment","quote",quote));
        JSONObject result=Db.obj("summary","","source_ids",new JSONArray(),"events",new JSONArray().put(Db.obj("id",1,"title","Quiz")).put(Db.obj("id",2,"title","Programming assignment")));
        EmailGenerator.validate(result.toString(),new JSONArray(),events,true);
        result.getJSONArray("events").getJSONObject(1).put("title","Quiz and programming assignment due dates");
        try{EmailGenerator.validate(result.toString(),new JSONArray(),events,true);fail("Combined event heading accepted for an individual target");}catch(IOException expected){}
    }
    public void testGroundedRomanUrduAnnouncementWithoutFallbackKeyword() throws Exception {
        Db.Row source=new Db.Row(); source.put("id",7L);source.put("text","Kal tak apna kaam de dena.");
        JSONObject task=Db.obj("title","Hand in class work","quote","Kal tak apna kaam de dena.","segment",7,"due_phrase","Kal tak");
        JSONObject result=Db.obj("notes",new JSONArray(),"tasks",new JSONArray().put(task));
        assertEquals(1,Pipeline.validate(result.toString(),Arrays.asList(source)).getJSONArray("tasks").length());
        task.put("quote","Submit on Friday.");
        try {Pipeline.validate(result.toString(),Arrays.asList(source));fail("Invented evidence accepted");}catch(IOException expected){}
    }
    public void testModelDateWordingUsesSourceEvidence() throws Exception {
        Db.Row source=new Db.Row();source.put("id",7L);source.put("text","Assignment is due tomorrow at five P M.");
        JSONObject task=Db.obj("title","Submit assignment","quote",source.s("text"),"segment",7,"due_phrase","tomorrow at 5 PM");
        JSONObject result=Db.obj("notes",new JSONArray(),"tasks",new JSONArray().put(task));
        JSONObject checked=Pipeline.validate(result.toString(),Arrays.asList(source)).getJSONArray("tasks").getJSONObject(0);
        assertEquals(source.s("text"),checked.getString("due_phrase"));
        assertEquals("tomorrow at 5 PM",checked.getString("model_due_phrase"));
        task.put("due_phrase","next Friday");
        checked=Pipeline.validate(result.toString(),Arrays.asList(source)).getJSONArray("tasks").getJSONObject(0);
        assertEquals("An unsupported model date must not replace source wording",source.s("text"),checked.getString("due_phrase"));
    }
    public void testNormalizedDateIsGroundedWithoutRejectingTask() throws Exception {
        Db.Row source=new Db.Row(); source.put("id",7L); source.put("text","Assignment is due January 13 2027.");
        JSONObject task=Db.obj("title","Submit assignment","quote",source.s("text"),"segment",7,"due_phrase","January 13 2027","due_date","13-01-2027");
        JSONObject result=Db.obj("notes",new JSONArray(),"tasks",new JSONArray().put(task));
        JSONObject checked=Pipeline.validate(result.toString(),Arrays.asList(source)).getJSONArray("tasks").getJSONObject(0);
        assertEquals("13-01-2027",checked.getString("due_date"));
        task.put("due_date","14-01-2027");
        checked=Pipeline.validate(result.toString(),Arrays.asList(source)).getJSONArray("tasks").getJSONObject(0);
        assertEquals("",checked.getString("due_date"));
        source.put("text","Assignment is due January 13."); task.put("quote",source.s("text")); task.put("due_phrase","January 13"); task.put("due_date","13-01-2027");
        checked=Pipeline.validate(result.toString(),Arrays.asList(source)).getJSONArray("tasks").getJSONObject(0);
        assertEquals("Missing year must not be invented","",checked.getString("due_date"));
    }
    public void testAmbiguousDateNotification() throws Exception {
        long original=task(), id=900000001L;
        db.exec("UPDATE task SET id=?,due_phrase=? WHERE id=?",id,"next Friday",original);
        android.app.NotificationManager manager=context.getSystemService(android.app.NotificationManager.class);
        android.content.SharedPreferences prefs=context.getSharedPreferences("date_review",Context.MODE_PRIVATE);
        String key="task:"+id; prefs.edit().remove(key).commit();
        try {
            Reminders.notifyUncertainDates(context,db,lecture);
            android.service.notification.StatusBarNotification found=null;
            for(int attempt=0;attempt<20 && found==null;attempt++) {
                for(android.service.notification.StatusBarNotification n:manager.getActiveNotifications())
                    if(n.getId()==(int)id && "date_review".equals(n.getTag())) found=n;
                if(found==null) Thread.sleep(100);
            }
            assertNotNull("Ambiguous deadline should notify",found);
            assertTrue(found.getNotification().extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString().contains("Did you mean 27-11-2026?"));
            assertNotNull(found.getNotification().contentIntent);
            assertEquals("draft",db.one("SELECT * FROM task WHERE id=?",id).s("state"));
            assertEquals(0,db.one("SELECT COUNT(*) AS n FROM reminder").n("n"));
            long posted=found.getPostTime();
            Reminders.notifyUncertainDates(context,db,lecture);
            for(android.service.notification.StatusBarNotification n:manager.getActiveNotifications())
                if(n.getId()==(int)id && "date_review".equals(n.getTag())) assertEquals(posted,n.getPostTime());
            manager.cancel("date_review",(int)id);
            db.update("task",id,"due_phrase","13-01-2027");
            Reminders.notifyUncertainDates(context,db,lecture);
            for(android.service.notification.StatusBarNotification n:manager.getActiveNotifications())
                assertFalse("Clear dates must not notify",n.getId()==(int)id && "date_review".equals(n.getTag()));
        } finally { manager.cancel("date_review",(int)id); prefs.edit().remove(key).commit(); }
    }
    public void testClassroomExportRequiresReview() throws Exception {
        try {ClassroomClient.content(db,lecture);fail("Unreviewed lecture shared");} catch(IOException expected) {}
        db.update("lecture",lecture,"status","analyzed","reviewed_rev",1,"notes_rev",1,"notes",new JSONArray().put(Db.obj("text","Reviewed note")));
        long id=task();
        JSONObject payload=ClassroomClient.content(db,lecture);
        assertEquals(0,payload.getJSONArray("tasks").length());
        db.update("task",id,"state","approved","date","2027-01-13","offsets",new JSONArray().put(60));
        assertEquals(1,ClassroomClient.content(db,lecture).getJSONArray("tasks").length());
        db.update("task",id,"state","needs_recheck");
        assertEquals(0,ClassroomClient.content(db,lecture).getJSONArray("tasks").length());
        db.update("lecture",lecture,"revision",2);
        try {ClassroomClient.content(db,lecture);fail("Changed lecture shared");} catch(IOException expected) {}
    }
    public void testClassroomRecordingPreservesAudio() throws Exception {
        File source=File.createTempFile("class-test-",".pcm",context.getCacheDir());File wav=null;
        try {
            try(OutputStream out=new FileOutputStream(source)){out.write(new byte[]{1,2,3,4});}
            db.update("part",part,"path",source.getAbsolutePath(),"bytes",4);
            wav=ClassroomClient.recording(context,db,lecture);
            byte[] bytes=java.nio.file.Files.readAllBytes(wav.toPath());
            assertEquals(48,bytes.length);assertEquals("RIFF",new String(bytes,0,4,java.nio.charset.StandardCharsets.US_ASCII));
            assertEquals("WAVE",new String(bytes,8,4,java.nio.charset.StandardCharsets.US_ASCII));
            assertEquals(4,java.nio.ByteBuffer.wrap(bytes,40,4).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt());
            assertEquals(1,bytes[44]);assertEquals(4,bytes[47]);
        } finally {source.delete();if(wav!=null)wav.delete();}
    }
    public void testApprovalRequiredBeforeReminder() {
        long id=task();
        try { Reminders.approve(context,db,id,"Assignment 2",LocalDate.now().plusDays(2).toString(),"10:00",Arrays.asList(60),"Teacher",false); fail("Unconfirmed task should be rejected"); } catch(IllegalArgumentException expected) {}
        assertEquals(0,db.one("SELECT COUNT(*) AS n FROM reminder").n("n"));
        Reminders.approve(context,db,id,"Assignment 2",LocalDate.now().plusDays(2).toString(),"10:00",Arrays.asList(60),"Teacher",true);
        assertEquals("approved",db.one("SELECT * FROM task WHERE id=?",id).s("state"));
        assertEquals(1,db.one("SELECT COUNT(*) AS n FROM reminder").n("n"));
    }
    public void testCheckboxConfirmationDoesNotRequireReviewerName() {
        long id=task();String date=LocalDate.now().plusDays(2).toString();
        try {Reminders.approve(context,db,id,"Displayed event",date,"",Collections.emptyList(),"",false);fail("Checkbox confirmation is required");}catch(IllegalArgumentException expected){}
        assertEquals("draft",db.one("SELECT * FROM task WHERE id=?",id).s("state"));
        Reminders.approve(context,db,id,"Displayed event",date,"",Collections.emptyList(),"",true);
        Db.Row saved=db.one("SELECT * FROM task WHERE id=?",id);
        assertEquals("approved",saved.s("state"));assertEquals("Displayed event",saved.s("title"));assertEquals(date,saved.s("date"));assertEquals("",saved.s("reviewer"));
        assertEquals(0,db.one("SELECT COUNT(*) AS n FROM reminder").n("n"));
    }
    public void testInlineEmailReviewUnblocksSharingAndSourceEditRevokesIt() throws Exception {
        db.update("lecture",lecture,"status","analyzed","notes_rev",1);
        try {ClassroomClient.content(db,lecture);fail("Unreviewed notes must not be shared");}catch(IOException expected){}
        try {Exports.confirmReview(db,lecture,false);fail("Checkbox is required");}catch(IOException expected){}
        assertEquals(0,db.lecture(lecture).n("reviewed_rev"));
        Exports.confirmReview(db,lecture,true);
        assertEquals(1,db.lecture(lecture).n("reviewed_rev"));
        assertEquals("Algorithms",ClassroomClient.content(db,lecture).getString("title"));
        db.editSegment(segment,"A corrected transcript");
        try {ClassroomClient.content(db,lecture);fail("A changed source must be reviewed again");}catch(IOException expected){}
        assertEquals(0,db.one("SELECT COUNT(*) AS n FROM reminder").n("n"));
    }
    public void testEditApprovedEvidenceKeepsReminders() {
        long id=task(); Reminders.approve(context,db,id,"Assignment 2",LocalDate.now().plusDays(2).toString(),"10:00",Arrays.asList(60),"Teacher",true);
        String before=db.one("SELECT * FROM reminder").s("state");
        db.editSegment(segment,"Assignment 2 is due Thursday");
        assertEquals("needs_recheck",db.one("SELECT * FROM task WHERE id=?",id).s("state"));
        assertEquals(before,db.one("SELECT * FROM reminder").s("state")); assertEquals(2,db.lecture(lecture).n("revision"));
        assertEquals(1,db.one("SELECT COUNT(*) AS n FROM edit").n("n"));
    }
    public void testReminderReplacementAndCancellationOutbox() {
        long id=task(); String date=LocalDate.now().plusDays(2).toString();
        Reminders.approve(context,db,id,"Assignment 2",date,"10:00",Arrays.asList(60),"Teacher",true);
        long old=db.one("SELECT id FROM reminder").n("id");
        Reminders.approve(context,db,id,"Assignment 2",date,"11:00",Arrays.asList(60),"Teacher",true);
        assertEquals("cancelled",db.one("SELECT * FROM reminder WHERE id=?",old).s("state"));
        assertEquals(1,db.one("SELECT COUNT(*) AS n FROM reminder WHERE state IN ('scheduled','blocked_permission')").n("n"));
        db.transaction(()->{db.cancelReminders(id);db.exec("DELETE FROM lecture WHERE id=?",lecture);}); Reminders.reconcile(context,db);
        assertEquals(0,db.one("SELECT COUNT(*) AS n FROM reminder WHERE state!='cancelled'").n("n"));
    }
    public void testStaleDraftCannotApprove() {
        long id=task(); db.editSegment(segment,"The assignment due date was corrected.");
        assertEquals("stale",db.one("SELECT * FROM task WHERE id=?",id).s("state"));
        try { Reminders.approve(context,db,id,"Assignment 2","","",Collections.emptyList(),"Teacher",true); fail("Stale task must be rechecked"); } catch(IllegalArgumentException expected) {}
    }
    public void testCheckpointAtomicityAndUniqueKeys() {
        try { db.transaction(()-> {db.add("unit","lecture",lecture,"revision",1,"idx",0,"engine","test","state","done","payload","saved");throw new RuntimeException("crash");}); } catch(RuntimeException expected) {}
        assertEquals(0,db.one("SELECT COUNT(*) AS n FROM unit").n("n"));
        db.add("unit","lecture",lecture,"revision",1,"idx",0,"engine","test","state","done");
        try { db.add("unit","lecture",lecture,"revision",1,"idx",0,"engine","test","state","done");fail("Duplicate checkpoint"); } catch(android.database.sqlite.SQLiteConstraintException expected) {}
    }
    public void testOfflineMOSSNativeInference() throws Exception {
        Models.prepareAsr(context); File pcm=new File(context.getCacheDir(),"test-jfk.pcm");
        try(InputStream in=getInstrumentation().getContext().getAssets().open("jfk.pcm");OutputStream out=new FileOutputStream(pcm)) {byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)out.write(b,0,n);}
        Asr.reset(); long handle=Asr.open(Models.asr(context).getAbsolutePath());assertTrue(handle!=0);
        try {String result=Asr.run(handle,pcm.getAbsolutePath(),0,pcm.length()/2,"en",4);JSONArray segments=new JSONObject(result).getJSONArray("segments");assertTrue(segments.length()>0);String all=result.toLowerCase(Locale.ROOT);assertTrue("Expected known JFK speech",all.contains("country"));long end=0;for(int i=0;i<segments.length();i++)end=Math.max(end,segments.getJSONObject(i).getLong("end"));assertTrue("MOSS timestamps should be milliseconds on an 11-second clip",end>5000 && end<=11500);} finally {Asr.close(handle);pcm.delete();}
    }
    public void testQwenNativeCompleteDate() throws Exception {
        assertTrue(LocalLlm.available());
        long handle=LocalLlm.open(Models.llm(context).getAbsolutePath()); assertTrue(handle!=0);
        try {
            Db.Row source=new Db.Row(); source.put("id",7L); source.put("text","Assignment 2 must be submitted on January 13 2027.");
            String raw=LocalLlm.generate(handle,Pipeline.prompt(Arrays.asList(source)));
            android.util.Log.i("DateVerification",raw);
            JSONObject output=Pipeline.validate(raw,Arrays.asList(source));
            assertEquals("Expected the assignment announcement: "+raw,1,output.getJSONArray("tasks").length());
            assertEquals(raw,"13-01-2027",output.getJSONArray("tasks").getJSONObject(0).getString("due_date"));
            android.util.Log.i("DateVerification",raw);
        } finally { LocalLlm.close(handle); }
    }
    public void testQwenNativeGrammar() throws Exception {
        assertTrue("64-bit phone should have the Qwen native engine",LocalLlm.available());
        File model=Models.llm(context);assertTrue("Test setup must push the pinned Qwen model",model.isFile());
        long handle=LocalLlm.open(model.getAbsolutePath());assertTrue(handle!=0);
        try {
            String prompt="<|im_start|>system\nReturn JSON with notes and tasks arrays. Each note has text, quote and numeric segment. Use one note. No tasks. Quote must be verbatim.\n<|im_end|>\n<|im_start|>user\nS1: A stack follows last in first out order.\n<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n";
            assertTrue(LocalLlm.tokens(handle,prompt)>0);String output=LocalLlm.generate(handle,prompt);JSONObject parsed=new JSONObject(output);
            assertTrue(parsed.has("notes"));assertTrue(parsed.has("tasks"));assertTrue(parsed.getJSONArray("notes").length()>0);
        } finally {LocalLlm.close(handle);}
    }
    public void testPinnedModelImportAndCorruptionRejection() throws Exception {
        File model=Models.llm(context);assertTrue(model.isFile());
        assertEquals(Models.spec(context,"llm").optString("sha256"),Models.hash(model,()->false));
        String name=Models.importLlm(context,android.net.Uri.fromFile(model),()->false);assertTrue(name.contains("Qwen3.5-2B"));
        assertEquals(Models.spec(context,"llm").optString("sha256"),Models.llmId(context));
        File bad=new File(context.getCacheDir(),"bad-model.gguf");try(FileOutputStream out=new FileOutputStream(bad)){out.write(new byte[128]);}
        try {Models.importLlm(context,android.net.Uri.fromFile(bad),()->false);fail("Corrupt model accepted");}catch(IOException expected){}finally{bad.delete();}
        assertEquals(Models.spec(context,"llm").optLong("bytes"),model.length());assertEquals(Models.spec(context,"llm").optString("sha256"),Models.llmId(context));
    }
    public void testAnalysisCheckpointsAreReused() throws Exception {
        ClassEchoApp graph=(ClassEchoApp)context.getApplicationContext();
        if(!graph.pipeline.ready && !graph.pipeline.busy.get()) graph.pipeline.setup();
        long limit=System.currentTimeMillis()+60000; while(graph.pipeline.busy.get() && System.currentTimeMillis()<limit) Thread.sleep(100);
        assertTrue("Model preparation should finish",graph.pipeline.ready);
        Db real=graph.db;
        long l=real.add("lecture","title","__workflow_test__","created",System.currentTimeMillis(),"tz","Asia/Karachi");
        try {
            long p=real.add("part","lecture",l,"path","unused-test.pcm","base_ms",0,"state","closed");
            long w=real.add("window","lecture",l,"part",p,"idx",0,"start_sample",0,"end_sample",16000,"base_ms",0,"silent",0,"state","done");
            long s=real.add("segment","lecture",l,"window",w,"part",p,"idx",0,"start_ms",0,"end_ms",1000,"offset_ms",0,"text","Stacks use last in first out. Assignment 2 is due tomorrow.","original","Stacks use last in first out. Assignment 2 is due tomorrow.");
            assertTrue(graph.pipeline.analyze(l,true)); waitPipeline(graph);
            assertEquals("analyzed",real.lecture(l).s("status")); assertEquals(1,real.tasks(l).size());
            long units=real.one("SELECT COUNT(*) AS n FROM unit WHERE lecture=?",l).n("n");
            assertTrue(graph.pipeline.analyze(l,true)); waitPipeline(graph);
            assertEquals(units,real.one("SELECT COUNT(*) AS n FROM unit WHERE lecture=?",l).n("n")); assertEquals(1,real.tasks(l).size());
            real.editSegment(s,"Stacks use last in first out. Assignment 2 is due Friday.");
            assertTrue(graph.pipeline.analyze(l,true)); waitPipeline(graph);
            assertEquals(2,real.lecture(l).n("notes_rev")); assertEquals(1,real.tasks(l).size());
        } finally {real.exec("DELETE FROM lecture WHERE id=?",l);}
    }
    /** Real app-process inference, with a durable report independent of the ADB connection. */
    public void testQwenExtractionFromSavedMossTranscript() throws Exception {
        ClassEchoApp graph=(ClassEchoApp)context.getApplicationContext(); Db real=graph.db;
        File output=new File(context.getFilesDir(),"offline-benchmark-result.json"); long id=0;
        JSONObject report=Db.obj("state","starting","thinking",false);
        java.nio.file.Files.write(output.toPath(),report.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try {
            if(!graph.pipeline.ready && !graph.pipeline.busy.get()) graph.pipeline.setup();
            long limit=System.currentTimeMillis()+90000;
            while(graph.pipeline.busy.get() && System.currentTimeMillis()<limit) Thread.sleep(200);
            assertTrue("Model setup: "+graph.pipeline.message,graph.pipeline.ready);
            assertTrue(Models.installed(context,"llm"));
            JSONObject transcript=new JSONObject(new String(java.nio.file.Files.readAllBytes(new File(context.getFilesDir(),"moss-benchmark-input.json").toPath()),java.nio.charset.StandardCharsets.UTF_8));
            JSONArray segments=transcript.getJSONArray("segments");
            id=real.add("lecture","title","__offline_model_smoke_test__","created",System.currentTimeMillis(),"tz","Asia/Karachi");
            long p=real.add("part","lecture",id,"path","unused-model-smoke-test.pcm","base_ms",0,"bytes",904320,"state","closed");
            long w=real.add("window","lecture",id,"part",p,"idx",0,"start_sample",0,"end_sample",452160,"base_ms",0,"silent",0,"state","done","model",Models.spec(context,"asr").optString("id"),"raw_output",transcript.optString("raw"));
            for(int i=0;i<segments.length();i++) {
                JSONObject s=segments.getJSONObject(i);
                real.add("segment","lecture",id,"window",w,"part",p,"idx",i,"start_ms",s.getLong("start"),"end_ms",s.getLong("end"),"offset_ms",s.getLong("start"),"text",s.getString("text"),"original",s.getString("text"),"speaker",s.getString("speaker"),"speaker_scope","W"+w);
            }
            JSONArray sources=new JSONArray();for(Db.Row row:real.segments(id)) sources.put(row.json());
            report.put("transcript",sources).put("models",Db.obj("asr",Models.spec(context,"asr"),"llm",Models.spec(context,"llm")));
            report.put("state","analyzing");
            java.nio.file.Files.write(output.toPath(),report.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            long began=System.nanoTime(); assertTrue(graph.pipeline.analyze(id,false));
            limit=System.currentTimeMillis()+1800000;
            while(graph.pipeline.busy.get() && System.currentTimeMillis()<limit) Thread.sleep(200);
            assertFalse("Analysis timeout",graph.pipeline.busy.get());
            Db.Row result=real.lecture(id); JSONArray tasks=new JSONArray(),units=new JSONArray();
            for(Db.Row row:real.tasks(id)) tasks.put(row.json());
            for(Db.Row row:real.rows("SELECT * FROM unit WHERE lecture=?",id)) units.put(row.json());
            report.put("llmSeconds",(System.nanoTime()-began)/1e9).put("notesOrigin",result.s("notes_origin")).put("notes",Db.array(result.s("notes"))).put("tasks",tasks).put("units",units).put("message",graph.pipeline.message);
            assertEquals("analyzed",result.s("status"));
            assertEquals("AI draft",result.s("notes_origin"));
            assertTrue(Db.array(result.s("notes")).length()>0);
            assertEquals("Assignment and quiz should remain separate",2,tasks.length());
            assertEquals(0,result.n("reviewed_rev"));
            report.put("state","done");
        } catch(Exception|AssertionError e) {
            report.put("state","failed").put("error",e.toString()); throw e;
        } finally {
            java.nio.file.Files.write(output.toPath(),report.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if(graph.pipeline.busy.get()) {
                graph.pipeline.cancel();long limit=System.currentTimeMillis()+60000;
                while(graph.pipeline.busy.get() && System.currentTimeMillis()<limit) Thread.sleep(200);
            }
            if(id!=0 && !graph.pipeline.busy.get()) real.exec("DELETE FROM lecture WHERE id=? AND title='__offline_model_smoke_test__'",id);
        }
    }
    private void waitPipeline(ClassEchoApp app) throws Exception {
        long limit=System.currentTimeMillis()+60000; while(app.pipeline.busy.get() && System.currentTimeMillis()<limit) Thread.sleep(100);
        assertFalse("Pipeline did not finish: "+app.pipeline.message,app.pipeline.busy.get());
    }
    public void testEvidenceValidationRejectsFabricatedQuote() throws Exception {
        Pipeline pipeline=((ClassEchoApp)context.getApplicationContext()).pipeline;
        java.lang.reflect.Method validate=Pipeline.class.getDeclaredMethod("validate",String.class,java.util.List.class);validate.setAccessible(true);
        String bad="{\"notes\":[{\"text\":\"Fake\",\"quote\":\"submit on Mars\",\"segment\":"+segment+"}],\"tasks\":[]}";
        try {validate.invoke(pipeline,bad,db.segments(lecture));fail("Fabricated evidence accepted");} catch(java.lang.reflect.InvocationTargetException expected) {assertTrue(expected.getCause() instanceof IOException);}
        String good="{\"notes\":[{\"text\":\"Check assignment deadline\",\"quote\":\"Assignment 2 is due Friday\",\"segment\":"+segment+"}],\"tasks\":[]}";
        assertEquals("llm",((JSONObject)validate.invoke(pipeline,good,db.segments(lecture))).getString("origin"));
    }
}
