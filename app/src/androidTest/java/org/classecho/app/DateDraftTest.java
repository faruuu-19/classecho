package org.classecho.app;

import android.test.InstrumentationTestCase;
import org.json.JSONArray;
import java.time.Instant;

public class DateDraftTest extends InstrumentationTestCase {
    public void testEveryDateDraftHasSourceAndRepeatedScansStayStable() throws Exception {
        ClassEchoApp app=(ClassEchoApp)getInstrumentation().getTargetContext().getApplicationContext();
        String name="classecho-date-drafts-test.db";app.deleteDatabase(name);Db db=new Db(app,name);
        try {
            long lecture=db.add("lecture","title","Dates","created",Instant.parse("2026-11-27T09:18:00Z").toEpochMilli(),"tz","Asia/Karachi");
            long part=db.add("part","lecture",lecture,"path","test.pcm","base_ms",0);
            long window=db.add("window","lecture",lecture,"part",part,"idx",0,"start_sample",0,"end_sample",16000,"base_ms",0,"silent",0,"state","done");
            String[] text={"You have a quiz next Thursday.","I will show the sessional two marks.","On Feb nineteen, okay?"};
            for(int i=0;i<text.length;i++)db.add("segment","lecture",lecture,"part",part,"window",window,"idx",i,"start_ms",i*1000,"end_ms",i*1000+900,"offset_ms",i*1000,"text",text[i],"original",text[i]);
            Pipeline pipeline=new Pipeline(app,db);pipeline.scanTasks(lecture);
            assertEquals(2,db.tasks(lecture).size());
            Db.Row event=db.one("SELECT * FROM task WHERE lecture=? AND quote LIKE ?",lecture,"%Feb nineteen%");
            assertFalse(event.isEmpty());assertTrue(event.s("quote").contains("sessional two marks"));
            assertTrue(event.s("quote").contains("Feb nineteen"));assertEquals(2,new JSONArray(event.s("segment_ids")).length());
            assertEquals("",event.s("conflict"));assertEquals("",event.s("date"));assertEquals("draft",event.s("state"));
            long eventId=event.n("id");pipeline.scanTasks(lecture);
            assertEquals(2,db.tasks(lecture).size());assertEquals(eventId,db.one("SELECT * FROM task WHERE lecture=? AND quote LIKE ?",lecture,"%Feb nineteen%").n("id"));
            assertEquals(0,db.one("SELECT COUNT(*) AS n FROM reminder").n("n"));
        } finally {db.close();app.deleteDatabase(name);}
    }
}
