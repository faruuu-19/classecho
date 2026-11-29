package org.classecho.app;

import java.time.*;
import java.util.*;
import org.json.JSONArray;

/** Conservative identity checks shared by extraction and existing lecture repair. */
final class EventDuplicates {
    static boolean same(Db.Row a,Db.Row b,LocalDate reference) {
        if(!date(a,reference).equals(date(b,reference)) || date(a,reference).isEmpty())return false;
        String at=time(a),bt=time(b);if(!at.equals(bt))return false;
        String ak=Extraction.modelTaskKey(a.s("title"),a.s("quote")),bk=Extraction.modelTaskKey(b.s("title"),b.s("quote"));
        if(!ak.startsWith("llm:")&&!bk.startsWith("llm:")) {
            if(!ak.equals(bk))return false;
            String x=title(a.s("title")),y=title(b.s("title"));
            String generic=ak.replace(':',' ');
            return x.equals(y)||x.equals(generic)||y.equals(generic);
        }
        if(title(a.s("title")).equals(title(b.s("title")))&&!title(a.s("title")).isEmpty())return true;
        // Fallback and model entries must point to the same single-date announcement.
        if(!a.s("origin").equals(b.s("origin")) && (ak.startsWith("llm:")||bk.startsWith("llm:"))) {
            String aq=Extraction.normalized(a.s("quote")),bq=Extraction.normalized(b.s("quote"));
            if(!aq.isEmpty()&&(aq.contains(bq)||bq.contains(aq)) && !bq.isEmpty()
                && DateMentions.find(aq).size()==1 && DateMentions.find(bq).size()==1)return true;
        }
        return false;
    }
    private static String title(String text){
        for(String date:DateMentions.find(text))text=text.replace(date,"");
        return text.toLowerCase(Locale.ROOT).replaceAll("\\b(submit|submission|deadline|due|scheduled|for|on|the|is)\\b", " ").replaceAll("[^\\p{L}\\p{N}]+"," ").trim().replaceAll("\\s+"," ");
    }
    private static String time(Db.Row row){return row.s("time").isEmpty()?DateRules.time(row.s("due_phrase")):row.s("time");}
    private static String date(Db.Row row,LocalDate ref){
        if(!row.s("date").isEmpty())return "["+row.s("date")+"]";
        DateRules.Proposal p=DateRules.propose(row.s("due_phrase"),ref);
        return p.dates.isEmpty()?"":p.dates.toString();
    }
    private static boolean eligible(Db.Row row){return row.s("state").equals("draft")||row.s("state").equals("approved");}
    static LocalDate reference(Db.Row lecture){return Instant.ofEpochMilli(lecture.n("created")).atZone(ZoneId.of(lecture.s("tz"))).toLocalDate();}
    static List<Db.Row> coalesce(Db db,long lecture){
        List<Db.Row> kept=new ArrayList<>();LocalDate ref=reference(db.lecture(lecture));
        // Preserve reviewed records over drafts; retain IDs, evidence and user decisions.
        List<Db.Row> rows=db.rows("SELECT * FROM task WHERE lecture=? AND state!='duplicate' ORDER BY CASE WHEN state='approved' THEN 0 ELSE 1 END,id",lecture);
        for(Db.Row row:rows){Db.Row match=null;
            if(eligible(row))for(Db.Row old:kept)if(eligible(old)&&same(old,row,ref)){
                if(old.s("state").equals("approved")&&row.s("state").equals("approved")&&!old.s("offsets").equals(row.s("offsets")))continue;
                match=old;break;
            }
            if(match==null){kept.add(row);continue;}
            JSONArray ids=Db.array(match.s("segment_ids")),extra=Db.array(row.s("segment_ids"));
            for(int i=0;i<extra.length();i++){boolean found=false;for(int j=0;j<ids.length();j++)if(ids.optLong(j)==extra.optLong(i))found=true;if(!found)ids.put(extra.optLong(i));}
            String quote=match.s("quote");if(!quote.contains(row.s("quote")))quote+="\n"+row.s("quote");
            db.update("task",match.n("id"),"segment_ids",ids,"quote",quote);match.put("segment_ids",ids.toString());match.put("quote",quote);
            db.cancelReminders(row.n("id"));db.update("task",row.n("id"),"state","duplicate");
        }
        kept.sort(Comparator.comparingLong(r->r.n("id")));return kept;
    }
}
