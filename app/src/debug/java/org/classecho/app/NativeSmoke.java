package org.classecho.app;

import android.content.*;
import android.database.DatabaseErrorHandler;
import android.database.sqlite.SQLiteDatabase;
import org.classecho.llm.LocalLlm;
import org.json.*;
import java.io.*;
import java.util.*;

/** Developer-only app_process harness, for testing without an Activity/test runner. */
public final class NativeSmoke {
    public static void main(String[] args) throws Exception {
        File root=new File(args[0]);
        System.out.println("SMOKE: Android runtime started");
        Context context=new ContextWrapper(null) {
            @Override public File getDatabasePath(String name) {return new File(root,name);}
            @Override public SQLiteDatabase openOrCreateDatabase(String name,int mode,SQLiteDatabase.CursorFactory factory,DatabaseErrorHandler errors) {return SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).getPath(),factory,errors);}
            @Override public SQLiteDatabase openOrCreateDatabase(String name,int mode,SQLiteDatabase.CursorFactory factory) {return SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).getPath(),factory);}
        };
        Db db=new Db(context,"smoke.db");
        long l=db.add("lecture","title","Smoke test","created",System.currentTimeMillis(),"tz","Asia/Karachi");
        try {
            long p=db.add("part","lecture",l,"path","unused.pcm","base_ms",0,"state","closed");
            long w=db.add("window","lecture",l,"part",p,"idx",0,"start_sample",0,"end_sample",16000,"base_ms",0,"silent",0,"state","done");
            long s=db.add("segment","lecture",l,"window",w,"part",p,"idx",0,"start_ms",0,"end_ms",1000,"offset_ms",0,"text","Assignment 2 is due Friday","original","Assignment 2 is due Friday");
            long task=db.add("task","lecture",l,"taskkey","assignment:2","title","Assignment 2","quote","Assignment 2 is due Friday","segment_ids",new JSONArray().put(s),"source_rev",1,"origin","manual","state","approved");
            long reminder=db.add("reminder","task",task,"task_revision",1,"fire",System.currentTimeMillis()+100000,"title","Assignment","body","Due soon","state","scheduled");
            db.editSegment(s,"Assignment 2 is due Thursday");
            require(db.lecture(l).n("revision")==2,"Transcript revision");
            require(db.one("SELECT * FROM task WHERE id=?",task).s("state").equals("needs_recheck"),"Approved evidence recheck");
            require(db.one("SELECT * FROM reminder WHERE id=?",reminder).s("state").equals("scheduled"),"Keep reminders after evidence edits");
            db.transaction(()->{db.cancelReminders(task);db.exec("DELETE FROM lecture WHERE id=?",l);});
            require(db.one("SELECT * FROM reminder WHERE id=?",reminder).s("state").equals("cancel_pending"),"Persist cancellation intent after deletion");
            require(db.one("SELECT * FROM outbox WHERE reminder=? AND op='cancel'",reminder).n("id")!=0,"Cancellation outbox");
            try {db.transaction(()->{db.add("lecture","title","Rollback","created",0,"tz","Asia/Karachi");throw new RuntimeException("Interrupted");});} catch(RuntimeException expected) {}
            require(db.one("SELECT COUNT(*) AS n FROM lecture WHERE title='Rollback'").n("n")==0,"Transaction rollback");
            System.out.println("SMOKE: Android SQLite revision, recheck, outbox and rollback passed");
        } finally {db.close();}
        File pcm=new File(root,"jfk.pcm"); Asr.reset(); long asr=Asr.open(new File(root,"moss-transcribe-q4_k.gguf").getPath()); require(asr!=0,"MOSS load");
        try {
            String text=Asr.run(asr,pcm.getPath(),0,pcm.length()/2,"en",4);JSONArray segments=new JSONObject(text).getJSONArray("segments");
            require(segments.length()>0 && text.toLowerCase(Locale.ROOT).contains("country"),"MOSS speech result: "+text);
            long end=segments.getJSONObject(segments.length()-1).getLong("end");require(end>5000 && end<=11500,"MOSS timestamp milliseconds");
            System.out.println("SMOKE: Real MOSS inference and timestamps passed");
        } finally {Asr.close(asr);}
        require(LocalLlm.available(),"Qwen native library"); long model=LocalLlm.open(new File(root,"Qwen3.5-2B-Q4_K_M.gguf").getPath());require(model!=0,"Qwen load");
        try {
            String prompt="<|im_start|>system\nReturn JSON with notes and tasks arrays. One concise note only. Each note has text, quote and numeric segment. Quote must be verbatim. No tasks.\n<|im_end|>\n<|im_start|>user\nS1: A stack follows last in first out order.\n<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n";
            String text=LocalLlm.generate(model,prompt);JSONObject result=new JSONObject(text);
            require(result.getJSONArray("notes").length()>0,"Qwen generated a note");require(result.has("tasks"),"Qwen task schema");
            JSONObject note=result.getJSONArray("notes").getJSONObject(0);require(note.getLong("segment")==1 && Extraction.exact(note.getString("quote"),"A stack follows last in first out order."),"Qwen evidence grounding");
            System.out.println("SMOKE: Real Qwen inference, JSON grammar and exact evidence passed");
            System.out.println("SMOKE: Qwen output: "+result);
        } finally {LocalLlm.close(model);}
        System.out.println("SMOKE: ALL CHECKS PASSED");
    }
    private static void require(boolean value,String message) {if(!value)throw new AssertionError(message);}
}
