package org.classecho.app;
import android.test.ActivityInstrumentationTestCase2;
import android.app.*;
import java.io.*;

/** Explicit short microphone check; removes only its own newly-created test lecture/audio. */
public final class BackgroundRecordingTest extends ActivityInstrumentationTestCase2<MainActivity>{
    public BackgroundRecordingTest(){super(MainActivity.class);}
    public void testMicrophoneKeepsCapturingAfterMinimize()throws Exception{
        MainActivity activity=getActivity();ClassEchoApp app=(ClassEchoApp)activity.getApplication();long until=System.currentTimeMillis()+30000;
        while(app.pipeline.busy.get()&&System.currentTimeMillis()<until)Thread.sleep(100);
        assertFalse(app.recorder.hasOpenCapture());assertFalse(app.pipeline.busy.get());
        ClassroomClient account=new ClassroomClient(activity);assertTrue("Connect Google before the microphone check",account.connected());assertFalse("Choose a class first",account.courseId().isEmpty());
        final long[] lecture={0};
        try{
            runTestOnUiThread(()->{try{lecture[0]=app.recorder.start(0,"__background_recording_test__","auto");}catch(Exception error){throw new RuntimeException(error);}});
            Thread.sleep(1000);long before=app.recorder.samples;
            runTestOnUiThread(()->activity.moveTaskToBack(true));Thread.sleep(2500);
            assertTrue("Recording must remain active after minimize",app.recorder.recording);assertTrue("Microphone samples must keep arriving",app.recorder.samples>before+16000);
            boolean visible=false;for(android.service.notification.StatusBarNotification n:activity.getSystemService(NotificationManager.class).getActiveNotifications())if(n.getId()==4302)visible=true;assertTrue("Ongoing recording notification must remain visible",visible);
        }catch(Throwable error){throw new AssertionError(error);}finally{
            if(app.recorder.hasOpenCapture())app.recorder.stop(false);
            if(lecture[0]>0&&app.db.lecture(lecture[0]).s("title").equals("__background_recording_test__")){
                for(Db.Row part:app.db.rows("SELECT path FROM part WHERE lecture=?",lecture[0])){File file=new File(part.s("path")).getCanonicalFile();if(file.getPath().startsWith(new File(activity.getFilesDir(),"recordings/"+lecture[0]).getCanonicalPath()+File.separator))file.delete();}
                app.db.exec("DELETE FROM lecture WHERE id=?",lecture[0]);
            }
        }
    }
}
