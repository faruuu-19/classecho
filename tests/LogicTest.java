package org.classecho.app;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

public final class LogicTest {
    private static void check(boolean condition,String message) { if(!condition) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        check(Extraction.scan("Today we will be discussing stacks.").isEmpty(),"lecture framing is not an event");
        check(Extraction.scan("Today we are learning about trees.").isEmpty(),"topic introduction is not an event");
        check(Extraction.scan("The quiz is today.").size()==1,"today events still create reminders");
        String combined="Your quiz is on three December twenty twenty six, and your programming assignment is due on December seven twenty twenty six at five P M.";
        List<Extraction.Candidate> events=Extraction.scan(combined);
        check(events.size()==2,"combined sentence keeps exactly two events");
        check(events.get(0).key.equals("quiz")&&events.get(1).key.equals("assignment"),"dates attach to their own event kinds");
        for(Extraction.Candidate event:events)check(Extraction.exact(event.quote,combined),"split clauses retain verbatim evidence");
        LocalDate ref=LocalDate.of(2026,11,27);
        check(DateRules.propose(events.get(0).due,ref).dates.equals(Collections.singletonList(LocalDate.of(2026,12,3))),"spoken year remains explicit");
        check(!DateRules.propose(events.get(1).due,ref).ambiguous,"complete spoken date is not missing its year");
        check(DateRules.propose(events.get(1).due,ref).time.equals("17:00"),"spoken deadline time is retained");
        LocalDate lecture=LocalDate.of(2026,11,25);
        check(Extraction.scan("On Feb nineteen, okay?").size()==1,"a bare spoken date creates a draft without task keywords");
        check(DateRules.propose("Feb nineteen",lecture).dates.equals(Collections.singletonList(LocalDate.of(2027,2,19))),"abbreviated month and spoken day resolve");
        check(DateRules.propose("Feb nineteen",lecture).ambiguous,"missing year still requires confirmation");
        check(Extraction.scan("We meet on March 4 and March 8.").size()==2,"two dates in one sentence remain two drafts");
        check(!Extraction.scan("We meet on March 4 and March 8.").get(0).due.equals(Extraction.scan("We meet on March 4 and March 8.").get(1).due),"each draft has its own date wording");
        check(Extraction.scan("History changed in 1999.").size()==1,"date detection does not require a deadline topic");
        check(Extraction.scan("We meet next week.").size()==1,"unresolved relative dates still create review drafts");
        check(Extraction.scan("There are 19 students and 2 books.").isEmpty(),"ordinary counts are not dates");
        check(Extraction.scan("May I ask a question?").isEmpty(),"the verb may is not a date");
        check(DateRules.propose("Dec twenty first 2027",lecture).dates.equals(Collections.singletonList(LocalDate.of(2027,12,21))),"spoken ordinal dates preserve a complete year");
        DateRules.Proposal p=DateRules.propose("Assignment due next Friday before class",lecture);
        check(p.ambiguous && p.dates.equals(Arrays.asList(LocalDate.of(2026,11,27),LocalDate.of(2026,12,4))),"next Friday needs two date choices");
        check(p.time.isEmpty(),"before class must not invent a time");
        p=DateRules.propose("kal tak assignment jama karwa dein",lecture);
        check(p.ambiguous && p.dates.get(0).equals(lecture.plusDays(1)),"kal always needs confirmation");
        check(DateRules.propose("پرسوں کوئز ہوگا",lecture).ambiguous,"Urdu script relative date");
        check(DateRules.propose("یہ اسائنمنٹ مشکل ہے",lecture).dates.isEmpty(),"kal must not match inside mushkil");
        check(DateRules.propose("day after tomorrow",lecture).dates.get(0).equals(lecture.plusDays(2)),"relative date uses lecture date");
        p=DateRules.propose("quiz on the 4th of December at 10 am",lecture);
        // Natural 'of' should also resolve.
        check(p.dates.equals(Collections.singletonList(LocalDate.of(2026,12,4))),"ordinal date with of");
        check(p.time.equals("10:00"),"spoken am time");
        check(DateRules.time("deadline at 12 am").equals("00:00"),"midnight conversion");
        check(DateRules.time("at 12 pm").equals("12:00"),"noon conversion");
        check(DateRules.time("at five P M").equals("17:00"),"spoken time matches written time during model validation");
        check(DateRules.propose("December 4",LocalDate.of(2026,12,5)).dates.get(0).getYear()==2027,"missing year uses next occurrence");
        check(DateRules.propose("submit next week",lecture).dates.isEmpty(),"next week has no invented day");
        check(DateRules.propose("due 04/05/2027",lecture).dates.size()==2,"numeric day/month ambiguity");
        check(DateRules.display(LocalDate.of(2027,1,13)).equals("13-01-2027"),"display uses DD-MM-YYYY");
        check(DateRules.inputDate("13-01-2027").equals("2027-01-13"),"storage stays ISO");
        check(DateRules.propose("due 13-01-2027",lecture).dates.equals(Collections.singletonList(LocalDate.of(2027,1,13))),"complete hyphenated date");
        check(DateRules.propose("due 04-05-2027",lecture).ambiguous,"ambiguous hyphenated date needs confirmation");
        check(DateRules.propose("January 13",lecture).ambiguous,"missing year needs confirmation");
        check(!DateRules.propose("January 13 2027",lecture).ambiguous,"explicit date needs no ambiguity prompt");
        boolean invalid=false; try { DateRules.inputDate("31-02-2027"); } catch(java.time.DateTimeException e) { invalid=true; }
        check(invalid,"invalid dates rejected strictly");
        List<Long> fires=DateRules.reminders("2026-12-04","10:00","Asia/Karachi",Arrays.asList(1440,60));
        check(fires.get(1)==Instant.parse("2026-12-04T04:00:00Z").toEpochMilli(),"timezone and offset conversion");
        check(DateRules.reminders("2026-12-04","","Asia/Karachi",Arrays.asList(1,0)).get(0)==Instant.parse("2026-12-03T13:00:00Z").toEpochMilli(),"date-only evening reminder");
        check(Extraction.scan("Assignment two is due Friday").get(0).key.equals(Extraction.scan("Assignment 2 now due Thursday").get(0).key),"numbered task dedupe");
        String announcements="Kal tak assignment jama karva de, next Friday ko quiz hoga laazmi.";
        check(!Extraction.modelTaskKey("Submit assignment",announcements).equals(Extraction.modelTaskKey("Quiz next Friday",announcements)),"two announcements in one quote must remain separate tasks");
        check(Extraction.modelTaskKey("Assignment two","due tomorrow").equals(Extraction.modelTaskKey("Assignment 2","due tomorrow")),"numbered model tasks merge duplicates");
        check(!Extraction.exact("submit on Monday","submit on Tuesday"),"fabricated evidence rejected");
        check(Extraction.exact("submit  on Monday","Please submit on Monday."),"whitespace normalized evidence");
        String ics=CalendarExport.event(7,"Quiz, Algorithms","2026-12-04","10:00","Asia/Karachi","a\nb");
        check(ics.contains("DTSTART:20261204T050000Z\r\n"),"ICS uses original absolute timezone");
        check(ics.contains("Quiz\\, Algorithms"),"ICS escaping");
        String folded=CalendarExport.line("DESCRIPTION:"+"اردو".repeat(80));
        for(String line:folded.split("\r\n")) check(line.getBytes(StandardCharsets.UTF_8).length<=75,"UTF8 calendar folding");
        File f=File.createTempFile("classecho-silence",".pcm");
        try(FileOutputStream out=new FileOutputStream(f)) { out.write(new byte[32000*5]); }
        check(AudioWindows.prepare(f,()->false).get(0).silent,"silence skips inference");
        try(FileOutputStream out=new FileOutputStream(f)) { byte[] block=new byte[32000]; for(int i=0;i<block.length;i+=2) {block[i]=0;block[i+1]=20;} for(int i=0;i<250;i++) out.write(block); }
        List<AudioWindows.Window> windows=AudioWindows.prepare(f,()->false); long end=0;
        for(AudioWindows.Window w:windows) {check(w.begin==end && w.end>w.begin,"window boundaries do not overlap or leave gaps"); check(w.end-w.begin<=30L*16000,"phone ASR section memory bound"); check(!w.silent,"speech-like signal retained");end=w.end;}
        check(end==f.length()/2,"window coverage reaches final sample");
        f.delete(); System.out.println("All pure logic checks passed");
    }
}
