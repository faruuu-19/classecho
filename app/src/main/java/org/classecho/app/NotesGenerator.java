package org.classecho.app;
import java.util.*;
import org.json.*;
import org.classecho.llm.LocalLlm;

/** Citation-based recovery when the joint extractor fails its verbatim quote check. */
final class NotesGenerator {
    static JSONObject validate(String raw,List<Db.Row> sources) throws Exception {
        JSONArray input=new JSONArray();Map<Long,Db.Row> byId=new HashMap<>();
        for(Db.Row source:sources){input.put(Db.obj("id",source.n("id"),"text",source.s("text")));byId.put(source.n("id"),source);}
        JSONObject result=EmailGenerator.validate(raw,input,new JSONArray(),false);
        JSONArray notes=new JSONArray(),ids=result.getJSONArray("source_ids");String text=result.getString("summary");
        if(!text.isEmpty()){
            Db.Row source=byId.get(ids.getLong(0));String quote=source.s("text");if(quote.length()>300)quote=quote.substring(0,300);
            notes.put(Db.obj("text",text,"segment",source.n("id"),"source_ids",ids,"quote",quote));
        }
        return Db.obj("notes",notes,"tasks",new JSONArray(),"origin","llm");
    }
    static JSONObject generate(long handle,List<Db.Row> sources) throws Exception {return generate(handle,sources,null);}
    static JSONObject generate(long handle,List<Db.Row> sources,android.content.Context context) throws Exception {
        JSONArray input=new JSONArray();for(Db.Row source:sources)input.put(Db.obj("id",source.n("id"),"text",source.s("text")));
        JSONObject output=EmailGenerator.summarize(handle,input,context);
        return validate(output.toString(),sources);
    }
}
