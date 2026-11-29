package org.classecho.app;

import java.util.*;
import java.util.regex.*;

/** Detect date wording independently of the subject of an announcement. */
final class DateMentions {
    private static final String MONTH="january|jan|february|feb|march|mar|april|apr|may|june|jun|july|jul|august|aug|september|sept|sep|october|oct|november|nov|december|dec";
    private static final String WORD_DAY="thirty[ -]first|twenty[ -](?:one|two|three|four|five|six|seven|eight|nine|first|second|third|fourth|fifth|sixth|seventh|eighth|ninth)|first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth|eleventh|twelfth|thirteenth|fourteenth|fifteenth|sixteenth|seventeenth|eighteenth|nineteenth|twentieth|thirtieth|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty|thirty";
    private static final String DAY="(?:\\d{1,2}(?:st|nd|rd|th)?|"+WORD_DAY+")";
    private static final String YEAR="(?:(?:19|20|21)\\d{2}|twenty[ -]twenty(?:[ -](?:one|two|three|four|five|six|seven|eight|nine))?)";
    private static final Pattern MENTION=Pattern.compile("(?<![\\p{L}\\p{N}])(?:"+
        "(?:"+MONTH+")\\.?\\s+"+DAY+"(?:,?\\s+"+YEAR+")?|"+
        DAY+"\\s+(?:of\\s+)?(?:"+MONTH+")\\.?(?:\\s+"+YEAR+")?|"+
        YEAR+"-\\d{2}-\\d{2}|\\d{1,2}[/-]\\d{1,2}(?:[/-]"+YEAR+")?|"+
        "(?:next\\s+|this\\s+)?(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)|"+
        "day after tomorrow|tomorrow|today|tonight|kal|parson?|aaj|"+
        "(?:next|this|last)\\s+(?:week|month|year)|in\\s+(?:\\d+|two)\\s+days|"+
        YEAR+"|کل|آج|پرسوں|جمعرات|جمعہ|اتوار|منگل|بدھ|پیر|ہفتہ|कल|आज|परसों"+
        ")(?![\\p{L}\\p{N}])",Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
    static List<String> find(String text) {
        List<String> result=new ArrayList<>();Matcher matcher=MENTION.matcher(text);
        while(matcher.find())result.add(matcher.group());
        return result;
    }
    static String normalize(String text) {
        String result=text.toLowerCase(Locale.ROOT);
        Matcher spokenYear=Pattern.compile("\\btwenty[ -]twenty(?:[ -](one|two|three|four|five|six|seven|eight|nine))?\\b").matcher(result);
        StringBuffer years=new StringBuffer();
        while(spokenYear.find()){String[] units={"","one","two","three","four","five","six","seven","eight","nine"};int year=2020;for(int i=1;i<units.length;i++)if(units[i].equals(spokenYear.group(1)))year+=i;spokenYear.appendReplacement(years,Integer.toString(year));}
        spokenYear.appendTail(years);result=years.toString();
        result=result.replaceAll("\\b([ap])\\s+\\.?m\\.?\\b","$1m");
        String[] abbreviations={"jan","feb","mar","apr","jun","jul","aug","sep","sept","oct","nov","dec"};
        String[] months={"january","february","march","april","june","july","august","september","september","october","november","december"};
        for(int i=0;i<months.length;i++)result=result.replaceAll("\\b"+abbreviations[i]+"\\b\\.?",months[i]);
        String[] cardinals={"one","two","three","four","five","six","seven","eight","nine","ten","eleven","twelve","thirteen","fourteen","fifteen","sixteen","seventeen","eighteen","nineteen","twenty","twenty one","twenty two","twenty three","twenty four","twenty five","twenty six","twenty seven","twenty eight","twenty nine","thirty","thirty one"};
        String[] ordinals={"first","second","third","fourth","fifth","sixth","seventh","eighth","ninth","tenth","eleventh","twelfth","thirteenth","fourteenth","fifteenth","sixteenth","seventeenth","eighteenth","nineteenth","twentieth","twenty first","twenty second","twenty third","twenty fourth","twenty fifth","twenty sixth","twenty seventh","twenty eighth","twenty ninth","thirtieth","thirty first"};
        // Longest phrases first, so 'twenty first' is one day, not '20 1'.
        Map<String,String> numbers=new HashMap<>();
        for(int i=0;i<31;i++){numbers.put(cardinals[i],""+(i+1));numbers.put(ordinals[i],""+(i+1));}
        List<String> keys=new ArrayList<>(numbers.keySet());keys.sort((a,b)->Integer.compare(b.length(),a.length()));
        for(String key:keys)result=result.replaceAll("\\b"+key.replace(" ","[ -]")+"\\b",numbers.get(key));
        return result;
    }
}
