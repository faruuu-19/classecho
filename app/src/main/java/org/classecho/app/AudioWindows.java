package org.classecho.app;
import java.io.*;
import java.util.*;
import java.util.function.BooleanSupplier;

final class AudioWindows {
    static final class Window { long begin,end; boolean silent; Window(long b,long e,boolean s) {begin=b;end=e;silent=s;} }
    // Bound MOSS sections to 30 seconds on the phone; cut at a quiet 300 ms interval.
    static List<Window> prepare(File file,BooleanSupplier cancelled) throws IOException {
        List<Double> rms=new ArrayList<>(); long total=file.length()/2;
        try(InputStream in=new BufferedInputStream(new FileInputStream(file))) {
            byte[] frame=new byte[3200]; int n;
            while((n=readFrame(in,frame))>0) {
                if(cancelled.getAsBoolean()) throw new InterruptedIOException("Paused");
                double sum=0; for(int i=0;i+1<n;i+=2) { double v=(short)((frame[i]&255)|(frame[i+1]&255)<<8)/32768.0; sum+=v*v; }
                rms.add(Math.sqrt(sum/Math.max(1,n/2)));
            }
        }
        List<Window> out=new ArrayList<>(); int begin=0;
        while(begin<rms.size()) {
            int end=Math.min(begin+300,rms.size());
            if(end<rms.size()) {
                double best=Double.MAX_VALUE; int cut=end;
                for(int i=Math.max(begin+20,end-50);i<=Math.min(rms.size()-3,end-1);i++) {
                    double energy=rms.get(i)+rms.get(i+1)+rms.get(i+2); if(energy<best) { best=energy; cut=i+1; }
                } end=cut;
            }
            int voiced=0; for(int i=begin;i<end;i++) if(rms.get(i)>0.001) voiced++;
            out.add(new Window(begin*1600L,Math.min(total,end*1600L),total<32000 || voiced<3)); begin=end;
        } return out;
    }
    private static int readFrame(InputStream in,byte[] frame) throws IOException { int n=0,r; while(n<frame.length && (r=in.read(frame,n,frame.length-n))!=-1) n+=r; return n; }
}
