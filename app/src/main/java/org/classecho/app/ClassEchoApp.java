package org.classecho.app;
import android.app.Application;
import java.io.*;

public class ClassEchoApp extends Application {
    Db db; Pipeline pipeline; LectureRecorder recorder; ModelDownloads downloads;
    @Override public void onCreate() {
        super.onCreate(); db=new Db(this);
        db.exec("UPDATE lecture SET status='paused',error='Processing interrupted; tap Continue' WHERE status IN ('transcribing','analyzing')");
        db.exec("UPDATE lecture SET status='interrupted',error='Recording interrupted; captured audio recovered' WHERE status='recording'");
        for(Db.Row p:db.rows("SELECT * FROM part WHERE state='open'")) db.update("part",p.n("id"),"state","closed","bytes",new File(p.s("path")).length()/2*2);
        db.exec("UPDATE window SET state='pending' WHERE state='running'");
        db.exec("UPDATE unit SET state='pending' WHERE state='running'");
        try(PhoneMail mail=new PhoneMail(this)){mail.recoverInterrupted();}PhoneMail.schedule(this);
        recorder=new LectureRecorder(this);downloads=new ModelDownloads(this); pipeline=new Pipeline(this);
    }
}
