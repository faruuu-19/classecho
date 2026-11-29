package org.classecho.app;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Boundary and interruption regressions independent of Android. */
public final class BoundaryTest {
    private static void check(boolean value,String message) {
        if(!value) throw new AssertionError(message);
    }
    public static void main(String[] args)throws Exception {
        Path pcm=Files.createTempFile("classecho-boundary", ".pcm");
        try {
            check(AudioWindows.prepare(pcm.toFile(),()->false).isEmpty(),"Empty audio has no inference windows");
            for(int samples:new int[]{1,1599,1600,1601,31999,32000,479999,480000,480001,960123}) {
                byte[] audio=new byte[samples*2];
                for(int i=1;i<audio.length;i+=2) audio[i]=20;
                Files.write(pcm,audio);
                long end=0;
                for(AudioWindows.Window window:AudioWindows.prepare(pcm.toFile(),()->false)) {
                    check(window.begin==end,"No gaps at partial-frame boundary: "+samples);
                    check(window.end>window.begin,"No empty windows: "+samples);
                    check(window.end-window.begin<=480000,"Window exceeds 30 seconds");
                    end=window.end;
                }
                check(end==samples,"Final samples dropped: "+samples);
            }
            try {
                AudioWindows.prepare(pcm.toFile(),()->true);
                throw new AssertionError("Audio preparation ignored cancellation");
            } catch(InterruptedIOException expected) {}
        } finally {Files.deleteIfExists(pcm);}
        String text="DESCRIPTION:"+"😀اردو,é;\\".repeat(100);
        String folded=CalendarExport.line(text);
        check(folded.replace("\r\n ","").equals(text+"\r\n"),"Folding changes Unicode content");
        for(String line:folded.split("\r\n"))
            check(line.getBytes(StandardCharsets.UTF_8).length<=75,"Calendar line exceeds byte limit");
        String event=CalendarExport.event(1,"Quiz\r\nBEGIN:VEVENT","2028-02-29","","Asia/Karachi", "source");
        check(event.contains("DTEND;VALUE=DATE:20280301\r\n"),"Leap-day all-day event ends next day");
        check(!event.contains("\r\nBEGIN:VEVENT\r\n"),"Title injected a calendar component");
        check(CalendarExport.event(1,"undated","","","Asia/Karachi","").isEmpty(),"Undated task exported as event");
        System.out.println("Audio boundary, cancellation, Unicode and calendar checks passed");
    }
}
