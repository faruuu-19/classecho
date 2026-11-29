package org.classecho.app;

import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;
import org.classecho.llm.LocalLlm;

/** USB-only end-to-end smoke test; never modifies lectures or model preferences. */
public final class OfflineBenchmark {
    public static void main(String[] args) throws Exception {
        if(args.length!=3 && args.length!=4) throw new IllegalArgumentException("moss.gguf qwen.gguf mono16k.pcm [saved-moss-output.json]");
        File audio=new File(args[2]);
        if(audio.length()>60L*32000) throw new IllegalArgumentException("Use a clip under one minute");
        JSONObject report=new JSONObject();long start=System.nanoTime();
        JSONObject transcript;
        if(args.length==4) {
            transcript=new JSONObject(new String(Files.readAllBytes(new File(args[3]).toPath()),StandardCharsets.UTF_8));
            report.put("asrCached",true);
        } else {
            Asr.reset();long asr=Asr.open(args[0]);
            if(asr==0) throw new IllegalStateException("MOSS load failed");
            try {
                String raw=Asr.run(asr,args[2],0,audio.length()/2,"auto",4);
                if(raw.startsWith("ERROR:")) throw new IllegalStateException(raw);
                transcript=new JSONObject(raw);
            } finally {Asr.close(asr);}
        }
        report.put("asrSeconds",(System.nanoTime()-start)/1e9);
        report.put("transcript",transcript);
        JSONArray segments=transcript.getJSONArray("segments");
        if(segments.length()==0) throw new IllegalStateException("No timestamped speech");
        List<Db.Row> sources=new ArrayList<>();
        for(int i=0;i<segments.length();i++) {
            JSONObject segment=segments.getJSONObject(i);Db.Row row=new Db.Row();
            row.put("id",(long)i+1);row.put("text",segment.getString("text"));
            row.put("speaker",segment.getString("speaker"));row.put("speaker_scope","W1");
            sources.add(row);
        }
        start=System.nanoTime();long llm=LocalLlm.open(args[1]);
        if(llm==0) throw new IllegalStateException("Qwen load failed");
        try {
            String prompt=Pipeline.prompt(sources);
            if(LocalLlm.tokens(llm,prompt)>1400) throw new IllegalArgumentException("Use a shorter clip for this single-chunk test");
            String raw=LocalLlm.generate(llm,prompt);
            report.put("extraction",Pipeline.validate(raw,sources));
        } finally {LocalLlm.close(llm);}
        report.put("llmSeconds",(System.nanoTime()-start)/1e9);
        report.put("thinking",false);
        System.out.println("CLASSECHO_OFFLINE_BENCHMARK "+report);
    }
}
