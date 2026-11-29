package org.classecho.app;

import android.app.DownloadManager;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import org.json.JSONObject;
import java.io.*;
import java.util.concurrent.*;

/** Android owns persistent downloads, connectivity changes, and HTTP retries. */
final class ModelDownloads {
    private final ClassEchoApp app;
    private final DownloadManager manager;
    private final SharedPreferences prefs;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor();
    private ScheduledFuture<?> watcher;
    volatile String status="Preparing offline setup…";
    volatile boolean error,complete;
    volatile int progress;
    ModelDownloads(ClassEchoApp app) {this.app=app;manager=app.getSystemService(DownloadManager.class);prefs=app.getSharedPreferences("models",0);}
    void start() {worker.execute(()->begin(false,false));}
    void retry() {worker.execute(()->begin(true,false));}
    void useMobileData() {worker.execute(()->begin(true,true));}
    private void begin(boolean retry,boolean mobile) {
        try {
            if(watcher!=null)watcher.cancel(false);
            if(Models.installed(app,"asr") && Models.installed(app,"llm")){complete=true;error=false;progress=100;status="Ready offline";return;}
            boolean allowMobile=mobile || prefs.getBoolean("allow_mobile_downloads",false);
            if(mobile)prefs.edit().putBoolean("allow_mobile_downloads",true).apply();
            File folder=Models.downloadDirectory(app);
            long needed=500_000_000L;
            for(String kind:new String[]{"asr","llm"})if(!Models.installed(app,kind)) {
                JSONObject spec=Models.spec(app,kind);long existing=new File(folder,spec.getString("filename")+".download").length();
                needed+=Math.max(0,spec.getLong("bytes")-existing);
            }
            if(folder.getUsableSpace()<needed)throw new IOException("Free about 2.4 GB to finish offline setup.");
            error=false;complete=false;
            for(String kind:new String[]{"asr","llm"}) {
                if(Models.installed(app,kind))continue;
                long id=prefs.getLong(kind+"_download_id",0);
                if(id!=0 && retry)try(Cursor cursor=manager.query(new DownloadManager.Query().setFilterById(id))) {
                    int state=cursor!=null && cursor.moveToFirst()?cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)):DownloadManager.STATUS_FAILED;
                    if(state==DownloadManager.STATUS_FAILED || prefs.getBoolean(kind+"_corrupt",false) || mobile && state!=DownloadManager.STATUS_SUCCESSFUL) {
                        manager.remove(id);prefs.edit().remove(kind+"_download_id").remove(kind+"_corrupt").apply();id=0;
                    }
                }
                if(id!=0)try(Cursor cursor=manager.query(new DownloadManager.Query().setFilterById(id))) {
                    if(cursor==null || !cursor.moveToFirst()) {prefs.edit().remove(kind+"_download_id").apply();id=0;}
                }
                if(id==0) {
                    JSONObject spec=Models.spec(app,kind);File temp=new File(folder,spec.getString("filename")+".download");
                    if(temp.exists() && !temp.delete())throw new IOException("Cannot resume setup. Restart the app.");
                    DownloadManager.Request request=new DownloadManager.Request(Uri.parse(spec.getString("url")))
                        .setTitle("ClassEcho · "+(kind.equals("asr")?"Speech recognition":"Study notes"))
                        .setDescription("Offline setup")
                        .setDestinationUri(Uri.fromFile(temp)).setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                        .setAllowedOverRoaming(false).setAllowedOverMetered(allowMobile);
                    if(!allowMobile)request.setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI);
                    id=manager.enqueue(request);prefs.edit().putLong(kind+"_download_id",id).apply();
                }
            }
            status=allowMobile?"Downloading offline features…":"Downloading over Wi-Fi…";
            watcher=worker.scheduleWithFixedDelay(this::inspect,0,2,TimeUnit.SECONDS);
        } catch(Exception e) {fail(e.getMessage());}
    }
    private void inspect() {
        try {
            long bytes=0,total=0;boolean waiting=false,failed=false,all=true;
            for(String kind:new String[]{"asr","llm"}) {
                JSONObject spec=Models.spec(app,kind);long expected=spec.getLong("bytes");total+=expected;
                if(Models.installed(app,kind)) {bytes+=expected;continue;}
                all=false;long id=prefs.getLong(kind+"_download_id",0);
                try(Cursor cursor=manager.query(new DownloadManager.Query().setFilterById(id))) {
                    if(cursor==null || !cursor.moveToFirst()){failed=true;continue;}
                    int state=cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                    bytes+=Math.min(expected,Math.max(0,cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))));
                    if(state==DownloadManager.STATUS_SUCCESSFUL) {
                        status="Verifying "+(kind.equals("asr")?"speech recognition…":"study notes…");
                        if(prefs.getBoolean(kind+"_corrupt",false)){failed=true;continue;}
                        File file=Models.downloaded(app,kind);
                        try {ModelFiles.install(new File(file.getPath()+".download"),file,expected,spec.getString("sha256"));}
                        catch(Exception e){prefs.edit().putBoolean(kind+"_corrupt",true).apply();failed=true;continue;}
                        prefs.edit().putBoolean(kind+"_downloaded",true).putString(kind+"_sha",spec.getString("sha256")).remove(kind+"_download_id").apply();
                    } else if(state==DownloadManager.STATUS_FAILED)failed=true;
                    else if(state==DownloadManager.STATUS_PAUSED || state==DownloadManager.STATUS_PENDING)waiting=true;
                }
            }
            progress=total==0?0:(int)(bytes*100/total);
            complete=Models.installed(app,"asr") && Models.installed(app,"llm");
            if(complete) {status="Ready offline";progress=100;error=false;if(watcher!=null)watcher.cancel(false);return;}
            if(failed) {error=true;status="Setup interrupted. Tap Retry.";return;}
            status=waiting?(prefs.getBoolean("allow_mobile_downloads",false)?"Waiting for connection…":"Waiting for Wi-Fi…"):
                "Downloading · "+progress+"% of 1.82 GB";
        } catch(Exception e){fail(e.getMessage());}
    }
    private void fail(String message) {error=true;status=message==null?"Setup interrupted. Tap Retry.":message;if(watcher!=null)watcher.cancel(false);}
}
