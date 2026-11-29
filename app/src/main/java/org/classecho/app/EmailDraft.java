package org.classecho.app;

import org.json.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Renders validated model content with deterministic dates. Never rewrites source data. */
final class EmailDraft {
    static String key(JSONObject content) {
        try {
            JSONObject source=Db.obj("title",content.optString("title"),"course",content.optString("course_name"),
                "recorded",content.optString("lecture_date"),"zone",content.optString("timezone"),
                "notes",content.optJSONArray("notes"),"note_sources",content.optJSONArray("note_sources"),"transcript",content.optJSONArray("transcript"),"events",content.optJSONArray("event_sources"));
            byte[] hash=MessageDigest.getInstance("SHA-256").digest(source.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex=new StringBuilder();for(byte b:hash)hex.append(String.format(Locale.ROOT,"%02x",b&255));
            return "v5-grounded-spoken-time:"+content.optLong("lecture_id")+":"+hex;
        }catch(Exception error){throw new IllegalStateException(error);}
    }
    static String cacheKey(android.content.Context context,JSONObject content) {return key(content)+":"+Models.llmId(context);}
    static JSONObject cached(android.content.Context context,JSONObject content) {
        try {String saved=context.getSharedPreferences("email_drafts",0).getString(cacheKey(context,content),"");if(saved.isEmpty())return null;
            JSONObject email=new JSONObject(saved);email.put("subject",subject(content));return email;
        }catch(Exception error){return null;}
    }
    static String subject(JSONObject content) {
        String start=content.optString("start_time"),end=content.optString("end_time");
        String time=start+(end.equals(start)?"":"–"+end);
        String day=content.optString("lecture_date");try{day=LocalDate.parse(day).format(DateTimeFormatter.ofPattern("d MMMM uuuu",Locale.ENGLISH));}catch(Exception ignored){}
        String subject=content.optString("title")+" | "+content.optString("course_name")+" | "+day+" | "+time;
        return subject.substring(0,Math.min(200,subject.length()));
    }
    static String eventTitle(JSONObject email,JSONObject event) {
        if(event.optString("state").equals("approved"))return event.optString("title");
        JSONArray events=email==null?null:email.optJSONArray("events");
        if(events!=null)for(int i=0;i<events.length();i++){JSONObject e=events.optJSONObject(i);if(e.optLong("id")==event.optLong("id"))return e.optString("title");}
        return "Event awaiting English title";
    }
    static String eventDate(JSONObject content,JSONObject event) {
        try {
            if(!event.optString("date").isEmpty())return LocalDate.parse(event.getString("date")).format(DateTimeFormatter.ofPattern("d MMMM uuuu",Locale.ENGLISH));
            if(event.optString("state").equals("approved"))return "Date not specified";
            DateRules.Proposal p=DateRules.propose(event.optString("due_phrase"),LocalDate.parse(content.getString("lecture_date")));
            if(!p.dates.isEmpty())return p.dates.get(0).format(DateTimeFormatter.ofPattern("d MMMM uuuu",Locale.ENGLISH));
        }catch(Exception ignored){}
        return "Choose a date";
    }
    static String summary(JSONObject email) {
        StringBuilder text=new StringBuilder();JSONArray parts=email.optJSONArray("summary");
        if(parts!=null)for(int i=0;i<parts.length();i++){if(text.length()>0)text.append("\n\n");text.append(parts.optJSONObject(i).optString("text"));}
        return text.length()==0 && email.optString("summary_state").equals("events_only")?"This recording contains the announcements listed above.":text.toString();
    }
    static boolean ready(JSONObject email) {return email!=null && !summary(email).isEmpty() && email.optString("origin").equals("Qwen English draft");}
    static String preview(JSONObject content,JSONObject email) {
        StringBuilder text=new StringBuilder("Important dates and events\n");int count=0;
        for(String group:new String[]{"tasks","date_drafts"}) {
            JSONArray events=content.optJSONArray(group);if(events==null)continue;
            for(int i=0;i<events.length();i++){JSONObject event=events.optJSONObject(i);count++;
                text.append("- ").append(eventTitle(email,event)).append(" — ").append(eventDate(content,event));
                if(!event.optString("time").isEmpty())text.append(" at ").append(event.optString("time"));
                if(!group.equals("tasks"))text.append(" (suggested; confirm)");text.append('\n');}
        }
        if(count==0)text.append("No dates or events selected.\n");
        text.append("Timezone: ").append(content.optString("timezone")).append("\n\n").append(email.optString("introduction"))
            .append("\n\nLecture summary\n");
        String summary=summary(email);
        text.append(summary.isEmpty()?"English summary unavailable. Generate a new draft; source text remains in the Transcript tab.":summary);
        return text.append("\n\nRecording: private link added after upload\n\n").append(email.optString("closing")).toString();
    }
    static JSONObject fallback(JSONObject content) {
        return Db.obj("subject",subject(content),"introduction","Dear students,\n\nPlease review the important dates above and the lecture summary below.",
            "closing","Please contact your instructor if you have any questions.\n\nBest regards,\nYour instructor",
            "summary",new JSONArray(),"events",new JSONArray(),"origin","Generation needs review");
    }
}
