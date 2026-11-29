package org.classecho.app;
import android.test.ActivityInstrumentationTestCase2;
import android.app.*;
import android.os.Bundle;
import android.view.KeyEvent;
import java.lang.reflect.*;
import java.util.concurrent.*;

public final class BackgroundJobsTest extends ActivityInstrumentationTestCase2<MainActivity>{
    public BackgroundJobsTest(){super(MainActivity.class);}
    public void testJobContinuesAfterHomeAndPostsCompletion()throws Exception{
        MainActivity activity=getActivity();ClassEchoApp app=(ClassEchoApp)activity.getApplication();long until=System.currentTimeMillis()+30000;
        while(app.pipeline.busy.get()&&System.currentTimeMillis()<until)Thread.sleep(100);
        assertFalse(app.recorder.hasOpenCapture());assertFalse(app.pipeline.busy.get());
        long lecture=app.db.add("lecture","title","__background_job_test__","created",System.currentTimeMillis(),"tz","Asia/Karachi");
        CountDownLatch started=new CountDownLatch(1),release=new CountDownLatch(1);Class<?> work=Class.forName("org.classecho.app.Pipeline$Work");
        Object action=Proxy.newProxyInstance(work.getClassLoader(),new Class<?>[]{work},(p,m,a)->{started.countDown();if(!release.await(20,TimeUnit.SECONDS))throw new java.io.IOException("Test timed out");return null;});
        Method submit=Pipeline.class.getDeclaredMethod("submit",long.class,work);submit.setAccessible(true);
        try{
            final boolean[] accepted={false};runTestOnUiThread(()->{try{accepted[0]=(Boolean)submit.invoke(app.pipeline,lecture,action);}catch(Exception e){throw new RuntimeException(e);}});assertTrue(accepted[0]);assertTrue(started.await(10,TimeUnit.SECONDS));
            runTestOnUiThread(()->activity.moveTaskToBack(true));Thread.sleep(500);assertTrue("Job must survive leaving the app",app.pipeline.busy.get());
            release.countDown();until=System.currentTimeMillis()+10000;while(app.pipeline.busy.get()&&System.currentTimeMillis()<until)Thread.sleep(100);assertFalse(app.pipeline.busy.get());
            boolean found=false;for(android.service.notification.StatusBarNotification item:activity.getSystemService(NotificationManager.class).getActiveNotifications())if(item.getId()==lecture&&"job:lecture".equals(item.getTag())){found=true;assertEquals("Lecture processing complete",item.getNotification().extras.getString(Notification.EXTRA_TITLE));assertNotNull(item.getNotification().contentIntent);}
            assertTrue("Completion notification must be posted",found);
        }catch(Throwable error){throw new AssertionError(error);}finally{release.countDown();activity.getSystemService(NotificationManager.class).cancel("job:lecture",(int)lecture);app.db.exec("DELETE FROM lecture WHERE id=?",lecture);}
    }
}
