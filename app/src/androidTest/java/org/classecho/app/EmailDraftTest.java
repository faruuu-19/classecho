package org.classecho.app;
import android.test.AndroidTestCase;
import org.json.*;

public class EmailDraftTest extends AndroidTestCase {
    public void testStaleEditedNotesAreNotUsedAfterTranscriptRevision() throws Exception {
        String name="email-source-revision-test.db";getContext().deleteDatabase(name);Db db=new Db(getContext(),name);
        try {
            long lecture=db.add("lecture","title","Revision test","created",1,"tz","UTC","revision",2,"notes_rev",1);
            long part=db.add("part","lecture",lecture,"path","test.pcm","base_ms",0);
            long window=db.add("window","lecture",lecture,"part",part,"idx",0,"start_sample",0,"end_sample",16000,"base_ms",0,"silent",0);
            long segment=db.add("segment","lecture",lecture,"part",part,"window",window,"idx",0,"start_ms",0,"end_ms",1000,"offset_ms",0,"text","Updated source wording","original","Updated source wording");
            db.update("lecture",lecture,"notes",new JSONArray().put(Db.obj("segment",segment,"text","Old human correction","origin","human_edited")));
            db.add("task","lecture",lecture,"taskkey","event","title","Old task wording","quote","Old event evidence","segment_ids",new JSONArray().put(segment),"source_rev",1,"origin","manual");
            JSONObject stale=ClassroomClient.emailContent(db,lecture);assertEquals(0,stale.getJSONArray("note_sources").length());
            assertEquals("Updated source wording",stale.getJSONArray("event_sources").getJSONObject(0).getString("quote"));
            assertEquals("Updated source wording",stale.getJSONArray("transcript").getJSONObject(0).getString("text"));
            db.update("lecture",lecture,"notes_rev",2);
            JSONObject current=ClassroomClient.emailContent(db,lecture);assertEquals(1,current.getJSONArray("note_sources").length());
            assertFalse(EmailDraft.key(stale).equals(EmailDraft.key(current)));
        } finally {db.close();getContext().deleteDatabase(name);}
    }
    private JSONObject content() {
        return Db.obj("lecture_id",7,"title","Topic","course_name","Class B","lecture_date","2026-11-27","start_time","14:18","end_time","14:19","timezone","Asia/Karachi",
            "notes",new JSONArray(),"tasks",new JSONArray(),"date_drafts",new JSONArray().put(Db.obj("id",9,"title","source wording","due_phrase","Feb nineteen","state","draft")),
            "event_sources",new JSONArray().put(Db.obj("id",9,"quote","We will view the sessional two marks on Feb nineteen.")),
            "transcript",new JSONArray().put(Db.obj("id",1,"text","Literature is important.")));
    }
    public void testLongInputSplittingDoesNotDropOrBreakText() {
        String original=("Long source text "+new String(Character.toChars(0x1f600))).repeat(170);
        StringBuilder rebuilt=new StringBuilder();
        for(String part:EmailGenerator.pieces(original)){assertTrue(part.length()<=500);assertFalse(Character.isHighSurrogate(part.charAt(part.length()-1)));rebuilt.append(part);}
        assertEquals(original,rebuilt.toString());
    }
    public void testSourceChangesInvalidateCacheKey()throws Exception {
        JSONObject source=content();String original=EmailDraft.key(source);
        source.getJSONArray("transcript").getJSONObject(0).put("text","Physics is important.");assertFalse(original.equals(EmailDraft.key(source)));
        source=content();source.put("title","Different topic");assertFalse(original.equals(EmailDraft.key(source)));
        source=content();source.getJSONArray("notes").put("An edited note");assertFalse(original.equals(EmailDraft.key(source)));
        source=content();source.getJSONArray("event_sources").getJSONObject(0).put("quote","Different evidence");assertFalse(original.equals(EmailDraft.key(source)));
    }
    public void testFullProposedDatesAndNoRawTranscriptFallback()throws Exception {
        JSONObject source=content(),event=source.getJSONArray("date_drafts").getJSONObject(0);
        assertEquals("19 February 2027",EmailDraft.eventDate(source,event));event.put("due_phrase","next Thursday");assertEquals("3 December 2026",EmailDraft.eventDate(source,event));
        event.put("state","approved");assertEquals("Date not specified",EmailDraft.eventDate(source,event));event.put("state","draft");
        String preview=EmailDraft.preview(source,EmailDraft.fallback(source));
        assertFalse(preview.contains("Literature is important."));assertTrue(preview.contains("English summary unavailable"));assertFalse(EmailDraft.ready(EmailDraft.fallback(source)));
    }
    public void testGroundedDateInModelTitleMovesToCanonicalDateField()throws Exception {
        JSONArray events=new JSONArray().put(Db.obj("id",41,"quote","The project demonstration is on March 14."));
        JSONObject output=EmailGenerator.validate("{\"summary\":\"\",\"source_ids\":[],\"events\":[{\"id\":41,\"title\":\"Project demonstration on 14 March\"}]}",new JSONArray(),events,true);
        assertEquals("Project demonstration",output.getJSONArray("events").getJSONObject(0).getString("title"));
        boolean failed=false;try{EmailGenerator.validate("{\"summary\":\"\",\"source_ids\":[],\"events\":[{\"id\":41,\"title\":\"Project demonstration on March 15\"}]}",new JSONArray(),events,true);}catch(Exception expected){failed=true;}assertTrue(failed);
    }
    public void testGenericEnglishEventNormalizationAndIdIntegrity()throws Exception {
        JSONArray sources=new JSONArray(),events=new JSONArray().put(Db.obj("id",41,"quote","You can view sessional two marks on Feb nineteen."));
        JSONObject valid=EmailGenerator.validate("{\"summary\":\"\",\"source_ids\":[],\"events\":[{\"id\":41,\"title\":\"Sessional 2 marks viewing\"}]}",sources,events,true);
        assertEquals("Sessional 2 marks viewing",valid.getJSONArray("events").getJSONObject(0).getString("title"));
        boolean failed=false;try{EmailGenerator.validate("{\"summary\":\"\",\"source_ids\":[],\"events\":[{\"id\":99,\"title\":\"Meeting\"}]}",sources,events,true);}catch(Exception expected){failed=true;}assertTrue(failed);
        failed=false;try{EmailGenerator.validate("{\"summary\":\"\",\"source_ids\":[],\"events\":[]}",sources,events,true);}catch(Exception expected){failed=true;}assertTrue(failed);
    }
    public void testEnglishSummaryMustCiteItsActualSource()throws Exception {
        JSONArray sources=new JSONArray().put(Db.obj("id",12,"text","A queue processes the first item added before later items."));
        JSONObject result=EmailGenerator.validate("{\"summary\":\"Queues follow first-in, first-out ordering.\",\"source_ids\":[12],\"events\":[]}",sources,new JSONArray(),false);
        assertTrue(result.getString("summary").contains("Queues"));
        boolean failed=false;try{EmailGenerator.validate("{\"summary\":\"An exam is on Friday.\",\"source_ids\":[12],\"events\":[]}",sources,new JSONArray(),false);}catch(Exception expected){failed=true;}assertTrue(failed);
        failed=false;try{EmailGenerator.validate("{\"summary\":\"A queue stores items.\",\"source_ids\":[55],\"events\":[]}",sources,new JSONArray(),false);}catch(Exception expected){failed=true;}assertTrue(failed);
    }
}
