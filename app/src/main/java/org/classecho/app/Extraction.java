package org.classecho.app;
import java.util.*;
import java.util.regex.*;

final class Extraction {
    static final Pattern CUE=Pattern.compile("\\b(due|deadline|submit|assignment|quiz|exam|project|presentation|reading|homework|jama|actually|instead)\\b|جمع|اسائن|کوئز|امتحان|پروجیکٹ",Pattern.CASE_INSENSITIVE|Pattern.UNICODE_CASE);
    static final class Candidate {
        String title,key,quote,due; boolean change,dateOnly;
    }
    private static final Pattern KIND=Pattern.compile("\\b(assignment|quiz|exam|project|presentation|reading|homework)(?:\\s+(?:number\\s+)?(\\d+|one|two|three|four|five))?\\b");
    private static Set<String> kinds(String text) {
        Set<String> keys=new LinkedHashSet<>(); Matcher m=KIND.matcher(text.toLowerCase(Locale.ROOT));
        while(m.find()) keys.add(m.group(1)+(m.group(2)==null?"":":"+number(m.group(2))));
        return keys;
    }
    static String modelTaskKey(String title,String quote) {
        Set<String> keys=kinds(title); if(keys.size()==1) return keys.iterator().next();
        keys=kinds(quote); if(keys.size()==1) return keys.iterator().next();
        return "llm:"+normalized(title).toLowerCase(Locale.ROOT);
    }
    static List<Candidate> scan(String text) {
        List<Candidate> out=new ArrayList<>();
        for(String sentence:clauses(text).split("\\n|(?<=[!?۔])\\s+|(?<=\\.)(?!\\d)\\s+(?!\\d)")) {
            if(lectureFraming(sentence))continue;
            List<String> dates=DateMentions.find(sentence);
            if(!CUE.matcher(sentence).find() && dates.isEmpty())continue;
            Candidate c=new Candidate(); c.quote=sentence.trim(); String lower=sentence.toLowerCase(Locale.ROOT);
            Matcher m=Pattern.compile("\\b(assignment|quiz|exam|project|presentation|reading|homework)(?:\\s+(?:number\\s+)?(\\d+|one|two|three|four|five))?\\b").matcher(lower);
            if(m.find()) { c.title=m.group(); c.key=m.group(1)+(m.group(2)==null?"":":"+number(m.group(2))); }
            else { c.title=sentence.length()>65?sentence.substring(0,65)+"…":sentence; c.key="announcement:"+Integer.toHexString(sentence.hashCode()); }
            c.dateOnly=!CUE.matcher(sentence).find();
            c.change=lower.matches(".*\\b(actually|instead|change|make it)\\b.*") || lower.contains("تبدیل");
            if(dates.size()>1) {
                for(String date:new LinkedHashSet<>(dates)) {Candidate separate=new Candidate();separate.title=c.title+" · "+date;
                    separate.key=c.key+":date:"+DateMentions.normalize(date);separate.quote=c.quote;separate.due=date;separate.dateOnly=c.dateOnly;separate.change=c.change;out.add(separate);}
            } else {c.due=c.quote;out.add(c);}
        } return out;
    }
    static boolean lectureFraming(String text) {
        String value=text.toLowerCase(Locale.ROOT).trim();
        return value.matches("^(?:today|tonight|aaj)[, :]*\\s+(?:(?:we|i)(?:['\u2019]re| am| are| will| shall)?\\s+(?:be\\s+)?(?:going to\\s+)?(?:discuss(?:ing)?|learn(?:ing)?|study(?:ing)?|talk(?:ing)? about|cover(?:ing)?)\\b|hum\\s+(?:baat|parh|padh)).*")
            && !CUE.matcher(value).find() && DateMentions.find(value).size()==1;
    }
    private static String clauses(String text) {
        String s=text.replaceAll("(?i)\\s+(?:and|aur)\\s+(?=(?:(?:your|our|the|aap|apki|aapki|programming)\\s+){0,4}(?:assignment|quiz|exam|project|presentation|reading|homework)\\b)", "\n");
        // Bilingual announcements of the form "Kal tak assignment jama karva de, next Friday ko quiz hoga"
        // split into one clause per announcement even without 'and'/'aur'.
        return s.replaceAll("(?i),\\s+(?=(?:kal|parso|parson|aaj|next|tomorrow|today)\\b[^.]{0,80}?\\b(?:assignment|quiz|exam|project|presentation|reading|homework)\\b)", ".\n");
    }
    private static String number(String n) { String[] a={"one","two","three","four","five"}; for(int i=0;i<a.length;i++) if(a[i].equals(n)) return ""+(i+1); return n; }
    static String normalized(String s) { return s.trim().replaceAll("\\s+"," "); }
    static boolean exact(String quote,String text) { return !quote.trim().isEmpty() && normalized(text).contains(normalized(quote)); }
    static boolean repeated(String text) {
        String s=text.trim().toLowerCase(Locale.ROOT);
        return Pattern.compile("(.{8,}?)\\s*\\1\\s*\\1",Pattern.DOTALL).matcher(s).find();
    }
}
