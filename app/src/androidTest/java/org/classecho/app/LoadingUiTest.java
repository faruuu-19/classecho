package org.classecho.app;

import android.test.ActivityInstrumentationTestCase2;
import android.view.View;
import android.widget.TextView;
import java.lang.reflect.*;
import java.util.concurrent.*;
import org.json.JSONObject;

public class LoadingUiTest extends ActivityInstrumentationTestCase2<MainActivity> {
    public LoadingUiTest(){super(MainActivity.class);}
    public void testBlockingWorkShowsAndClearsLoading() throws Exception {
        MainActivity activity=getActivity();getInstrumentation().waitForIdleSync();
        ClassEchoApp application=(ClassEchoApp)activity.getApplication();
        long until=System.currentTimeMillis()+30000;while(application.pipeline.busy.get()&&System.currentTimeMillis()<until)Thread.sleep(100);
        assertFalse("Startup must finish before testing loading",application.pipeline.busy.get());
        CountDownLatch release=new CountDownLatch(1),finished=new CountDownLatch(1);
        Class<?> work=Class.forName("org.classecho.app.MainActivity$ClassWork"),result=Class.forName("org.classecho.app.MainActivity$ClassResult");
        Object worker=Proxy.newProxyInstance(work.getClassLoader(),new Class<?>[]{work},(p,m,a)->{if(!release.await(10,TimeUnit.SECONDS))throw new Exception("Timed out");return new JSONObject();});
        Object callback=Proxy.newProxyInstance(result.getClassLoader(),new Class<?>[]{result},(p,m,a)->{finished.countDown();return null;});
        Method request=MainActivity.class.getDeclaredMethod("classRequest",String.class,work,result);request.setAccessible(true);
        Field overlay=MainActivity.class.getDeclaredField("loadingOverlay"),message=MainActivity.class.getDeclaredField("loadingMessage");overlay.setAccessible(true);message.setAccessible(true);
        try {
            runTestOnUiThread(()->{try{request.invoke(activity,"Sending test email",worker,callback);}catch(Exception e){throw new RuntimeException(e);}});
            assertEquals(View.VISIBLE,((View)overlay.get(activity)).getVisibility());
            assertTrue(((View)overlay.get(activity)).isClickable());
            assertEquals("Sending test email",((TextView)message.get(activity)).getText().toString());
        } catch(Throwable t){throw new AssertionError(t);} finally {release.countDown();}
        assertTrue(finished.await(10,TimeUnit.SECONDS));getInstrumentation().waitForIdleSync();
        assertEquals(View.GONE,((View)overlay.get(activity)).getVisibility());
    }
}
