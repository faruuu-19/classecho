package org.classecho.app;
import android.test.AndroidTestCase;
public class RomanUrduTest extends AndroidTestCase {
 public void testMixedScriptKeepsEnglishAndDates() {
  if(android.os.Build.VERSION.SDK_INT<29)return;
  String source="And आप लोगों का quiz होगा next Thursday को. Feb 19, 2027 at 5 PM";
  String shown=RomanUrdu.display(source);
  assertEquals("And aap logon ka quiz hoga next Thursday ko. Feb 19, 2027 at 5 PM",shown);
  assertTrue(source.contains("आप"));assertEquals(shown,RomanUrdu.display(shown));
 }
 public void testAlreadyRomanRemainsUnchanged(){String text="Kal tak assignment jama karva de, next Friday ko quiz hoga lazmi.";assertEquals(text,RomanUrdu.display(text));}
 public void testUrduDisplay(){if(android.os.Build.VERSION.SDK_INT<29)return;assertEquals("aap ka quiz kal",RomanUrdu.display("آپ کا quiz کل"));}
}
