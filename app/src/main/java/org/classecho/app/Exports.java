package org.classecho.app;
import android.app.Activity;
import android.content.*;
import android.net.Uri;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;

final class Exports {
    static Db.Row requireApproved(Db db,long lecture) throws IOException {
        Db.Row l=db.lecture(lecture);
        if(!l.s("status").equals("analyzed")) throw new IOException("Complete notes processing before sharing");
        if(l.n("reviewed_rev")!=l.n("revision") || l.n("reviewed_rev")==0) throw new IOException("Review and approve this transcript and its notes before sharing");
        if(l.n("notes_rev")!=l.n("revision")) throw new IOException("Regenerate and review notes for the current transcript first");
        return l;
    }
    static void confirmReview(Db db,long lecture,boolean confirmed) throws IOException {
        if(!confirmed)throw new IOException("Check that you reviewed the transcript, notes and email.");
        Db.Row l=db.lecture(lecture);
        if(!l.s("status").equals("analyzed") || l.n("notes_rev")!=l.n("revision") || db.one("SELECT COUNT(*) AS n FROM window WHERE lecture=? AND state!='done'",lecture).n("n")>0)
            throw new IOException("Finish processing and review the current notes before sharing.");
        db.update("lecture",lecture,"reviewed_rev",l.n("revision"));
    }
    static void share(Activity a,Db db,long lecture,String format) throws Exception {
        Db.Row l=requireApproved(db,lecture);
        String content;
        if(format.equals("ics")) {
            android.content.SharedPreferences prefs=a.getSharedPreferences("identity",0); String instance=prefs.getString("instance","");
            if(instance.isEmpty()) { instance=java.util.UUID.randomUUID().toString(); prefs.edit().putString("instance",instance).apply(); }
            StringBuilder b=new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//ClassEcho//Offline//EN\r\nCALSCALE:GREGORIAN\r\n");
            for(Db.Row t:db.tasks(lecture)) if(t.s("state").equals("approved")) b.append(CalendarExport.event(instance+"-"+t.n("id"),t.s("title"),t.s("date"),t.s("time"),l.s("tz"),t.s("quote")));
            content=b+"END:VCALENDAR\r\n";
        } else if(format.equals("json")) {
            JSONArray segments=new JSONArray(),tasks=new JSONArray(); for(Db.Row s:db.segments(lecture)) segments.put(Db.obj("id",s.n("id"),"startMs",s.n("start_ms"),"endMs",s.n("end_ms"),"text",s.s("text"),"speaker",s.s("speaker"),"speakerScope",s.s("speaker_scope")));
            for(Db.Row t:db.tasks(lecture)) if(t.s("state").equals("approved")) tasks.put(Db.obj("title",t.s("title"),"date",t.s("date"),"time",t.s("time"),"timeSource",t.s("time_source"),"evidence",t.s("quote"),"reviewer",t.s("reviewer")));
            content=Db.obj("title",l.s("title"),"lectureDate",Instant.ofEpochMilli(l.n("created")).toString(),"timezone",l.s("tz"),"reviewer",l.s("reviewer"),"notesOrigin",l.s("notes_origin"),"notes",Db.array(l.s("notes")),"transcript",segments,"approvedTasks",tasks).toString(2);
        } else {
            StringBuilder b=new StringBuilder("# "+l.s("title")+"\n\nReviewed on this device"+(l.s("reviewer").isEmpty()?".":" by "+l.s("reviewer")+". Identity is not authenticated.")+"\n\n## Notes ("+l.s("notes_origin")+")\n\n");
            JSONArray notes=Db.array(l.s("notes")); for(int i=0;i<notes.length();i++) { JSONObject n=notes.optJSONObject(i); b.append("- ").append(n.optString("text")).append(" [S").append(n.optLong("segment")).append("]\n"); }
            b.append("\n## Approved tasks\n\n"); for(Db.Row t:db.tasks(lecture)) if(t.s("state").equals("approved")) b.append("- ").append(t.s("title")).append(" · ").append(t.s("date").isEmpty()?"No confirmed date":t.s("date")).append(' ').append(t.s("time")).append("\n");
            b.append("\n## Transcript\n\n"); for(Db.Row s:db.segments(lecture)) b.append('[').append(stamp(s.n("start_ms"))).append("] ").append(s.s("speaker_scope")).append(":").append(s.s("speaker")).append(" ").append(s.s("text")).append("\n\n");
            content=b.toString();
        }
        File root=new File(a.getCacheDir(),"exports"); if(!root.isDirectory() && !root.mkdirs()) throw new IOException("Cannot create export folder");
        // Each explicit export has a fresh name so previously shared URIs are not overwritten.
        File out=new File(root,"ClassEcho-"+lecture+"-"+System.currentTimeMillis()+"."+format);
        try(OutputStream stream=new FileOutputStream(out)) { stream.write(content.getBytes(StandardCharsets.UTF_8)); }
        Uri uri=new Uri.Builder().scheme("content").authority("org.classecho.app.exports").appendPath(out.getName()).build();
        Intent share=new Intent(Intent.ACTION_SEND).setType(format.equals("ics")?"text/calendar":format.equals("json")?"application/json":"text/plain")
            .putExtra(Intent.EXTRA_STREAM,uri).putExtra(Intent.EXTRA_SUBJECT,l.s("title")).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        share.setClipData(ClipData.newRawUri("Approved ClassEcho export",uri)); a.startActivity(Intent.createChooser(share,"Share approved results"));
    }
    static String stamp(long ms) { long sec=ms/1000; return String.format(java.util.Locale.ROOT,"%02d:%02d",sec/60,sec%60); }
}
