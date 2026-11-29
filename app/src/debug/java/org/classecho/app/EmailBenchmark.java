package org.classecho.app;

import org.classecho.llm.LocalLlm;

/** Isolated compose test. Does not access accounts, recordings, databases or mail. */
public final class EmailBenchmark {
    public static void main(String[] args) throws Exception {
        long model=LocalLlm.open(args[0]);
        if(model==0)throw new IllegalStateException("Model unavailable");
        try {
            org.json.JSONObject content;
            if(args.length>1)content=new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(args[1])),java.nio.charset.StandardCharsets.UTF_8));
            else content=Db.obj("title","Literature","transcript",new org.json.JSONArray().put(Db.obj("id",1,"text","Literature is an important part of our lives.")),"event_sources",new org.json.JSONArray(),"tasks",new org.json.JSONArray(),"date_drafts",new org.json.JSONArray());
            System.out.println("CLASSECHO_EMAIL "+EmailGenerator.generate(model,content));
        } finally {LocalLlm.close(model);}
    }
}
