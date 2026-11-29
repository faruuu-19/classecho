package org.classecho.app;

import android.os.Build;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.*;

/** Display-only romanization. Source text and evidence offsets never change. */
final class RomanUrdu {
    private static final Pattern SCRIPT=Pattern.compile("[[\\p{InDevanagari}\\p{InArabic}\\p{InArabic_Presentation_Forms_A}\\p{InArabic_Presentation_Forms_B}]&&[\\p{L}\\p{M}]]+");
    private static final Map<String,String> CACHE=new LinkedHashMap<String,String>(256,.75f,true) {
        protected boolean removeEldestEntry(Map.Entry<String,String> entry) {return size()>512;}
    };
    static boolean needsRoman(String text) {return text!=null && SCRIPT.matcher(text).find();}
    static synchronized String display(String text) {
        if(!needsRoman(text))return text;
        String cached=CACHE.get(text);if(cached!=null)return cached;
        // Android 8/9 keep the source readable if the platform has no transliterator.
        if(Build.VERSION.SDK_INT<29)return text;
        Matcher words=SCRIPT.matcher(text);StringBuffer out=new StringBuffer();
        while(words.find()) {
            String word=words.group();String roman=common(word);
            if(roman==null)roman=Platform.convert(word);
            words.appendReplacement(out,Matcher.quoteReplacement(roman));
        }
        words.appendTail(out);String result=out.toString();CACHE.put(text,result);return result;
    }
    private static String common(String word) {
        switch(word) {
            case "आप":case "آپ":return "aap";
            case "लोगों":case "لوگوں":return "logon";
            case "का":case "کا":return "ka";
            case "को":case "کو":return "ko";
            case "होगा":case "ہوگا":return "hoga";
            case "उसके":case "اسکے":return "uske";
            case "साथ":case "ساتھ":return "saath";
            case "जहाँ":case "जहां":case "جہاں":return "jahan";
            case "पर":case "پر":return "par";
            case "मैं":case "میں":return "main";
            case "आपको":case "آپکو":return "aapko";
            case "दिखाऊंगी":case "दिखाऊँगी":return "dikhaungi";
            case "है":case "ہے":return "hai";
            case "कल":case "کل":return "kal";
            case "तक":case "تک":return "tak";
            default:return null;
        }
    }
    @android.annotation.TargetApi(29)
    private static final class Platform {
        private static final android.icu.text.Transliterator LATIN=android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII");
        static String convert(String word) {return LATIN.transliterate(word);}
    }
}
