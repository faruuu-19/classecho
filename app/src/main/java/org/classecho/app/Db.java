package org.classecho.app;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import org.json.*;
import java.util.*;

final class Db extends SQLiteOpenHelper {
    static final class Row extends LinkedHashMap<String,Object> {
        String s(String k) { Object v=get(k); return v==null?"":v.toString(); }
        long n(String k) { Object v=get(k); return v instanceof Number?((Number)v).longValue():0; }
        JSONObject json() { return new JSONObject(this); }
    }
    Db(Context c) { this(c,"classecho.db"); }
    Db(Context c,String name) { super(c,name,null,3); }
    @Override public void onConfigure(SQLiteDatabase db) { db.setForeignKeyConstraintsEnabled(true); }
    @Override public void onCreate(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE lecture(id INTEGER PRIMARY KEY,title TEXT NOT NULL,created INTEGER NOT NULL,tz TEXT NOT NULL,lang TEXT NOT NULL DEFAULT 'auto',status TEXT NOT NULL DEFAULT 'recorded',revision INTEGER NOT NULL DEFAULT 1,reviewed_rev INTEGER NOT NULL DEFAULT 0,reviewer TEXT NOT NULL DEFAULT '',error TEXT NOT NULL DEFAULT '',notes TEXT NOT NULL DEFAULT '[]',notes_rev INTEGER NOT NULL DEFAULT 0,notes_origin TEXT NOT NULL DEFAULT '',course_id TEXT NOT NULL DEFAULT '',course_name TEXT NOT NULL DEFAULT '',course_account TEXT NOT NULL DEFAULT '')");
        d.execSQL("CREATE TABLE part(id INTEGER PRIMARY KEY,lecture INTEGER NOT NULL REFERENCES lecture(id) ON DELETE CASCADE,path TEXT NOT NULL,base_ms INTEGER NOT NULL,bytes INTEGER NOT NULL DEFAULT 0,state TEXT NOT NULL DEFAULT 'open')");
        d.execSQL("CREATE TABLE window(id INTEGER PRIMARY KEY,lecture INTEGER NOT NULL REFERENCES lecture(id) ON DELETE CASCADE,part INTEGER NOT NULL REFERENCES part(id) ON DELETE CASCADE,idx INTEGER NOT NULL,start_sample INTEGER NOT NULL,end_sample INTEGER NOT NULL,base_ms INTEGER NOT NULL,silent INTEGER NOT NULL,state TEXT NOT NULL DEFAULT 'pending',attempts INTEGER NOT NULL DEFAULT 0,wall_ms INTEGER NOT NULL DEFAULT 0,error TEXT NOT NULL DEFAULT '',raw_output TEXT NOT NULL DEFAULT '',model TEXT NOT NULL DEFAULT '',UNIQUE(lecture,idx))");
        d.execSQL("CREATE TABLE segment(id INTEGER PRIMARY KEY,lecture INTEGER NOT NULL REFERENCES lecture(id) ON DELETE CASCADE,window INTEGER NOT NULL REFERENCES window(id) ON DELETE CASCADE,part INTEGER NOT NULL REFERENCES part(id) ON DELETE CASCADE,idx INTEGER NOT NULL,start_ms INTEGER NOT NULL,end_ms INTEGER NOT NULL,offset_ms INTEGER NOT NULL,text TEXT NOT NULL,original TEXT NOT NULL,speaker TEXT NOT NULL DEFAULT '',speaker_scope TEXT NOT NULL DEFAULT '',UNIQUE(window,idx))");
        d.execSQL("CREATE TABLE edit(id INTEGER PRIMARY KEY,segment INTEGER NOT NULL REFERENCES segment(id) ON DELETE CASCADE,old_text TEXT,new_text TEXT,revision INTEGER,at INTEGER)");
        d.execSQL("CREATE TABLE unit(id INTEGER PRIMARY KEY,lecture INTEGER NOT NULL REFERENCES lecture(id) ON DELETE CASCADE,revision INTEGER NOT NULL,idx INTEGER NOT NULL,engine TEXT NOT NULL,state TEXT NOT NULL,payload TEXT NOT NULL DEFAULT '',wall_ms INTEGER NOT NULL DEFAULT 0,error TEXT NOT NULL DEFAULT '',UNIQUE(lecture,revision,idx,engine))");
        d.execSQL("CREATE TABLE task(id INTEGER PRIMARY KEY,lecture INTEGER NOT NULL REFERENCES lecture(id) ON DELETE CASCADE,taskkey TEXT NOT NULL,title TEXT NOT NULL,quote TEXT NOT NULL,segment_ids TEXT NOT NULL,source_rev INTEGER NOT NULL,due_phrase TEXT NOT NULL DEFAULT '',date TEXT NOT NULL DEFAULT '',time TEXT NOT NULL DEFAULT '',time_source TEXT NOT NULL DEFAULT 'none',state TEXT NOT NULL DEFAULT 'draft',revision INTEGER NOT NULL DEFAULT 1,reviewer TEXT NOT NULL DEFAULT '',approved_at INTEGER NOT NULL DEFAULT 0,offsets TEXT NOT NULL DEFAULT '[]',origin TEXT NOT NULL,conflict TEXT NOT NULL DEFAULT '',UNIQUE(lecture,taskkey))");
        // Reminder rows survive task/lecture deletion until the cancellation outbox has drained.
        d.execSQL("CREATE TABLE reminder(id INTEGER PRIMARY KEY,task INTEGER NOT NULL,task_revision INTEGER NOT NULL,fire INTEGER NOT NULL,title TEXT NOT NULL,body TEXT NOT NULL,state TEXT NOT NULL DEFAULT 'schedule_pending',error TEXT NOT NULL DEFAULT '')");
        d.execSQL("CREATE TABLE outbox(id INTEGER PRIMARY KEY,reminder INTEGER NOT NULL REFERENCES reminder(id),op TEXT NOT NULL,state TEXT NOT NULL DEFAULT 'pending',attempts INTEGER NOT NULL DEFAULT 0,error TEXT NOT NULL DEFAULT '',UNIQUE(reminder,op))");
        d.execSQL("CREATE INDEX segment_lecture ON segment(lecture,start_ms)");
        d.execSQL("CREATE INDEX task_lecture ON task(lecture)");
        d.execSQL("CREATE INDEX reminder_task ON reminder(task)");
    }
    @Override public void onUpgrade(SQLiteDatabase d,int old,int version) { if(old<2) {
        d.execSQL("ALTER TABLE segment ADD COLUMN speaker TEXT NOT NULL DEFAULT ''");
        d.execSQL("ALTER TABLE segment ADD COLUMN speaker_scope TEXT NOT NULL DEFAULT ''");
        d.execSQL("ALTER TABLE window ADD COLUMN raw_output TEXT NOT NULL DEFAULT ''");
        d.execSQL("ALTER TABLE window ADD COLUMN model TEXT NOT NULL DEFAULT ''");
    }
        if(old<3) {
            d.execSQL("ALTER TABLE lecture ADD COLUMN course_id TEXT NOT NULL DEFAULT ''");
            d.execSQL("ALTER TABLE lecture ADD COLUMN course_name TEXT NOT NULL DEFAULT ''");
            d.execSQL("ALTER TABLE lecture ADD COLUMN course_account TEXT NOT NULL DEFAULT ''");
        }
    }
    synchronized void exec(String sql,Object... args) { getWritableDatabase().execSQL(sql,args); }
    synchronized long add(String table,Object... pairs) { return getWritableDatabase().insertOrThrow(table,null,values(pairs)); }
    synchronized void update(String table,long id,Object... pairs) { getWritableDatabase().update(table,values(pairs),"id=?",new String[]{""+id}); }
    synchronized void transaction(Runnable action) {
        SQLiteDatabase d=getWritableDatabase(); d.beginTransaction();
        try { action.run(); d.setTransactionSuccessful(); } finally { d.endTransaction(); }
    }
    synchronized List<Row> rows(String sql,Object... args) {
        String[] a=new String[args.length]; for(int i=0;i<a.length;i++) a[i]=String.valueOf(args[i]);
        List<Row> list=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery(sql,a)) {
            while(c.moveToNext()) { Row r=new Row(); for(int i=0;i<c.getColumnCount();i++) {
                r.put(c.getColumnName(i),c.isNull(i)?null:c.getType(i)==Cursor.FIELD_TYPE_INTEGER?c.getLong(i):c.getString(i));
            } list.add(r); }
        } return list;
    }
    Row one(String sql,Object... args) { List<Row> a=rows(sql,args); return a.isEmpty()?new Row():a.get(0); }
    Row lecture(long id) { return one("SELECT * FROM lecture WHERE id=?",id); }
    List<Row> segments(long id) { return rows("SELECT * FROM segment WHERE lecture=? ORDER BY start_ms,id",id); }
    List<Row> tasks(long id) { final List<Row> result=new ArrayList<>(); transaction(()->result.addAll(EventDuplicates.coalesce(this,id))); return result; }
    static ContentValues values(Object... p) {
        ContentValues v=new ContentValues(); for(int i=0;i<p.length;i+=2) {
            String k=(String)p[i]; Object x=p[i+1];
            if(x==null) v.putNull(k); else if(x instanceof Number) v.put(k,((Number)x).longValue()); else v.put(k,x.toString());
        } return v;
    }
    static JSONObject obj(Object... p) { JSONObject o=new JSONObject(); try { for(int i=0;i<p.length;i+=2) o.put((String)p[i],p[i+1]); } catch(JSONException e) { throw new IllegalArgumentException(e); } return o; }
    static JSONArray array(String s) { try { return new JSONArray(s); } catch(JSONException e) { return new JSONArray(); } }
    void editSegment(long segment,String text) {
        transaction(()-> {
            Row s=one("SELECT * FROM segment WHERE id=?",segment); if(s.isEmpty() || s.s("text").equals(text)) return;
            long lecture=s.n("lecture"), revision=lecture(lecture).n("revision")+1;
            add("edit","segment",segment,"old_text",s.s("text"),"new_text",text,"revision",revision,"at",System.currentTimeMillis());
            update("segment",segment,"text",text);
            update("lecture",lecture,"revision",revision,"reviewed_rev",0);
            for(Row t:tasks(lecture)) {
                JSONArray ids=array(t.s("segment_ids")); boolean hit=false;
                for(int i=0;i<ids.length();i++) if(ids.optLong(i)==segment) hit=true;
                if(hit && !t.s("state").equals("rejected")) update("task",t.n("id"),"state",t.s("state").equals("approved") || t.s("state").equals("needs_recheck")?"needs_recheck":"stale");
                else if(!hit && !t.s("state").equals("stale") && !t.s("state").equals("needs_recheck")) update("task",t.n("id"),"source_rev",revision);
            }
        });
    }
    void cancelReminders(long task) {
        for(Row r:rows("SELECT * FROM reminder WHERE task=? AND state NOT IN ('cancelled','fired','skipped_past')",task)) {
            update("reminder",r.n("id"),"state","cancel_pending");
            exec("INSERT OR IGNORE INTO outbox(reminder,op) VALUES(?,'cancel')",r.n("id"));
        }
    }
}
