package org.classecho.app;
import android.content.*;
import android.net.Uri;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.BooleanSupplier;

final class Models {
    static JSONObject spec(Context c,String kind) {
        try(InputStream in=c.getAssets().open("active-models.json");ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1)out.write(b,0,n);
            return new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8)).getJSONObject(kind);
        }catch(Exception e){throw new IllegalStateException("Cannot read model manifest",e);}
    }
    static File downloadDirectory(Context c)throws IOException{File root=c.getExternalFilesDir(null);if(root==null)throw new IOException("Model storage is unavailable");File folder=new File(root,"offline-models");if(!folder.isDirectory() && !folder.mkdirs())throw new IOException("Cannot prepare offline storage");return folder;}
    static File downloaded(Context c,String kind)throws IOException{return new File(downloadDirectory(c),spec(c,kind).optString("filename"));}
    static File file(Context c,String kind){if(c.getSharedPreferences("models",0).getBoolean(kind+"_downloaded",false))try{return downloaded(c,kind);}catch(IOException ignored){}return new File(c.getFilesDir(),spec(c,kind).optString("filename"));}
    static File asr(Context c){return file(c,"asr");}
    static File llm(Context c){return file(c,"llm");}
    static String llmId(Context c){return c.getSharedPreferences("models",0).getString("llm_sha","");}
    static boolean installed(Context c,String kind){JSONObject s=spec(c,kind);return file(c,kind).length()==s.optLong("bytes") && c.getSharedPreferences("models",0).getString(kind+"_sha","").equals(s.optString("sha256"));}
    static String hash(File f,BooleanSupplier cancelled)throws Exception{
        MessageDigest d=MessageDigest.getInstance("SHA-256");try(InputStream in=new BufferedInputStream(new FileInputStream(f))){byte[] b=new byte[262144];int n;while((n=in.read(b))!=-1){if(cancelled.getAsBoolean())throw new InterruptedIOException("Paused");d.update(b,0,n);}}
        StringBuilder s=new StringBuilder();for(byte b:d.digest())s.append(String.format(Locale.ROOT,"%02x",b&255));return s.toString();
    }
    static void prepareAsr(Context c)throws Exception{
        for(String kind:new String[]{"asr","llm"}){
            JSONObject s=spec(c,kind);File f=file(c,kind);
            if(!f.exists()) {File candidate=new File(c.getFilesDir(),s.optString("filename"));if(candidate.exists()){f=candidate;c.getSharedPreferences("models",0).edit().putBoolean(kind+"_downloaded",false).apply();}
                else try{candidate=downloaded(c,kind);if(candidate.exists()){f=candidate;c.getSharedPreferences("models",0).edit().putBoolean(kind+"_downloaded",true).apply();}}catch(IOException ignored){}
            }
            if(f.exists() && f.length()==s.optLong("bytes") && hash(f,()->false).equals(s.optString("sha256"))) c.getSharedPreferences("models",0).edit().putString(kind+"_sha",s.optString("sha256")).apply();
            else c.getSharedPreferences("models",0).edit().remove(kind+"_sha").apply();
        }
    }
    static String importLlm(Context c,Uri uri,BooleanSupplier cancelled)throws Exception{return importModel(c,uri,"llm",cancelled);}
    static String importModel(Context c,Uri uri,String kind,BooleanSupplier cancelled)throws Exception{
        JSONObject s=spec(c,kind);long expected=s.optLong("bytes");
        if(c.getFilesDir().getUsableSpace()<expected+500_000_000L)throw new IOException("Need model size plus 500 MB free space");
        File temp=new File(c.getFilesDir(),kind+".partial");
        try{
            long total=0;try(InputStream in=c.getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(temp)){
                if(in==null)throw new IOException("Cannot open selected model");byte[] b=new byte[262144];int n;
                while((n=in.read(b))!=-1){if(cancelled.getAsBoolean())throw new InterruptedIOException("Paused");total+=n;if(total>expected || c.getFilesDir().getUsableSpace()<500_000_000L)throw new IOException("Wrong model size or insufficient storage");out.write(b,0,n);}
            }
            if(total!=expected || !hash(temp,cancelled).equals(s.optString("sha256")))throw new IOException("Select the pinned "+s.optString("label")+" file; checksum mismatch");
            Files.move(temp.toPath(),new File(c.getFilesDir(),s.optString("filename")).toPath(),StandardCopyOption.REPLACE_EXISTING);
            c.getSharedPreferences("models",0).edit().putBoolean(kind+"_downloaded",false).putString(kind+"_sha",s.optString("sha256")).apply();return s.optString("label");
        }finally{if(temp.exists())temp.delete();}
    }
}
