package org.classecho.app;
final class Asr {
    static { System.loadLibrary("classecho"); }
    static native void reset();
    static native long open(String path);
    static native String run(long handle,String path,long begin,long end,String language,int threads);
    static native void cancel();
    static native void close(long handle);
}
