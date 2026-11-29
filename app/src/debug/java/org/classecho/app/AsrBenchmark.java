package org.classecho.app;

import java.io.File;
import org.json.*;

/** USB developer benchmark: no Activity, network, recording or database writes. */
public final class AsrBenchmark {
    public static void main(String[] args) throws Exception {
        if(args.length!=3) throw new IllegalArgumentException("moss-model.gguf audio.pcm auto");
        long began=System.nanoTime(); Asr.reset(); long handle=Asr.open(args[0]);
        if(handle==0) throw new IllegalStateException("Cannot load transcription model");
        long loaded=System.nanoTime();
        try {
            File audio=new File(args[1]); String result=Asr.run(handle,audio.getPath(),0,audio.length()/2,args[2],4);
            if(result.startsWith("ERROR:")) throw new IllegalStateException(result);
            long ended=System.nanoTime();
            JSONObject row=new JSONObject();row.put("model",new File(args[0]).getName());row.put("language",args[2]);
            row.put("load_seconds",(loaded-began)/1e9);row.put("transcription_seconds",(ended-loaded)/1e9);
            row.put("audio_seconds",audio.length()/32000.0);JSONObject decoded=new JSONObject(result);row.put("segments",decoded.getJSONArray("segments"));row.put("raw",decoded.getString("raw"));
            System.out.println("CLASSECHO_BENCHMARK "+row);
        } finally {Asr.close(handle);}
    }
}
