package org.classecho.app;

import java.time.*;
import java.time.format.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.regex.*;

final class DateRules {
    private static final DateTimeFormatter DISPLAY=DateTimeFormatter.ofPattern("dd-MM-uuuu").withResolverStyle(ResolverStyle.STRICT);
    static String display(LocalDate date) { return date.format(DISPLAY); }
    static String inputDate(String value) { return value.isEmpty()?"":LocalDate.parse(value,DISPLAY).toString(); }
    static final class Proposal {
        final List<LocalDate> dates=new ArrayList<>();
        String reason="No date detected. Enter one, or save without reminders.", time="";
        boolean ambiguous;
    }
    static Proposal propose(String words,LocalDate lecture) {
        Proposal p=new Proposal(); String s=DateMentions.normalize(words);
        p.time=time(s);
        Matcher iso=Pattern.compile("\\b(20\\d{2}-\\d{2}-\\d{2})\\b").matcher(s);
        if(iso.find()) { try { p.dates.add(LocalDate.parse(iso.group(1))); p.reason="Date stated in lecture; confirm it."; return p; } catch(DateTimeException ignored) {} }
        if(s.contains("day after tomorrow") || s.matches(".*\\bin (two|2) days\\b.*")) return relative(p,lecture,2,false);
        if(s.matches(".*\\bparso[n]?\\b.*") || word(s,"پرسوں")) return relative(p,lecture,2,true);
        if(s.matches(".*\\bkal\\b.*") || word(s,"کل")) return relative(p,lecture,1,true);
        if(s.matches(".*\\btomorrow\\b.*")) return relative(p,lecture,1,false);
        if(s.matches(".*\\b(today|tonight)\\b.*") || word(s,"آج")) return relative(p,lecture,0,false);
        String[] days={"monday","tuesday","wednesday","thursday","friday","saturday","sunday"};
        String[] urdu={"پیر","منگل","بدھ","جمعرات","جمعہ","ہفتہ","اتوار"};
        for(int i=0;i<7;i++) if(Pattern.compile("\\b"+days[i]+"\\b").matcher(s).find() || word(s,urdu[i])) {
            DayOfWeek day=DayOfWeek.of(i+1); LocalDate first=lecture.with(TemporalAdjusters.nextOrSame(day));
            p.dates.add(first); p.ambiguous=s.matches(".*\\bnext\\s+"+days[i]+"\\b.*") || first.equals(lecture);
            if(p.ambiguous) {
                LocalDate other=lecture.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).with(TemporalAdjusters.nextOrSame(day));
                if(!other.isAfter(first)) other=first.plusWeeks(1);
                p.dates.add(other); p.reason="Ambiguous weekday: choose the intended date and confirm.";
            } else p.reason="Next occurrence on or after the lecture date. Confirm it.";
            return p;
        }
        String months="january|february|march|april|may|june|july|august|september|october|november|december";
        Matcher a=Pattern.compile("\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+(?:of\\s+)?("+months+")(?:\\s+(20\\d{2}))?\\b").matcher(s);
        Matcher b=Pattern.compile("\\b("+months+")\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:,?\\s+(20\\d{2}))?\\b").matcher(s);
        int day=0,month=0,year=lecture.getYear(); boolean explicitYear=false;
        if(a.find()) { day=Integer.parseInt(a.group(1)); month=month(a.group(2)); explicitYear=a.group(3)!=null; if(explicitYear) year=Integer.parseInt(a.group(3)); }
        else if(b.find()) { day=Integer.parseInt(b.group(2)); month=month(b.group(1)); explicitYear=b.group(3)!=null; if(explicitYear) year=Integer.parseInt(b.group(3)); }
        if(month>0) try {
            LocalDate d=LocalDate.of(year,month,day); if(!explicitYear && d.isBefore(lecture)) d=d.plusYears(1);
            p.dates.add(d); p.ambiguous=!explicitYear; p.reason=explicitYear?"Explicit date; confirm it.":"Year omitted: proposed next occurrence. Confirm it."; return p;
        } catch(DateTimeException ignored) {}
        Matcher numeric=Pattern.compile("\\b(\\d{1,2})[/-](\\d{1,2})(?:[/-](20\\d{2}))?\\b").matcher(s);
        if(numeric.find()) {
            int x=Integer.parseInt(numeric.group(1)),y=Integer.parseInt(numeric.group(2));
            int yr=numeric.group(3)==null?lecture.getYear():Integer.parseInt(numeric.group(3));
            addNumeric(p,yr,y,x,lecture,numeric.group(3)==null); if(x!=y) addNumeric(p,yr,x,y,lecture,numeric.group(3)==null);
            p.ambiguous=p.dates.size()>1 || numeric.group(3)==null; p.reason="Numeric date: confirm the day/month order.";
        }
        return p;
    }
    private static void addNumeric(Proposal p,int year,int month,int day,LocalDate ref,boolean next) {
        try { LocalDate d=LocalDate.of(year,month,day); if(next && d.isBefore(ref)) d=d.plusYears(1); if(!p.dates.contains(d)) p.dates.add(d); } catch(DateTimeException ignored) {}
    }
    private static int month(String s) { return Month.valueOf(s.toUpperCase(Locale.ROOT)).getValue(); }
    private static boolean word(String text,String word) { return Pattern.compile("(?<![\\p{L}\\p{M}\\p{N}])"+Pattern.quote(word)+"(?![\\p{L}\\p{M}\\p{N}])").matcher(text).find(); }
    private static Proposal relative(Proposal p,LocalDate ref,int days,boolean ambiguous) {
        p.dates.add(ref.plusDays(days)); p.ambiguous=ambiguous;
        if(ambiguous) { p.dates.add(ref.minusDays(days)); p.reason="Urdu relative date can refer to past or future. Confirm the intended date."; }
        else p.reason="Resolved relative to the lecture date, not processing day. Confirm it.";
        return p;
    }
    static String time(String s) {
        s=DateMentions.normalize(s);
        Matcher m=Pattern.compile("\\b(1[0-2]|0?[1-9])(?::([0-5]\\d))?\\s*(am|pm)\\b").matcher(s.toLowerCase(Locale.ROOT));
        if(m.find()) { int h=Integer.parseInt(m.group(1))%12+(m.group(3).equals("pm")?12:0); return String.format(Locale.ROOT,"%02d:%02d",h,m.group(2)==null?0:Integer.parseInt(m.group(2))); }
        m=Pattern.compile("\\b([01]?\\d|2[0-3]):([0-5]\\d)\\b").matcher(s);
        return m.find()?String.format(Locale.ROOT,"%02d:%02d",Integer.parseInt(m.group(1)),Integer.parseInt(m.group(2))):"";
    }
    static List<Long> reminders(String date,String time,String zone,List<Integer> offsets) {
        List<Long> fires=new ArrayList<>(); if(date.isEmpty()) return fires;
        LocalDate d=LocalDate.parse(date); ZoneId tz=ZoneId.of(zone);
        if(time.isEmpty()) {
            for(int mode:offsets) fires.add((mode==1?d.minusDays(1).atTime(18,0):d.atTime(8,0)).atZone(tz).toInstant().toEpochMilli());
        } else {
            long due=d.atTime(LocalTime.parse(time)).atZone(tz).toInstant().toEpochMilli();
            for(int minutes:offsets) fires.add(due-minutes*60000L);
        } return fires;
    }
}
