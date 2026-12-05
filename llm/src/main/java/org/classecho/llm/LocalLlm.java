package org.classecho.llm;

public final class LocalLlm {
    private static boolean available;
    static { try { System.loadLibrary("classecho_llm"); available=true; } catch(UnsatisfiedLinkError ignored) {} }
    public static boolean available() { return available; }
    public static native long open(String path);
    public static native int tokens(long handle, String prompt);
    public static native String generate(long handle, String prompt);
    public static native String composeEmail(long handle, String prompt);
    public static native String performance();
    public static native String composeEvents(long handle, String prompt, long[] eventIds);
    public static native void cancel();
    public static native void close(long handle);
}
