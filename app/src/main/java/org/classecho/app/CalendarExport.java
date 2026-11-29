package org.classecho.app;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
final class CalendarExport {
    static String escape(String s) { return s.replace("\\","\\\\").replace("\r","").replace("\n","\\n").replace(";","\\;").replace(",","\\,"); }
    static String line(String s) {
        StringBuilder out=new StringBuilder(); int bytes=0;
        for(int i=0;i<s.length();) { int cp=s.codePointAt(i); String v=new String(Character.toChars(cp)); int n=v.getBytes(StandardCharsets.UTF_8).length;
            if(bytes+n>73) { out.append("\r\n "); bytes=1; } out.append(v); bytes+=n; i+=Character.charCount(cp); }
        return out+"\r\n";
    }
    static String utc(long ms) { return DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC).format(Instant.ofEpochMilli(ms)); }
    static String event(long id,String title,String date,String time,String tz,String evidence) {
        return event(Long.toString(id),title,date,time,tz,evidence);
    }
    static String event(String id,String title,String date,String time,String tz,String evidence) {
        if(date.isEmpty()) return "";
        String s=line("BEGIN:VEVENT")+line("UID:classecho-task-"+id+"@local")+line("DTSTAMP:"+utc(System.currentTimeMillis()));
        if(time.isEmpty()) s+=line("DTSTART;VALUE=DATE:"+date.replace("-",""))+line("DTEND;VALUE=DATE:"+LocalDate.parse(date).plusDays(1).toString().replace("-",""));
        else s+=line("DTSTART:"+utc(LocalDate.parse(date).atTime(LocalTime.parse(time)).atZone(ZoneId.of(tz)).toInstant().toEpochMilli()));
        return s+line("SUMMARY:"+escape("Due: "+title))+line("DESCRIPTION:"+escape(evidence+"\n"+(time.isEmpty()?"Time not stated in lecture.":"Confirmed time: "+time)+"\nCourse timezone: "+tz))+line("END:VEVENT");
    }
}
