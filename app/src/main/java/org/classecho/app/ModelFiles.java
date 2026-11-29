package org.classecho.app;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.function.BooleanSupplier;

final class ModelFiles {
    static String hash(File file,BooleanSupplier cancelled) throws Exception {
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new BufferedInputStream(new FileInputStream(file))) {
            byte[] buffer=new byte[262144];int n;
            while((n=in.read(buffer))!=-1) {if(cancelled.getAsBoolean())throw new InterruptedIOException("Paused");digest.update(buffer,0,n);}
        }
        StringBuilder result=new StringBuilder();for(byte b:digest.digest())result.append(String.format(Locale.ROOT,"%02x",b&255));return result.toString();
    }
    static void install(File downloaded,File destination,long bytes,String sha) throws Exception {
        if(downloaded.length()!=bytes || !hash(downloaded,()->false).equals(sha))throw new IOException("Download verification failed. Retry setup.");
        try {Files.move(downloaded.toPath(),destination.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
        catch(AtomicMoveNotSupportedException e) {Files.move(downloaded.toPath(),destination.toPath(),StandardCopyOption.REPLACE_EXISTING);}
    }
}
