package org.classecho.app;

import android.content.Intent;
import android.os.Bundle;
import android.test.ActivityInstrumentationTestCase2;
import org.classecho.llm.LocalLlm;
import org.json.*;

/** Explicit on-device model test. No lecture writes, account access, or sending. */
public class EmailGenerationSmokeTest extends ActivityInstrumentationTestCase2<MainActivity> {
    public EmailGenerationSmokeTest(){super(MainActivity.class);}
    public void testGeneratesGroundedStackNotesRecovery() throws Exception {
        ClassEchoApp app=(ClassEchoApp)getActivity().getApplication();long until=System.currentTimeMillis()+30000;
        while(app.pipeline.busy.get()&&System.currentTimeMillis()<until)Thread.sleep(100);
        assertFalse(app.recorder.hasOpenCapture());assertTrue(app.pipeline.busy.compareAndSet(false,true));long model=0;
        try {
            Db.Row source=new Db.Row();source.put("id",73L);source.put("text","Today we will be discussing stacks. A stack follows last in and first out. Push adds an item to the top while pop removes the top item. Stacks are used in function calls, undo operations and checking balanced brackets.");
            model=LocalLlm.open(Models.llm(app).getAbsolutePath());assertTrue(model!=0);
            JSONObject result=NotesGenerator.generate(model,java.util.Arrays.asList(source));
            assertEquals("llm",result.getString("origin"));assertTrue(result.getJSONArray("notes").length()>0);
            Bundle report=new Bundle();report.putString("grounded_stack_notes",result.toString());getInstrumentation().sendStatus(0,report);
        }finally{if(model!=0)LocalLlm.close(model);app.pipeline.busy.set(false);}
    }
    public void testSummarizesSpokenDeadlineFixture() throws Exception {
        ClassEchoApp app=(ClassEchoApp)getActivity().getApplication();long until=System.currentTimeMillis()+30000;
        while(app.pipeline.busy.get()&&System.currentTimeMillis()<until)Thread.sleep(100);
        assertFalse(app.recorder.hasOpenCapture());assertTrue(app.pipeline.busy.compareAndSet(false,true));long model=0;
        try {
            java.util.List<Db.Row> sources=new java.util.ArrayList<>();
            String[] lines={"Today we will be discussing stacks.","A stack follows last in and first out.","Push adds an item to the top while pop removes the top item.","Stacks are used in function calls, undo operations and checking balance brackets.","Your quiz is on three December twenty twenty six, and your programming assignment is due to December seven twenty twenty six at five P M.","Got it?"};
            for(int i=0;i<lines.length;i++){Db.Row row=new Db.Row();row.put("id",14L+i);row.put("text",lines[i]);sources.add(row);}
            model=LocalLlm.open(Models.llm(app).getAbsolutePath());assertTrue(model!=0);
            JSONObject result=NotesGenerator.generate(model,sources);
            Bundle report=new Bundle();report.putString("actual_lecture_notes",result.toString());getInstrumentation().sendStatus(0,report);
        }catch(EmailGenerator.GenerationFailure error){Bundle report=new Bundle();report.putString("actual_lecture_raw",error.raw);getInstrumentation().sendStatus(0,report);throw error;}
        finally{if(model!=0)LocalLlm.close(model);app.pipeline.busy.set(false);}
    }
    public void testNormalizesBilingualEventAtNativeBoundary() throws Exception {
        ClassEchoApp app=(ClassEchoApp)getActivity().getApplication();
        long deadline=System.currentTimeMillis()+30000;
        while(app.pipeline.busy.get() && System.currentTimeMillis()<deadline)Thread.sleep(100);
        assertFalse(app.recorder.hasOpenCapture());assertTrue(app.pipeline.busy.compareAndSet(false,true));long model=0;
        try {
            JSONArray events=new JSONArray().put(Db.obj("id",73,"quote","Project ka demo March 14 ko hoga."));
            model=LocalLlm.open(Models.llm(app).getAbsolutePath());assertTrue(model!=0);
            String raw=LocalLlm.composeEvents(model,EmailGenerator.prompt(new JSONArray(),events,true),new long[]{73});
            JSONObject output=EmailGenerator.validate(raw,new JSONArray(),events,true);
            String title=output.getJSONArray("events").getJSONObject(0).getString("title");
            assertTrue(title.toLowerCase(java.util.Locale.ROOT).contains("project"));
            assertFalse(title.toLowerCase(java.util.Locale.ROOT).contains("hoga"));
            assertFalse(title.contains(" ka "));assertTrue(DateMentions.find(title).isEmpty());
            Bundle result=new Bundle();result.putString("generated_bilingual_event",output.toString());getInstrumentation().sendStatus(0,result);
        } finally {if(model!=0)LocalLlm.close(model);app.pipeline.busy.set(false);}
    }
    public void testGeneratesFromUnrelatedSourceInForeground() throws Exception {
        MainActivity activity=getActivity();
        ClassEchoApp app=(ClassEchoApp)activity.getApplication();
        long deadline=System.currentTimeMillis()+30000;
        while(app.pipeline.busy.get() && System.currentTimeMillis()<deadline)Thread.sleep(100);
        assertFalse("Do not run while recording",app.recorder.hasOpenCapture());
        assertTrue("Do not run during inference",app.pipeline.busy.compareAndSet(false,true));
        String previous=app.pipeline.message;long model=0;
        try {
            app.pipeline.message="Checking source-driven email generation…";
            assertTrue(Models.installed(app,"llm"));
            JSONObject content=Db.obj("title","Queue operations","transcript",new JSONArray()
                .put(Db.obj("id",101,"text","A queue follows first in, first out. Enqueue adds an item and dequeue removes the first item."))
                .put(Db.obj("id",102,"text","The project demonstration is on March 14.")),
                "tasks",new JSONArray(),"date_drafts",new JSONArray().put(Db.obj("id",17,"due_phrase","March 14")),
                "event_sources",new JSONArray().put(Db.obj("id",17,"quote","The project demonstration is on March 14.")));
            model=LocalLlm.open(Models.llm(app).getAbsolutePath());assertTrue(model!=0);
            JSONObject email=EmailGenerator.generate(model,content);
            assertTrue(EmailDraft.ready(email));assertEquals(1,email.getJSONArray("events").length());
            assertEquals(17,email.getJSONArray("events").getJSONObject(0).getLong("id"));
            Bundle result=new Bundle();result.putString("generated_email",email.toString());getInstrumentation().sendStatus(0,result);
        } catch(EmailGenerator.GenerationFailure error) {
            Bundle diagnostics=new Bundle();diagnostics.putString("fixture_model_output",error.raw);getInstrumentation().sendStatus(0,diagnostics);throw error;
        } finally {if(model!=0)LocalLlm.close(model);app.pipeline.message=previous;app.pipeline.busy.set(false);}
    }
}
