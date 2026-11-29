package org.classecho.app;
import android.media.*;
import java.io.*;
final class Playback {
    private volatile boolean playing;
    private volatile AudioTrack track;
    synchronized void stop() { playing=false; AudioTrack t=track; if(t!=null) try { t.pause(); t.flush(); } catch(IllegalStateException ignored) {} }
    synchronized void play(File file,long startMs,long durationMs) throws IOException {
        stop(); if(track!=null) throw new IOException("Wait a moment for previous playback to stop");
        if(!file.isFile()) throw new IOException("Source audio was deleted");
        playing=true;
        new Thread(()-> {
            AudioTrack audio=null;
            try(RandomAccessFile input=new RandomAccessFile(file,"r")) {
                audio=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(16000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(Math.max(8192,AudioTrack.getMinBufferSize(16000,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT))).build();
                track=audio; audio.play(); input.seek(startMs*32); byte[] buffer=new byte[4096]; long remain=durationMs*32;
                while(playing && remain>0) { int n=input.read(buffer,0,(int)Math.min(buffer.length,remain)); if(n<0) break; int offset=0; while(playing && offset<n) { int wrote=audio.write(buffer,offset,n-offset); if(wrote<=0) break; offset+=wrote; } remain-=n; }
                if(playing) { long until=System.currentTimeMillis()+300; while(playing && System.currentTimeMillis()<until) Thread.sleep(25); }
            } catch(Exception ignored) {} finally { if(audio!=null) { try {audio.stop();} catch(IllegalStateException ignored) {} audio.release(); } track=null; playing=false; }
        },"source-playback").start();
    }
}
