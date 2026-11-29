package org.classecho.app;
import android.media.*;
import java.io.*;
import java.time.ZoneId;

final class LectureRecorder {
    private final ClassEchoApp app;
    volatile boolean recording,paused;
    volatile long lecture,samples,baseMs;
    volatile String error="";
    private AudioRecord mic; private Thread thread; private long part;
    LectureRecorder(ClassEchoApp app) { this.app=app; }
    synchronized long start(long resume,String title,String language) throws IOException {
        if(app.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=android.content.pm.PackageManager.PERMISSION_GRANTED) throw new IOException("Microphone permission is required to record.");
        if(recording || app.pipeline.busy.get()) throw new IOException("Finish the current operation first");
        if(app.getFilesDir().getUsableSpace()<300_000_000) throw new IOException("At least 300 MB free storage is needed");
        if(resume!=0 && !app.db.segments(resume).isEmpty()) throw new IOException("Create a new lecture after transcription has begun");
        ClassroomClient classroom=new ClassroomClient(app);
        if(!classroom.connected() || classroom.courseId().isEmpty()) throw new IOException("Connect Classroom and choose a class before recording.");
        if(resume!=0) {
            Db.Row saved=app.db.lecture(resume);
            if(!saved.s("course_id").isEmpty() && (!saved.s("course_id").equals(classroom.courseId()) || !saved.s("course_account").equals(classroom.email())))
                throw new IOException("Choose the original class and account to resume this recording.");
        }
        lecture=resume==0?app.db.add("lecture","title",title.trim().isEmpty()?"Lecture":title.trim(),"created",System.currentTimeMillis(),"tz",ZoneId.systemDefault().getId(),"lang",language):resume;
        app.db.update("lecture",lecture,"course_id",classroom.courseId(),"course_name",classroom.courseName(),"course_account",classroom.email());
        baseMs=app.db.one("SELECT COALESCE(SUM(bytes),0)/32 AS duration FROM part WHERE lecture=?",lecture).n("duration");
        File folder=new File(app.getFilesDir(),"recordings/"+lecture); if(!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create recording folder");
        File audio=new File(folder,"part-"+System.currentTimeMillis()+".pcm");
        part=app.db.add("part","lecture",lecture,"path",audio.getAbsolutePath(),"base_ms",baseMs);
        try {
            int size=Math.max(8192,AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT));
            mic=new AudioRecord(MediaRecorder.AudioSource.MIC,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,size);
            if(mic.getState()!=AudioRecord.STATE_INITIALIZED) throw new IOException("Microphone unavailable");
            mic.startRecording(); recording=true; paused=false; samples=0; error="";
            app.db.update("lecture",lecture,"status","recording","error","");
            app.startForegroundService(new android.content.Intent(app,RecordingService.class));
            thread=new Thread(()-> {
                long flushed=0;
                try(FileOutputStream raw=new FileOutputStream(audio); BufferedOutputStream out=new BufferedOutputStream(raw,8192)) {
                    byte[] buf=new byte[4096]; long previous=System.currentTimeMillis();
                    while(recording) {
                        int n=mic.read(buf,0,buf.length);
                        if(n<0) { if(recording) throw new IOException("Microphone interrupted ("+n+")"); break; }
                        if(!paused && n>0) { n-=n%2; out.write(buf,0,n); samples+=n/2; }
                        if(System.currentTimeMillis()-previous>=2000) {
                            out.flush(); raw.getFD().sync(); flushed=samples*2;
                            app.db.update("part",part,"bytes",flushed); previous=System.currentTimeMillis();
                            if(app.getFilesDir().getUsableSpace()<100_000_000) throw new IOException("Recording stopped: storage nearly full");
                        }
                    }
                    out.flush(); raw.getFD().sync();
                } catch(Exception e) { error=e.getMessage(); }
                finally {
                    recording=false;app.stopService(new android.content.Intent(app,RecordingService.class)); app.db.update("part",part,"state","closed","bytes",audio.length()/2*2);
                    if(!error.isEmpty()) app.db.update("lecture",lecture,"status","interrupted","error",error);
                }
            },"lecture-capture"); thread.start(); return lecture;
        } catch(Exception e) { if(mic!=null) mic.release(); mic=null; recording=false;app.stopService(new android.content.Intent(app,RecordingService.class)); app.db.update("part",part,"state","closed"); app.db.update("lecture",lecture,"status","interrupted","error",e.getMessage()); throw new IOException(e); }
    }
    synchronized void stop(boolean interrupted) throws IOException {
        recording=false;
        if(mic!=null) { try { mic.stop(); } catch(IllegalStateException ignored) {} }
        if(thread!=null) try { thread.join(4000); if(thread.isAlive()) throw new IOException("Waiting for the microphone to close; try again"); } catch(InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
        if(mic!=null) { mic.release(); mic=null; } thread=null;
        app.db.update("lecture",lecture,"status",interrupted || !error.isEmpty()?"interrupted":"recorded","error",error);
    }
    boolean hasOpenCapture() { return thread!=null; }
}
