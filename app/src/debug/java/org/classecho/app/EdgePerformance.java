package org.classecho.app;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import org.classecho.llm.LocalLlm;

/** Explicit isolated phone benchmark. Does not launch the app or its database. */
public final class EdgePerformance {
    static File stage,output,audio,sampler;
    static int pid=android.os.Process.myPid();
    static int repeat,threads=4,seconds;
    static long started,moss,llm;
    static ScheduledExecutorService memorySampler;
    static volatile long peakRss,peakNativeHeap;
    static JSONObject transcription;

    private static native String bandwidth();
    private static void loadNativeLibraries() throws IOException {
        for(String library:new String[]{"libclassecho.so","libclassecho_llm.so"}) {
            try{System.load(new File(stage,library).getAbsolutePath());}
            catch(UnsatisfiedLinkError error){throw new IOException("Cannot load native benchmark dependency: "+library,error);}
        }
    }
    static void verifyNativeSymbols() throws IOException {
        try{Asr.reset();LocalLlm.available();LocalLlm.performance();bandwidth();}
        catch(UnsatisfiedLinkError error){throw new IOException("Native preflight failed",error);}
    }

    static synchronized void log(String key,Object value) throws Exception {
        try(FileOutputStream out=new FileOutputStream(new File(output,"progress.jsonl"),true)) {
            out.write((new JSONObject().put("time",System.nanoTime()/1e6).put("event",key).put("value",value.toString())+"\n").getBytes(StandardCharsets.UTF_8));
        }
        System.out.println(key+" "+value);
    }
    static double elapsed(long start){return (System.nanoTime()-start)/1e6;}
    static long clock(){return System.nanoTime();}
    static long rss() throws Exception {
        try(BufferedReader in=new BufferedReader(new FileReader("/proc/self/status"))) {
            for(String line;(line=in.readLine())!=null;)if(line.startsWith("VmRSS:"))return Long.parseLong(line.replaceAll("[^0-9]",""));
        }
        throw new IOException("RSS unavailable");
    }
    static long meminfo(String key) throws Exception {
        try(BufferedReader in=new BufferedReader(new FileReader("/proc/meminfo"))) {
            for(String line;(line=in.readLine())!=null;)if(line.startsWith(key))return Long.parseLong(line.replaceAll("[^0-9]",""))*1024L;
        }
        throw new IOException("Meminfo unavailable: "+key);
    }
    static void emit(String id,String group,String stageId,long began,JSONObject extra) throws Exception {
        emitAt(id,group,stageId,elapsed(began),extra);
    }
    static void emitAt(String id,String group,String stageId,double milliseconds,JSONObject extra) throws Exception {
        long currentRss=rss()*1024,currentNative=android.os.Debug.getNativeHeapAllocatedSize();
        peakRss=Math.max(peakRss,currentRss);peakNativeHeap=Math.max(peakNativeHeap,currentNative);
        extra.put("id",id).put("group",group).put("stage",stageId).put("repeat",repeat);
        extra.put("elapsed_ms",milliseconds).put("pid",pid);
        extra.put("rss_bytes",currentRss).put("native_heap_bytes",currentNative);
        extra.put("peak_rss_bytes",peakRss).put("peak_native_heap_bytes",peakNativeHeap);
        extra.put("available_system_ram_bytes",meminfo("MemAvailable:"));
        log("METRIC",extra);
    }
    static void startSampling() throws Exception {
        sampler=new File(output,"memory-"+pid+".jsonl");
        memorySampler=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"benchmark-memory-sampler");t.setDaemon(true);return t;});
        memorySampler.scheduleAtFixedRate(()->{
            try {
                long currentRss=rss()*1024,currentNative=android.os.Debug.getNativeHeapAllocatedSize();
                peakRss=Math.max(peakRss,currentRss);peakNativeHeap=Math.max(peakNativeHeap,currentNative);
                try(FileOutputStream out=new FileOutputStream(sampler,true)) {
                    out.write((snapshot("sample").toString()+"\n").getBytes(StandardCharsets.UTF_8));
                }
            } catch(Exception error) { System.err.println("Memory sampling stopped: "+error); }
        },1000,1000,TimeUnit.MILLISECONDS);
    }
    static JSONObject snapshot(String stageId) throws Exception {
        return new JSONObject().put("epoch_ms",System.currentTimeMillis()).put("stage",stageId).put("rss_bytes",rss()*1024).put("native_heap_bytes",android.os.Debug.getNativeHeapAllocatedSize()).put("available_system_ram_bytes",meminfo("MemAvailable:"));
    }
    static List<Db.Row> sources(JSONObject raw) throws Exception {
        List<Db.Row> rows=new ArrayList<>();
        JSONArray seg=raw.getJSONArray("segments");
        for(int i=0;i<seg.length();i++) {
            JSONObject s=seg.getJSONObject(i);Db.Row r=new Db.Row();
            r.put("id",(long)i+1);r.put("text",s.getString("text"));
            r.put("speaker",s.optString("speaker"));r.put("speaker_scope","W1");rows.add(r);
        }
        return rows;
    }
    static String notes(List<Db.Row> rows) throws Exception {
        String raw=LocalLlm.generate(llm,Pipeline.prompt(rows));
        if(raw.startsWith("ERROR:"))throw new IOException(raw);
        Pipeline.validate(raw,rows);return raw;
    }
    static String email() throws Exception {
        JSONObject content=Db.obj("title","Algorithms lecture",
            "transcript",new JSONArray().put(Db.obj("id",101,"text","A stack follows last in first out. Push adds an item and pop removes the most recently added item.")),
            "tasks",new JSONArray(),"date_drafts",new JSONArray().put(Db.obj("id",102,"due_phrase","January 13 2027")),
            "event_sources",new JSONArray().put(Db.obj("id",102,"title","Programming assignment","quote","Programming assignment due January 13 2027.")));
        JSONObject generated=EmailGenerator.generate(llm,content);
        return generated.toString();
    }
    static JSONObject transcriptFile() throws Exception {
        File file=new File(output,"moss-30.json");
        return new JSONObject(new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8));
    }
    static JSONObject mossRun(long handle,int duration,int threadsUsed,String label) throws Exception {
        long begin=clock();String raw=Asr.run(handle,audio.getAbsolutePath(),0,duration*16000L,"auto",threadsUsed);
        if(raw.startsWith("ERROR:"))throw new IOException(raw);
        double took=elapsed(begin);JSONObject out=new JSONObject(raw);
        if(label!=null) emitAt(label,"moss","transcription",took,new JSONObject().put("audio_seconds",duration).put("requested_threads",threadsUsed).put("real_time_factor",took/1000/duration).put("segments",out.getJSONArray("segments").length()));
        return out;
    }
    static void prepareAudio() throws Exception {
        long begin=clock();List<AudioWindows.Window> w=AudioWindows.prepare(audio,()->false);
        emit("L01","moss","audio_window_creation",begin,new JSONObject().put("window_count",w.size()).put("input_bytes",audio.length()));
    }
    static void durations() throws Exception {
        if(threads!=2 && seconds!=5 && seconds!=10 && seconds!=15 && seconds!=20 && seconds!=25 && seconds!=30)throw new IllegalArgumentException("Duration cases are 5, 10, 15, 20, 25, 30 seconds; 30 seconds / 2 threads is L08");
        if(threads==2 && (seconds!=30 || repeat<1))throw new IllegalArgumentException("L08 requires exactly 30 seconds and 2 threads");
        Asr.reset();long begin=clock();moss=Asr.open(stage+"/moss-transcribe-q4_k.gguf");
        if(moss==0)throw new IOException("MOSS load failed");
        emit("L02","moss","model_load",begin,new JSONObject());
        String label=threads==2?"L08":seconds==15?"L09":seconds==5?"L03":seconds==10?"L04":seconds==20?"L05":seconds==25?"L06":"L07";
        JSONObject raw=mossRun(moss,seconds,threads,label);
        if(seconds==30 && threads==4)Files.write(new File(output,"moss-30.json").toPath(),raw.toString().getBytes(StandardCharsets.UTF_8));
        begin=clock();Asr.close(moss);moss=0;
        emit("L10","moss","model_unload",begin,new JSONObject());
    }
    static void lifecycle(boolean openAsr) throws Exception {
        Asr.reset();long begin=clock();moss=Asr.open(stage+"/moss-transcribe-q4_k.gguf");
        if(moss==0)throw new IOException("MOSS load failed");
        emit("L02","moss","model_load",begin,new JSONObject());
        begin=clock();Asr.close(moss);moss=0;
        emit("L10","moss","model_unload",begin,new JSONObject());
    }
    static void qwen() throws Exception {
        transcriptFile();
        long begin=clock();llm=LocalLlm.open(stage+"/Qwen3.5-2B-Q4_K_M.gguf");
        if(llm==0)throw new IOException("Qwen load failed");
        emit("L11","qwen","model_load",begin,new JSONObject());
        List<Db.Row> rows=sources(transcriptFile());
        if(rows.isEmpty())throw new IOException("No speech in saved MOSS fixture");
        begin=clock();notes(rows);
        emit("L12","qwen","notes_and_deadline_extraction",begin,new JSONObject(LocalLlm.performance()));
        // L13 is not a second inference. Retain the shared measured interval explicitly.
        double notesTook=elapsed(begin);
        emitAt("L13","qwen","deadline_extraction_shared_with_L12",notesTook,new JSONObject(LocalLlm.performance()).put("measured_operation","L12").put("additive",false));
        begin=clock();String emailResult=email();
        emit("L14","qwen","email_generation",begin,new JSONObject(LocalLlm.performance()).put("email_character_count",emailResult.length()).put("multi_call_operation",true).put("metric_scope","Overall email includes summary and event generation; latest-call and session totals are both reported"));
        begin=clock();LocalLlm.close(llm);llm=0;
        emit("L15","qwen","model_unload",begin,new JSONObject());
    }
    static void endToEnd() throws Exception {
        long total=clock();prepareAudio();
        long begin=clock();Asr.reset();moss=Asr.open(stage+"/moss-transcribe-q4_k.gguf");if(moss==0)throw new IOException("MOSS load failed");emit("MOSS_LOAD_STEP","pipeline","moss_load",begin,new JSONObject());
        transcription=mossRun(moss,30,4,"MOSS_TRANSCRIBE_STEP");
        begin=clock();Asr.close(moss);moss=0;emit("MOSS_UNLOAD_STEP","pipeline","moss_unload",begin,new JSONObject());
        begin=clock();llm=LocalLlm.open(stage+"/Qwen3.5-2B-Q4_K_M.gguf");if(llm==0)throw new IOException("Qwen load failed");emit("QWEN_LOAD_STEP","pipeline","qwen_load",begin,new JSONObject());
        begin=clock();notes(sources(transcription));emit("QWEN_NOTES_STEP","pipeline","qwen_notes_and_deadlines",begin,new JSONObject(LocalLlm.performance()));
        begin=clock();LocalLlm.close(llm);llm=0;emit("QWEN_UNLOAD_STEP","pipeline","qwen_unload",begin,new JSONObject());
        emitAt("L16","pipeline","complete_30_second_audio",elapsed(total),new JSONObject().put("audio_seconds",30).put("pipeline_isolated_from_app",true));
    }
    static void memory() throws Exception {
        emit("M01","memory","baseline",clock(),snapshot("M01"));
        long begin=clock();Asr.reset();moss=Asr.open(stage+"/moss-transcribe-q4_k.gguf");if(moss==0)throw new IOException("MOSS load failed");
        emit("M02","memory","moss_loaded",begin,snapshot("M02"));
        begin=clock();mossRun(moss,30,4,null);
        emit("M03","memory","moss_inference",begin,snapshot("M03"));
        begin=clock();Asr.close(moss);moss=0;
        emit("M04","memory","moss_unloaded",begin,snapshot("M04"));
        begin=clock();llm=LocalLlm.open(stage+"/Qwen3.5-2B-Q4_K_M.gguf");if(llm==0)throw new IOException("Qwen load failed");
        emit("M05","memory","qwen_loaded",begin,snapshot("M05"));
        begin=clock();notes(sources(transcriptFile()));emit("M06","memory","qwen_inference",begin,snapshot("M06"));
        begin=clock();LocalLlm.close(llm);llm=0;
        emit("M07","memory","qwen_unloaded",begin,snapshot("M07"));
    }
    static void sequential() throws Exception {
        for(int i=1;i<=3;i++) {
            repeat=i;beginSamplingPeaks();
            emit("L16_START","metadata","pipeline_start_"+i,clock(),snapshot("L16_START"));
            endToEnd();
            emit("M08","memory","sequentially_completed_pipeline_"+i,clock(),snapshot("M08"));
        }
    }
    static void beginSamplingPeaks(){
        try{peakRss=rss()*1024;peakNativeHeap=android.os.Debug.getNativeHeapAllocatedSize();}catch(Exception ignored){}
    }
    public static void main(String[] args) throws Exception {
        if(args.length<3)throw new IllegalArgumentException("group repeat audio [seconds/threads]");
        stage=new File(args[2]).getParentFile();audio=new File(args[2]);repeat=Integer.parseInt(args[1]);
        seconds=args.length>3?Integer.parseInt(args[3]):0;
        threads=args.length>4?Integer.parseInt(args[4]):4;
        String destination=System.getenv("CLASSECHO_OUTPUT");output=destination==null?stage:new File(destination);
        if(!output.isDirectory()&&!output.mkdirs())throw new IOException("Cannot create output directory");
        if(!audio.isFile()||audio.length()!=1920000)throw new IllegalArgumentException("Expected 60-second mono 16k PCM");
        loadNativeLibraries();
        boolean needsTranscript=args[0].equals("qwen")||args[0].equals("memory");
        if(needsTranscript&&!new File(output,"moss-30.json").isFile())throw new IllegalArgumentException("Run durations 30 before this benchmark in the same output directory");
        System.out.println("BENCHMARK_PROCESS "+pid+" "+args[0]+" repeat="+repeat);
        startSampling();started=clock();beginSamplingPeaks();
        try {
            switch(args[0]) {
                case "bandwidth":log("BANDWIDTH",new JSONObject(bandwidth()));break;
                case "durations":durations();break;
                case "moss-lifecycle":lifecycle(true);break;
                case "qwen":qwen();break;
                case "pipeline":endToEnd();break;
                case "memory":memory();break;
                case "sequential":sequential();break;
                case "prepare":prepareAudio();break;
                default:throw new IllegalArgumentException("Unknown benchmark: "+args[0]);
            }
            log("BENCHMARK_SUCCESS",new JSONObject().put("group",args[0]).put("repeat",repeat));
        } catch(Exception|LinkageError failure) {
            log("BENCHMARK_FAILURE",new JSONObject().put("error",failure.toString()));
            throw failure;
        } finally {
            if(moss!=0)Asr.close(moss);if(llm!=0)LocalLlm.close(llm);
            if(memorySampler!=null)memorySampler.shutdownNow();
            emit("BENCHMARK_COMPLETE","metadata","end",started,new JSONObject());
            System.out.println("BENCHMARK_COMPLETE pid="+pid);
        }
    }
}
