package org.classecho.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import org.classecho.llm.LocalLlm;
import org.json.*;
import java.io.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

public class MainActivity extends Activity {
    private ClassEchoApp app; private Db db; private LinearLayout body;
    private final Map<String,Button> tabs=new LinkedHashMap<>();
    private TextView status,timer,setupStatus;
    private LinearLayout setupPanel,processingPanel;
    private TextView processingStage,processingPercent;
    private Button processingPause;
    private ProgressBar setupProgress,processingProgress;
    private Button setupRetry; private EditText title; private Spinner language;
    private Button recordButton,pauseButton,stopButton;
    private long selected,pendingResume; private String pendingTitle,pendingLanguage,screen="record";
    private String detailTab="Notes";
    private boolean choosingRecord;
    private boolean wasBusy,wasRecording,classBusy,wasModelsReady;
    private ClassroomClient classroom;
    private FrameLayout loadingOverlay;
    private TextView loadingMessage;
    private Button loadingCancel;
    private volatile boolean classCancelled;
    private String classMessage="Loading…";
    private int screenEpoch;
    private final java.util.concurrent.ExecutorService classWorker=java.util.concurrent.Executors.newSingleThreadExecutor();
    private interface ClassWork { JSONObject run() throws Exception; }
    private interface ClassResult { void run(JSONObject value) throws Exception; }
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Playback playback=new Playback();
    private interface Action { void run() throws Exception; }
    private final Runnable pulse=new Runnable() { public void run() {
        if(app==null || isDestroyed()) return;
        boolean capture=app.recorder.hasOpenCapture(),busy=app.pipeline.busy.get();
        status.setVisibility(classBusy || capture || busy || !app.pipeline.ready || app.pipeline.message.startsWith("Error:") || app.pipeline.message.startsWith("Import ")?View.VISIBLE:View.GONE);
        status.setText(classBusy?(app.pipeline.busy.get()?app.pipeline.message:"Working…"):capture?(!app.recorder.recording?"Microphone interrupted — press Stop to save":app.recorder.paused?"Microphone paused":"● Recording locally"):app.pipeline.message);
        updateLoading();
        boolean processing=busy && app.pipeline.activeLecture!=0;
        processingPanel.setVisibility(processing?View.VISIBLE:View.GONE);
        if(processing && !classBusy && !capture)status.setVisibility(View.GONE);
        processingProgress.setIndeterminate(app.pipeline.progress<0);
        processingStage.setText(app.pipeline.message);
        processingPercent.setText(app.pipeline.progress<0?"Preparing":app.pipeline.progress+"%");
        processingPause.setEnabled(!app.pipeline.cancelled);
        processingPause.setText(app.pipeline.cancelled?"Pausing…":"Pause processing");
        if(processing && app.pipeline.progress>=0)processingProgress.setProgress(app.pipeline.progress);
        if(timer!=null && screen.equals("record")) timer.setText(Exports.stamp(app.recorder.baseMs+app.recorder.samples/16));
        if(recordButton!=null) recordButton.setEnabled(app.pipeline.ready && !busy && !capture);
        if(pauseButton!=null) { pauseButton.setEnabled(capture && app.recorder.recording); pauseButton.setText(app.recorder.paused?"Resume":"Pause"); }
        if(stopButton!=null) stopButton.setEnabled(capture);
        if(setupStatus!=null) {setupStatus.setText(app.downloads.status);setupProgress.setProgress(app.downloads.progress);setupRetry.setVisibility(app.downloads.error?View.VISIBLE:View.GONE);if(screen.equals("record"))setupPanel.setVisibility(app.downloads.complete?View.GONE:View.VISIBLE);}
        if(app.downloads.complete && !wasModelsReady && screen.equals("models"))models();wasModelsReady=app.downloads.complete;
        if((wasBusy && !busy) || (wasRecording && !app.recorder.recording && capture)) {
            if(screen.equals("detail") && selected!=0) detail(); else if(screen.equals("history")) history(); else if(screen.equals("models")) models();
        }
        wasBusy=busy; wasRecording=app.recorder.recording; handler.postDelayed(this,700);
    }};
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved); app=(ClassEchoApp)getApplication(); db=app.db;classroom=new ClassroomClient(this);
        if(saved!=null) {detailTab=saved.getString("detailTab","Notes");choosingRecord=saved.getBoolean("choosingRecord");pendingResume=saved.getLong("pendingResume");pendingTitle=saved.getString("pendingTitle","");pendingLanguage=saved.getString("pendingLanguage","auto");}
        else if(classroom.pending())choosingRecord=true;
        if(!app.pipeline.ready && !app.pipeline.busy.get()) app.pipeline.setup();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Ui.PAPER); getWindow().setNavigationBarColor(0xff3322a1);
        getWindow().getDecorView().setSystemUiVisibility(0);
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackground(new Ui.Wallpaper());
        root.setOnApplyWindowInsetsListener((view,insets)-> { root.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom()); return insets; });
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);header.setPadding(dp(24),dp(12),dp(24),dp(6));root.addView(header);
        TextView mark=new TextView(this);mark.setText("ce");mark.setTextSize(20);mark.setTypeface(Ui.font(true));mark.setTextColor(0xff5633df);mark.setGravity(Gravity.CENTER);mark.setBackground(Ui.glass(this,false,true,16));header.addView(mark,new LinearLayout.LayoutParams(dp(44),dp(44)));
        LinearLayout brand=new LinearLayout(this);brand.setOrientation(LinearLayout.VERTICAL);brand.setPadding(dp(12),0,0,0);header.addView(brand,new LinearLayout.LayoutParams(0,-2,1));
        label(brand,"ClassEcho",23).setPadding(0,0,0,0);
        Button classButton=new Button(this);classButton.setContentDescription("Classroom");classButton.setCompoundDrawablesWithIntrinsicBounds(new Ui.Icon(this,"class",Ui.TEAL),null,null,null);classButton.setPadding(dp(12),dp(12),dp(12),dp(12));classButton.setBackground(Ui.glass(this,false,false,18));classButton.setStateListAnimator(null);header.addView(classButton,new LinearLayout.LayoutParams(dp(48),dp(48)));classButton.setOnClickListener(v->safely(this::classroomScreen));
        status=label(root,app.pipeline.message,12);status.setPadding(dp(24),dp(6),dp(24),dp(10));
        processingPanel=new LinearLayout(this);processingPanel.setOrientation(LinearLayout.VERTICAL);
        processingPanel.setPadding(dp(18),dp(14),dp(18),dp(14));Ui.surface(processingPanel,false,24);
        LinearLayout.LayoutParams processingLayout=new LinearLayout.LayoutParams(-1,-2);
        processingLayout.setMargins(dp(20),dp(8),dp(20),dp(8));root.addView(processingPanel,processingLayout);
        LinearLayout progressHeading=new LinearLayout(this);progressHeading.setGravity(Gravity.CENTER_VERTICAL);processingPanel.addView(progressHeading);
        TextView progressTitle=label(progressHeading,"PROCESSING",12);progressTitle.setLetterSpacing(.12f);
        progressTitle.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        processingPercent=label(progressHeading,"Preparing",25);processingPercent.setTextColor(0xffb6ffdf);
        processingStage=label(processingPanel,app.pipeline.message,14);
        processingStage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        processingProgress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        processingProgress.setMax(100);processingProgress.setMinimumHeight(dp(14));
        android.graphics.drawable.GradientDrawable track=Ui.shape(0xff302168,dp(7));
        android.graphics.drawable.GradientDrawable fill=new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,new int[]{0xff7debdc,0xffd2ffb8});
        fill.setCornerRadius(dp(7));
        android.graphics.drawable.ClipDrawable clipped=new android.graphics.drawable.ClipDrawable(fill,Gravity.LEFT,android.graphics.drawable.ClipDrawable.HORIZONTAL);
        android.graphics.drawable.LayerDrawable progressLayers=new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{track,clipped});
        progressLayers.setId(0,android.R.id.background);progressLayers.setId(1,android.R.id.progress);
        processingProgress.setProgressDrawable(progressLayers);processingProgress.setProgressTintList(null);
        processingProgress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xffb6ffdf));
        processingProgress.setContentDescription("Completed sections in the current processing stage");
        processingPanel.addView(processingProgress,new LinearLayout.LayoutParams(-1,dp(14)));
        processingPause=button(processingPanel,"Pause processing",()->app.pipeline.cancel());
        Ui.button(processingPause,"pause",true,false);
        processingPanel.setVisibility(View.GONE);
        FrameLayout content=new FrameLayout(this);root.addView(content,new LinearLayout.LayoutParams(-1,0,1));
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setClipToPadding(false);scroll.setPadding(0,0,0,dp(100));scroll.setVerticalScrollBarEnabled(false);
        body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(20),dp(16),dp(20),dp(20));scroll.addView(body);content.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout nav=new LinearLayout(this);nav.setPadding(dp(6),dp(6),dp(6),dp(6));Ui.surface(nav,false,30);
        FrameLayout.LayoutParams dock=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);dock.setMargins(dp(16),0,dp(16),dp(12));content.addView(nav,dock);
        nav(nav,"Record",()->recordScreen());nav(nav,"Lectures",()->history());nav(nav,"Reminders",()->reminders());nav(nav,"Setup",()->models());
        FrameLayout host=new FrameLayout(this);host.addView(root,new FrameLayout.LayoutParams(-1,-1));
        loadingOverlay=new FrameLayout(this);loadingOverlay.setBackgroundColor(0xbb160d39);loadingOverlay.setClickable(true);loadingOverlay.setFocusable(true);
        LinearLayout loadingCard=new LinearLayout(this);loadingCard.setOrientation(LinearLayout.VERTICAL);loadingCard.setGravity(Gravity.CENTER);loadingCard.setPadding(dp(24),dp(28),dp(24),dp(28));
        loadingCard.setBackground(Ui.shape(0xff382776,dp(28)));
        ProgressBar spinner=new ProgressBar(this);spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xffb6ffdf));spinner.setContentDescription("Working");loadingCard.addView(spinner,new LinearLayout.LayoutParams(dp(52),dp(52)));
        loadingMessage=label(loadingCard,"Loading…",21);loadingMessage.setGravity(Gravity.CENTER);loadingMessage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        TextView waitHint=label(loadingCard,"Please wait…",14);waitHint.setGravity(Gravity.CENTER);
        loadingCancel=button(loadingCard,"Cancel",this::cancelClassRequest);
        FrameLayout.LayoutParams loadingLayout=new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER);loadingLayout.setMargins(dp(28),dp(20),dp(28),dp(20));loadingOverlay.addView(loadingCard,loadingLayout);
        loadingOverlay.setVisibility(View.GONE);host.addView(loadingOverlay,new FrameLayout.LayoutParams(-1,-1));setContentView(host);
        if(saved==null&&"Email".equals(getIntent().getStringExtra("detail_tab")))detailTab="Email";
        selected=saved==null?getIntent().getLongExtra("lecture",0):saved.getLong("lecture",0);
        if(selected!=0 && !db.lecture(selected).isEmpty()) detail(); else recordScreen();
        if(getIntent().getBooleanExtra("open_classroom",false))safely(this::classroomScreen);
        else if(getIntent().getBooleanExtra("open_deliveries",false))classDeliveries();
        long review=getIntent().getLongExtra("review_task",0);
        if(review!=0) safely(()->reviewTask(review));
        handler.post(pulse);
    }
    private void safely(Action action) { try { action.run(); } catch(Exception e) { alert(e.getMessage()==null?e.toString():e.getMessage()); } }
    private void alert(String message) { new AlertDialog.Builder(this).setMessage(message).setPositiveButton("OK",null).show(); }
    private int dp(float n) { return Ui.dp(this,n); }
    private TextView label(LinearLayout root,String text,int size) {
        TextView v=new TextView(this);v.setText(text);v.setTextSize(size);v.setTypeface(Ui.font(size>=20));v.setTextColor(size>=20?Ui.INK:Ui.MUTED);v.setLineSpacing(dp(3),1);v.setPadding(0,dp(5),0,dp(9));root.addView(v);return v;
    }
    private String icon(String text) {
        String t=text.toLowerCase(Locale.ROOT);
        if(t.contains("delete") || t.contains("reject")) return "trash";
        if(t.contains("back") || t.contains("undo")) return "back";
        if(t.contains("pause")) return "pause";
        if(t.contains("stop")) return "stop";
        if(t.contains("record") || t.contains("microphone")) return "mic";
        if(t.contains("play")) return "play";
        if(t.contains("share") || t.contains("export")) return "share";
        if(t.equals("confirm") || t.contains("approve") || t.contains("save") || t.contains("choose") || t.contains("mean")) return "check";
        if(t.contains("remind") || t.contains("deadline") || t.contains("notification")) return "bell";
        if(t.contains("model") || t.contains("import")) return "chip";
        if(t.contains("edit") || t.contains("lecture")) return "book";
        return "spark";
    }
    private Button button(LinearLayout root,String text,Action action) {
        Button v=new Button(this);v.setText(text);String t=text.toLowerCase(Locale.ROOT);
        boolean primary=t.startsWith("start recording") || t.startsWith("stop &") || (t.equals("confirm") || t.equals("confirm deadline")) || t.equals("continue") || t.equals("sign in with google") || t.startsWith("send recording");
        Ui.button(v,icon(text),primary,t.startsWith("delete") || t.startsWith("reject"));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(9);root.addView(v,lp);v.setOnClickListener(w->safely(action));return v;
    }
    private void nav(LinearLayout root,String text,Action action) {
        Button v=new Button(this);v.setText(text);v.setStateListAnimator(null);v.setElevation(0);v.setTextSize(10);v.setAllCaps(false);v.setTypeface(Ui.font(true));v.setGravity(Gravity.CENTER);v.setPadding(dp(3),dp(7),dp(3),dp(7));v.setMinHeight(dp(58));v.setMinimumWidth(0);
        root.addView(v,new LinearLayout.LayoutParams(0,dp(64),1));tabs.put(text,v);
        v.setOnClickListener(w->safely(()-> { if(app.recorder.hasOpenCapture() && !text.equals("Record")) { alert("Stop recording before opening another screen.");return; }action.run(); }));
    }
    private EditText input(LinearLayout root,String hint,String value) {
        label(root,hint,12);EditText e=new EditText(this);e.setContentDescription(hint);e.setText(value);e.setTextSize(16);e.setTextColor(Ui.INK);e.setHintTextColor(Ui.MUTED);e.setPadding(dp(14),dp(12),dp(14),dp(12));e.setBackground(Ui.glass(this,false,false,16));e.setBackgroundTintList(null);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(12);root.addView(e,lp);return e;
    }
    private CheckBox check(LinearLayout root,String text,boolean checked) { CheckBox box=new CheckBox(this);box.setText(text);box.setTextSize(14);box.setTextColor(Ui.INK);box.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.TEAL));box.setChecked(checked);box.setPadding(0,dp(6),0,dp(6));root.addView(box);return box; }
    private void clear(String page) {
        screenEpoch++;screen=page;timer=null;recordButton=pauseButton=stopButton=null;setupStatus=null;setupPanel=null;setupProgress=null;setupRetry=null;body.removeAllViews();
        String active=page.equals("history") || page.equals("detail") || page.equals("tasks") || (page.equals("classroom") || page.equals("deliveries"))?"Lectures":page.equals("models")?"Setup":page.equals("reminders")?"Reminders":"Record";
        for(Map.Entry<String,Button> tab:tabs.entrySet()) {boolean on=tab.getKey().equals(active);Button v=tab.getValue();int color=on?0xff5633df:Ui.MUTED;v.setTextColor(color);v.setBackground(on?Ui.glass(this,false,true,23):new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));v.setCompoundDrawablesWithIntrinsicBounds(null,new Ui.Icon(this,tab.getKey().equals("Record")?"mic":tab.getKey().equals("Lectures")?"book":tab.getKey().equals("Setup")?"chip":"bell",color),null,null);v.setCompoundDrawablePadding(dp(4));}
    }
    private void idle() throws IOException { if(classBusy || app.pipeline.busy.get() || app.recorder.hasOpenCapture()) throw new IOException("Finish or pause the current operation first."); }
    private LinearLayout dialogBody() { LinearLayout v=new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); v.setPadding(dp(20),dp(12),dp(20),dp(20));v.setBackgroundColor(Color.TRANSPARENT); return v; }
    private AlertDialog dialog(String heading,LinearLayout form) { ScrollView scroll=new ScrollView(this); scroll.addView(form); AlertDialog d=new AlertDialog.Builder(this).setTitle(heading).setView(scroll).setNegativeButton("Close",null).create(); d.show();if(d.getWindow()!=null){d.getWindow().setBackgroundDrawable(Ui.shape(0xff382776,dp(28)));
            int titleId=getResources().getIdentifier("alertTitle","id","android");TextView dialogTitle=d.findViewById(titleId);if(dialogTitle!=null)dialogTitle.setTextColor(Ui.INK);
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Ui.INK);} return d; }
    private void recordScreen() {
        clear("record");
        if(!app.recorder.hasOpenCapture() && (!classroom.connected() || classroom.courseId().isEmpty())) {
            LinearLayout gate=Ui.card(this,body,Color.WHITE);
            label(gate,"Your classroom first",26);
            label(gate,"Choose your class. Capture the lecture.\nKeep everything together.",16);
            button(gate,classroom.connected()?"Choose a class":"Connect Google Classroom",()->classroomScreen(true));
            showSetup(body,false);return;
        }
        LinearLayout classCard=Ui.card(this,body,Color.WHITE);
        Db.Row recording=app.recorder.hasOpenCapture()?db.lecture(app.recorder.lecture):null;
        label(classCard,"Recording for",12);label(classCard,recording==null?classroom.courseName():recording.s("course_name"),21);
        if(!app.recorder.hasOpenCapture())button(classCard,"Change class",()->classroomScreen(true));
        LinearLayout hero=Ui.card(this,body,Ui.INK);
        timer=label(hero,Exports.stamp(app.recorder.baseMs+app.recorder.samples/16),38);timer.setTextColor(Color.WHITE);timer.setGravity(Gravity.CENTER);timer.setTypeface(android.graphics.Typeface.create("sans-serif-light",android.graphics.Typeface.NORMAL));
        hero.addView(new Ui.Wave(this),new LinearLayout.LayoutParams(-1,dp(40)));
        LinearLayout form=Ui.card(this,body,Color.WHITE);
        title=input(form,"Title (optional)",app.recorder.hasOpenCapture()?db.lecture(app.recorder.lecture).s("title"):"");title.setSingleLine(true);
        language=new Spinner(this);language.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"Auto · English / Urdu"}));language.setContentDescription("Transcription language");form.addView(language,new LinearLayout.LayoutParams(-1,dp(44)));language.setVisibility(View.GONE);
        recordButton=button(form,"Start recording",()->requestRecord(0,title.getText().toString(),"auto"));
        pauseButton=button(form,"Pause",()->app.recorder.paused=!app.recorder.paused);
        stopButton=button(form,"Stop & process",()-> { selected=app.recorder.lecture;app.recorder.stop(false);requestJobNotifications();if(!app.pipeline.transcribe(selected)) throw new IOException("Processing is busy; open this lecture and tap Continue.");detail(); });
        Button save=button(form,"Save audio only",()-> { if(app.recorder.hasOpenCapture()) {selected=app.recorder.lecture;app.recorder.stop(false);detail();} });
        boolean capture=app.recorder.hasOpenCapture();pauseButton.setVisibility(capture?View.VISIBLE:View.GONE);stopButton.setVisibility(capture?View.VISIBLE:View.GONE);save.setVisibility(capture?View.VISIBLE:View.GONE);recordButton.setVisibility(capture?View.GONE:View.VISIBLE);

        showSetup(body,false);
        label(body,"Recording and processing continue in the background. We’ll notify you when processing finishes.",12);
    }
    private void requestRecord(long resume,String name,String lang) throws Exception {
        idle(); if(!app.pipeline.ready) throw new IOException("Wait for model setup to finish."); playback.stop();
        pendingResume=resume; pendingTitle=name; pendingLanguage=lang;
        if(!classroom.connected() || classroom.courseId().isEmpty() || (resume!=0 && !db.lecture(resume).s("course_id").isEmpty() &&
            (!db.lecture(resume).s("course_id").equals(classroom.courseId()) || !db.lecture(resume).s("course_account").equals(classroom.email())))) {
            classroomScreen(true);return;
        }
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) { requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},7); return; }
        startCapture();
    }
    private void startCapture() throws Exception {selected=app.recorder.start(pendingResume,pendingTitle,pendingLanguage);pendingResume=0;requestJobNotifications();recordScreen();}
    private String lectureDate(Db.Row l) { return Instant.ofEpochMilli(l.n("created")).atZone(ZoneId.of(l.s("tz"))).format(DateTimeFormatter.ofPattern("dd MMM yyyy · HH:mm")); }
    private void history() {
        clear("history");label(body,"Lectures",28);
        List<Db.Row> all=db.rows("SELECT * FROM lecture ORDER BY created DESC");
        if(all.isEmpty()) {LinearLayout empty=Ui.card(this,body,Ui.MINT);label(empty,"No lectures yet",20);button(empty,"Record a lecture",this::recordScreen);}
        for(Db.Row l:all) {
            LinearLayout card=Ui.card(this,body,Color.WHITE);TextView state=label(card,l.s("status").toUpperCase(Locale.ROOT),10);state.setTextColor(Ui.TEAL);state.setLetterSpacing(.12f);
            label(card,l.s("title"),21);if(!l.s("course_name").isEmpty())label(card,l.s("course_name"),14);label(card,lectureDate(l),13);button(card,"Open lecture",()-> {selected=l.n("id");detail();});
        }
    }
    private void continueLecture() throws Exception {
        idle();requestJobNotifications(); long pending=db.one("SELECT COUNT(*) AS n FROM window WHERE lecture=? AND state!='done'",selected).n("n");
        long windows=db.one("SELECT COUNT(*) AS n FROM window WHERE lecture=?",selected).n("n");
        boolean started=(pending>0 || windows==0)?app.pipeline.transcribe(selected):app.pipeline.analyze(selected,false);
        if(!started) throw new IOException("Wait for offline model setup to finish."); detail();
    }
    private LinearLayout readingCard() {
        LinearLayout card=Ui.card(this,body,Color.WHITE);
        android.graphics.drawable.GradientDrawable background=Ui.shape(0xff382776,dp(24));
        background.setStroke(dp(1),0x88d8ccff);card.setBackground(background);return card;
    }
    private void renameTopic() throws Exception {
        idle();LinearLayout form=dialogBody();EditText value=input(form,"Notes topic",db.lecture(selected).s("title"));
        AlertDialog d=dialog("Rename topic",form);
        button(form,"Save",()-> {idle();String name=value.getText().toString().trim();if(name.isEmpty())throw new IOException("Enter a topic");
            db.update("lecture",selected,"title",name);d.dismiss();detail();});
    }
    private void detail() {
        if(selected==0 || db.lecture(selected).isEmpty()) {history();return;}
        if(!app.pipeline.busy.get())app.pipeline.refreshDates(selected);
        clear("detail");Db.Row l=db.lecture(selected);
        JSONObject emailContent=null,emailDraft=null;
        try {emailContent=ClassroomClient.emailContent(db,selected);emailDraft=EmailDraft.cached(this,emailContent);
        }catch(Exception ignored){}
        LinearLayout heading=readingCard();LinearLayout titleRow=new LinearLayout(this);titleRow.setGravity(Gravity.CENTER_VERTICAL);heading.addView(titleRow);
        TextView topic=label(titleRow,l.s("title"),25);topic.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        Button pencil=new Button(this);Ui.button(pencil,"edit",false,false);pencil.setText("");pencil.setPadding(dp(11),dp(11),dp(11),dp(11));
        pencil.setContentDescription("Rename notes topic");titleRow.addView(pencil,new LinearLayout.LayoutParams(dp(48),dp(48)));pencil.setOnClickListener(v->safely(this::renameTopic));
        if(!l.s("course_name").isEmpty())label(heading,l.s("course_name"),15);
        long duration=db.one("SELECT COALESCE(SUM(bytes),0)/32 AS duration FROM part WHERE lecture=?",selected).n("duration");
        ZonedDateTime began=Instant.ofEpochMilli(l.n("created")).atZone(ZoneId.of(l.s("tz")));
        label(heading,began.format(DateTimeFormatter.ofPattern("dd MMM yyyy"))+" · "+began.format(DateTimeFormatter.ofPattern("HH:mm:ss"))+" – "+began.plusNanos(duration*1000000L).format(DateTimeFormatter.ofPattern("HH:mm:ss"))+" · "+Exports.stamp(duration),13);
        if(!l.s("error").isEmpty())label(heading,l.s("error"),14);
        List<Db.Row> deadlines=db.tasks(selected);
        LinearLayout tabGroup=new LinearLayout(this);tabGroup.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams groupLayout=new LinearLayout.LayoutParams(-1,-2);groupLayout.bottomMargin=dp(12);body.addView(tabGroup,groupLayout);
        String[] detailTabs={"Notes","Transcript","Deadlines","Email"};LinearLayout tabsRow=null;
        for(int tabIndex=0;tabIndex<detailTabs.length;tabIndex++) {
            if(tabIndex%2==0){tabsRow=new LinearLayout(this);tabGroup.addView(tabsRow,new LinearLayout.LayoutParams(-1,-2));}
            String tab=detailTabs[tabIndex];
            Button item=new Button(this);Ui.button(item,tab.equals("Deadlines")?"bell":tab.equals("Transcript")?"play":"book",tab.equals(detailTab),false);
            item.setText(tab.equals("Deadlines")?"Deadlines ("+deadlines.size()+")":tab);item.setTextSize(15);item.setPadding(dp(12),dp(10),dp(12),dp(10));item.setSingleLine(true);item.setGravity(Gravity.CENTER);
            item.setCompoundDrawables(null,null,null,null);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(56),1);lp.setMargins(dp(3),0,dp(3),dp(8));tabsRow.addView(item,lp);
            item.setOnClickListener(v->{detailTab=tab;detail();});
        }
        if(detailTab.equals("Notes")) {
            LinearLayout notesPanel=readingCard();label(notesPanel,"Notes",22);
            label(notesPanel,"00:00 – "+Exports.stamp(duration),13);
            if(RomanUrdu.needsRoman(l.s("notes")))label(notesPanel,"Romanized display · review spellings against the source audio.",12);
            boolean extracts=l.s("notes_origin").equals("Extractive notes");
            if(extracts)label(notesPanel,"Transcript extracts · AI summary unavailable. Review the source wording.",13);
            if(l.n("notes_rev")!=0 && l.n("notes_rev")!=l.n("revision"))label(notesPanel,"Transcript changed. Regenerate and review these notes.",14);
            JSONArray notes=Db.array(l.s("notes"));StringBuilder content=new StringBuilder();
            for(int i=0;i<notes.length();i++){JSONObject n=notes.optJSONObject(i);if(n==null)continue;if(content.length()>0)content.append("\n\n");content.append(RomanUrdu.display(n.optString("text")));}
            TextView text=label(notesPanel,content.length()==0?"No notes yet":content.toString(),17);text.setTextIsSelectable(true);text.setLineSpacing(dp(5),1.1f);
            if(notes.length()>0)button(notesPanel,"Edit notes",()-> {idle();String[] choices=new String[notes.length()];for(int i=0;i<choices.length;i++)choices[i]=notes.optJSONObject(i).optString("text");
                new AlertDialog.Builder(this).setTitle("Choose text to edit").setItems(choices,(d,index)->safely(()->editNote(index))).show();});
            LinearLayout deadlinePanel=readingCard();label(deadlinePanel,"Deadlines · "+deadlines.size()+" found",20);
            if(deadlines.isEmpty())label(deadlinePanel,"No deadline drafts detected. Check the transcript for announcements.",14);
            for(Db.Row t:deadlines)label(deadlinePanel,RomanUrdu.display(t.s("title"))+" · "+(t.s("date").isEmpty()?"Date needs review":t.s("date"))+" · "+t.s("state"),15);
            button(deadlinePanel,"Review deadlines",()->{detailTab="Deadlines";detail();});
        } else if(detailTab.equals("Transcript")) {
            LinearLayout transcript=readingCard();label(transcript,"Transcript",22);label(transcript,"English / Roman Urdu · romanized spelling may need review. Original text is available in Edit / play source.",12);
            for(Db.Row segment:db.segments(selected)){
                label(transcript,Exports.stamp(segment.n("start_ms"))+" – "+Exports.stamp(segment.n("end_ms")),12);
                TextView text=label(transcript,RomanUrdu.display(segment.s("text")),17);text.setTextIsSelectable(true);
                button(transcript,"Edit / play source",()->segmentDialog(segment.n("id")));
            }
            if(db.segments(selected).isEmpty())label(transcript,"No transcript yet",16);
        } else if(detailTab.equals("Email")) {
            LinearLayout panel=readingCard();label(panel,"Student email",22);
            boolean drafting=classBusy || app.pipeline.busy.get();
            if(emailDraft==null)label(panel,classBusy?"Qwen is drafting your email…":drafting?"Finish the current operation, then tap Draft email.":"Tap Draft email to prepare the subject, dates, and transcript here.",16);
            Button draftButton=button(panel,emailDraft==null?"Draft email":"Regenerate email",this::draftEmailFromTab);
            draftButton.setEnabled(!drafting && !app.recorder.hasOpenCapture());
            if(emailDraft!=null) {label(panel,"Subject: "+emailDraft.optString("subject"),18);label(panel,emailDraft.optString("origin")+" · review before sending",12);
                int pendingDates=emailContent.optJSONArray("date_drafts").length();
                if(pendingDates>0) {
                    label(panel,pendingDates+" detected dates need confirmation or exclusion before sending.",14);
                    button(panel,"Review dates ("+pendingDates+")",()->{detailTab="Deadlines";detail();});
                }
                label(panel,"Dates to include",20);
                for(String group:new String[]{"tasks","date_drafts"}) {
                    JSONArray events=emailContent.optJSONArray(group);
                    for(int i=0;i<events.length();i++) {
                        JSONObject event=events.optJSONObject(i);final long eventId=event.optLong("id");
                        LinearLayout eventCard=Ui.card(this,panel,Color.WHITE);
                        label(eventCard,EmailDraft.eventTitle(emailDraft,event),18);
                        label(eventCard,EmailDraft.eventDate(emailContent,event)+(event.optString("time").isEmpty()?"":" · "+event.optString("time")),17);
                        label(eventCard,group.equals("tasks")?"Confirmed":(event.optString("state").equals("stale") || event.optString("state").equals("needs_recheck"))?"Source changed · review again":"Suggested date · confirm or change",12);
                        button(eventCard,group.equals("tasks")?"Edit event":"Confirm / edit",()->reviewTask(eventId));
                        button(eventCard,"Remove",()->removeEmailEvent(eventId));
                    }
                }
                if(!EmailDraft.ready(emailDraft))label(panel,"The model has not produced a valid English summary. Tap Regenerate email to retry. "+emailDraft.optString("error"),14);
                TextView text=label(panel,EmailDraft.preview(emailContent,emailDraft),16);text.setTextIsSelectable(true);
                boolean currentNotes=l.s("status").equals("analyzed") && l.n("notes_rev")==l.n("revision");
                CheckBox reviewed=check(panel,"I reviewed the transcript, notes and email",currentNotes && l.n("reviewed_rev")==l.n("revision"));
                boolean eligible=pendingDates==0 && EmailDraft.ready(emailDraft) && currentNotes;
                if(!currentNotes)label(panel,"Finish processing the current notes before sending.",14);
                Button send=button(panel,"Review recipients & send",()->{idle();Exports.confirmReview(db,selected,reviewed.isChecked());openEmailRecipients();});
                send.setEnabled(eligible && reviewed.isChecked());reviewed.setOnCheckedChangeListener((view,checked)->send.setEnabled(eligible && checked));}
        } else {
            LinearLayout panel=readingCard();label(panel,"Deadlines",22);label(panel,"Review dates and evidence before enabling reminders.",14);
            if(deadlines.isEmpty())label(panel,"No deadlines detected. You can add one from the source transcript.",16);
            for(Db.Row task:deadlines){label(panel,RomanUrdu.display(task.s("title")),20);label(panel,RomanUrdu.display(task.s("quote")),16);
                label(panel,(task.s("date").isEmpty()?"Date needs confirmation":task.s("date"))+" · "+task.s("state"),14);
                button(panel,"Review deadline",()->reviewTask(task.n("id")));}
            button(panel,"Add deadline from transcript",()->{detailTab="Transcript";detail();});
        }
        LinearLayout actions=readingCard();label(actions,"Recording & review",20);
        if(app.pipeline.busy.get())label(actions,"Processing continues in the background. Use the controls above to pause.",14);
        else {
            long pending=db.one("SELECT COUNT(*) AS n FROM window WHERE lecture=? AND state!='done'",selected).n("n");
            if(!l.s("status").equals("analyzed") || pending>0)button(actions,"Continue processing",this::continueLecture);
            if(db.segments(selected).isEmpty())button(actions,"Resume recording",()->requestRecord(selected,l.s("title"),l.s("lang")));
            else {button(actions,"Generate notes",()->{idle();requestJobNotifications();if(!app.pipeline.analyze(selected,false))throw new IOException("Model setup is not ready");detail();});
                button(actions,"Use transcript extracts",()->{idle();requestJobNotifications();if(!app.pipeline.analyze(selected,true))throw new IOException("Model setup is not ready");detail();});}
        }
        button(actions,"Approve for sharing",this::approveLecture);button(actions,"Send to class",this::classroomScreen);
        button(actions,"Share…",()->{idle();new AlertDialog.Builder(this).setTitle("Export approved results").setItems(new String[]{"Notes + transcript (.md)","Approved calendar deadlines (.ics)","Structured results (.json)"},(d,n)->safely(()->Exports.share(this,db,selected,new String[]{"md","ics","json"}[n]))).show();});
        button(actions,"Undo transcript edit",()->{idle();Db.Row edit=db.one("SELECT e.* FROM edit e JOIN segment s ON s.id=e.segment WHERE s.lecture=? ORDER BY e.id DESC LIMIT 1",selected);if(edit.isEmpty())throw new IOException("No transcript edits to undo");db.editSegment(edit.n("segment"),edit.s("old_text"));detail();});
        button(actions,"Delete audio only",()->confirmDelete(true));button(actions,"Delete lecture",()->confirmDelete(false));
    }
    private void openEmailRecipients() throws Exception {
        idle();ClassroomClient.content(db,selected);Db.Row lecture=db.lecture(selected);
        if(!classroom.connected() || lecture.s("course_id").isEmpty()){classroomScreen();return;}
        if(!lecture.s("course_account").isEmpty() && !lecture.s("course_account").equals(classroom.email()))throw new IOException("Sign in with the account used for this lecture’s class before sending.");
        final long lectureId=selected;final JSONObject content=ClassroomClient.content(db,lectureId);final JSONObject email=EmailDraft.cached(this,content);
        if(!EmailDraft.ready(email))throw new IOException("Draft the current email before reviewing recipients.");
        classRequest(()->classroom.call("POST","/class/lookup",Db.obj("course_id",lecture.s("course_id"))),roster->requestEmailPreview(lectureId,content,roster,email));
    }
    private void removeEmailEvent(long id) throws Exception {
        idle();Db.Row task=db.one("SELECT * FROM task WHERE id=? AND lecture=?",id,selected);
        if(task.isEmpty())return;
        db.transaction(()->{db.cancelReminders(id);db.update("task",id,"state","rejected","revision",task.n("revision")+1);});
        Reminders.reconcile(this,db);detailTab="Email";detail();
    }
    private void draftEmailFromTab() throws Exception {
        idle();requestJobNotifications();final long lecture=selected;final JSONObject content=ClassroomClient.emailContent(db,lecture);
        if(db.segments(lecture).isEmpty())throw new IOException("Transcribe the recording before drafting an email.");
        getSharedPreferences("email_drafts",0).edit().remove(EmailDraft.cacheKey(this,content)).apply();
        java.util.concurrent.CompletableFuture<JSONObject> emailJob=app.pipeline.draftEmail(content);
        classRequest("Drafting email…",()->Pipeline.awaitEmail(emailJob),email->{if(selected==lecture){detailTab="Email";detail();}});
        detailTab="Email";detail();
    }
    private void editNote(int index) throws Exception {
        idle(); Db.Row l=db.lecture(selected); JSONArray notes=Db.array(l.s("notes")); JSONObject note=notes.getJSONObject(index);
        LinearLayout form=dialogBody(); label(form,"Source quote: "+note.optString("quote"),15); EditText edit=input(form,"Correct the note",note.optString("text")); edit.setMinLines(3);
        AlertDialog d=dialog("Review note",form);
        button(form,"Play source",()->playSegment(note.optLong("segment")));
        button(form,"Save correction",()-> { idle(); note.put("text",edit.getText().toString()); note.put("origin","human_edited"); db.update("lecture",selected,"notes",notes,"reviewed_rev",0); d.dismiss(); detail(); });
    }
    private void segmentDialog(long id) throws Exception {
        idle(); Db.Row s=db.one("SELECT * FROM segment WHERE id=?",id); LinearLayout form=dialogBody(); EditText edit=input(form,"Original transcript · edit source wording",s.s("text")); edit.setMinLines(5); AlertDialog d=dialog("Transcript S"+id,form);
        label(form,"Original: "+s.s("original"),14); button(form,"Play audio",()->playSegment(id)); button(form,"Stop playback",()->playback.stop());
        button(form,"Save",()-> { idle(); db.editSegment(id,edit.getText().toString()); d.dismiss(); detail(); });
        button(form,"Add deadline",()-> { idle(); long task=db.add("task","lecture",selected,"taskkey","manual:"+UUID.randomUUID(),"title","New task","quote",s.s("text"),"segment_ids",new JSONArray().put(id),"source_rev",db.lecture(selected).n("revision"),"due_phrase",s.s("text"),"origin","manual"); d.dismiss(); reviewTask(task); });
    }
    private void playSegment(long id) throws Exception {
        if(app.pipeline.busy.get() || app.recorder.hasOpenCapture()) throw new IOException("Pause processing or recording before playback");
        Db.Row s=db.one("SELECT s.*,p.path FROM segment s JOIN part p ON p.id=s.part WHERE s.id=?",id); if(s.isEmpty()) throw new IOException("Source segment missing");
        playback.play(new File(s.s("path")),s.n("offset_ms"),Math.max(1000,s.n("end_ms")-s.n("start_ms")+500));
    }
    private void tasks() {
        clear("tasks");label(body,"Deadlines",25);
        for(Db.Row t:db.tasks(selected)) button(body,t.s("title")+"\n"+t.s("state")+(t.s("date").isEmpty()?"":" · "+DateRules.display(LocalDate.parse(t.s("date")))),()->reviewTask(t.n("id")));
        if(db.tasks(selected).isEmpty()) label(body,"No deadlines found",16);
        button(body,"Back to lecture",this::detail);
    }
    private void reviewTask(long id) throws Exception {
        idle(); Db.Row t=db.one("SELECT * FROM task WHERE id=?",id); Db.Row l=db.lecture(t.n("lecture"));
        LinearLayout form=dialogBody(); label(form,t.s("state"),14); label(form,"Evidence:\n"+RomanUrdu.display(t.s("quote")),17);
        if(!t.s("conflict").isEmpty()) label(form,t.s("conflict"),16);
        JSONArray ids=Db.array(t.s("segment_ids")); for(int i=0;i<ids.length();i++) { long sid=ids.optLong(i); if(t.n("source_rev")!=l.n("revision")) label(form,"Current S"+sid+": "+db.one("SELECT text FROM segment WHERE id=?",sid).s("text"),15); button(form,"Play source",()->playSegment(sid)); }
        String englishTitle=t.s("title");
        if(!t.s("state").equals("approved")) {
            JSONObject cached=EmailDraft.cached(this,ClassroomClient.emailContent(db,t.n("lecture")));
            if(cached!=null){String suggestedTitle=EmailDraft.eventTitle(cached,Db.obj("id",id));if(!suggestedTitle.equals("Event awaiting English title"))englishTitle=suggestedTitle;}
        }
        EditText taskTitle=input(form,"Event title",englishTitle);
        label(form,"Recorded "+lectureDate(l),12);
        DateRules.Proposal proposal=DateRules.propose(t.s("due_phrase"),Instant.ofEpochMilli(l.n("created")).atZone(ZoneId.of(l.s("tz"))).toLocalDate());
        if(proposal.time.isEmpty()) proposal.time=DateRules.time(t.s("quote"));
        Set<LocalDate> dateChoices=new LinkedHashSet<>(proposal.dates);
        if(!t.s("conflict").isEmpty()) for(String quote:t.s("quote").split("\\n|(?<=[.!?۔])\\s+")) dateChoices.addAll(DateRules.propose(quote,Instant.ofEpochMilli(l.n("created")).atZone(ZoneId.of(l.s("tz"))).toLocalDate()).dates);
        if(proposal.ambiguous || dateChoices.isEmpty()) label(form,proposal.reason,14);
        String suggested=t.s("date").isEmpty() && !dateChoices.isEmpty()?DateRules.display(dateChoices.iterator().next()):(t.s("date").isEmpty()?"":DateRules.display(LocalDate.parse(t.s("date"))));
        EditText date=input(form,"Date · DD-MM-YYYY",suggested);
        for(LocalDate option:(proposal.ambiguous || dateChoices.size()>1?dateChoices:Collections.<LocalDate>emptySet())) button(form,(proposal.ambiguous?"Did you mean ":"Choose ")+DateRules.display(option)+"?",()->date.setText(DateRules.display(option)));
        EditText time=input(form,"Time · HH:mm (optional)",t.s("time").isEmpty()?proposal.time:t.s("time"));
        label(form,"Remind me",17);
        Set<Integer> savedOffsets=new HashSet<>();JSONArray savedReminderOffsets=Db.array(t.s("offsets"));for(int i=0;i<savedReminderOffsets.length();i++)savedOffsets.add(savedReminderOffsets.optInt(i));
        boolean previouslyApproved=Reminders.approved(t);
        CheckBox oneDay=check(form,"1 day before (timed)",previouslyApproved?savedOffsets.contains(1440):true),threeHours=check(form,"3 hours before",savedOffsets.contains(180)),oneHour=check(form,"1 hour before",previouslyApproved?savedOffsets.contains(60):true);
        CheckBox evening=check(form,"Day before · 18:00 (date only)",previouslyApproved?savedOffsets.contains(1):true),morning=check(form,"Same day · 08:00 (date only)",previouslyApproved?savedOffsets.contains(0):true);
        CheckBox reminders=check(form,"Enable reminders",!previouslyApproved || !savedOffsets.isEmpty());
        CheckBox confirm=check(form,"I checked the source and date",false);
        AlertDialog d=dialog("Review task",form);
        Button confirmDeadline=button(form,"Confirm",()-> {
            idle(); String day=DateRules.inputDate(date.getText().toString().trim()),at=time.getText().toString().trim();
            if(!day.isEmpty() && !day.matches("\\d{4}-\\d{2}-\\d{2}")) throw new IOException("Use YYYY-MM-DD for the date");
            if(!at.isEmpty() && !at.matches("\\d{2}:\\d{2}")) throw new IOException("Use HH:mm for the time");
            if((proposal.ambiguous || dateChoices.size()>1) && day.isEmpty()) throw new IOException("Choose or enter a date for this ambiguous announcement");
            List<Integer> offsets=new ArrayList<>();
            if(reminders.isChecked() && !day.isEmpty()) {
                if(at.isEmpty()) { if(evening.isChecked()) offsets.add(1); if(morning.isChecked()) offsets.add(0); }
                else { if(oneDay.isChecked()) offsets.add(1440); if(threeHours.isChecked()) offsets.add(180); if(oneHour.isChecked()) offsets.add(60); }
            }
            Reminders.approve(this,db,id,taskTitle.getText().toString(),day,at,offsets,t.s("reviewer"),confirm.isChecked());
            d.dismiss(); detail(); if(!offsets.isEmpty() && !Reminders.permitted(this)) notificationPermission();
        });
        confirmDeadline.setEnabled(false);
        confirm.setOnCheckedChangeListener((view,checked)->confirmDeadline.setEnabled(checked));
        button(form,"Save draft · cancels approval",()-> {
            idle(); db.transaction(()-> { db.cancelReminders(id); db.update("task",id,"title",taskTitle.getText().toString(),"date",DateRules.inputDate(date.getText().toString().trim()),"time",time.getText().toString().trim(),"revision",t.n("revision")+1,"state",t.s("state").equals("stale")?"stale":"draft","approved_at",0,"reviewer",""); });
            Reminders.reconcile(this,db); d.dismiss(); tasks();
        });
        if(t.s("state").equals("stale") || t.s("state").equals("needs_recheck") || t.n("source_rev")!=l.n("revision")) button(form,"Refresh source · cancels reminders",()-> {
            idle(); StringBuilder quotes=new StringBuilder(); for(int i=0;i<ids.length();i++) { Db.Row s=db.one("SELECT text FROM segment WHERE id=?",ids.optLong(i)); if(!s.isEmpty()) { if(quotes.length()>0) quotes.append('\n'); quotes.append(s.s("text")); } }
            db.transaction(()-> {db.cancelReminders(id);db.update("task",id,"quote",quotes.toString(),"due_phrase",quotes.toString(),"source_rev",l.n("revision"),"state","draft","origin","manual","revision",t.n("revision")+1,"approved_at",0,"reviewer","");}); Reminders.reconcile(this,db); d.dismiss(); reviewTask(id);
        });
        button(form,"Reject · cancel reminders",()-> { idle(); db.transaction(()-> {db.cancelReminders(id);db.update("task",id,"state","rejected","revision",t.n("revision")+1);}); Reminders.reconcile(this,db); d.dismiss(); tasks(); });
    }
    private void approveLecture() throws Exception {
        idle(); Db.Row l=db.lecture(selected);
        if(!l.s("status").equals("analyzed") || db.one("SELECT COUNT(*) AS n FROM window WHERE lecture=? AND state!='done'",selected).n("n")>0) throw new IOException("Complete transcription and notes processing before approving exports");
        if(l.n("notes_rev")!=l.n("revision")) throw new IOException("Generate notes for the current transcript before approving exports");
        LinearLayout form=dialogBody(); label(form,"Only approved deadlines are shared.",14);
        CheckBox yes=check(form,"I reviewed the transcript and notes",false);AlertDialog d=dialog("Approve export",form);
        Button approve=button(form,"Confirm",()-> {idle();if(!yes.isChecked())throw new IOException("Check that you reviewed the transcript and notes.");
            Exports.confirmReview(db,selected,yes.isChecked());d.dismiss();detail();});
        approve.setEnabled(false);yes.setOnCheckedChangeListener((view,checked)->approve.setEnabled(checked));
    }
    private void requestJobNotifications(){if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},8);}
    private void notificationPermission() {
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},8);
        else startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));
    }
    private void reminders() {
        clear("reminders");label(body,"Reminders",28);if(!Reminders.permitted(this)) label(body,"Notifications blocked",15);
        button(body,"Notification settings",this::notificationPermission);
        button(body,"Refresh reminders",()-> { db.exec("UPDATE outbox SET attempts=0,state='pending' WHERE attempts>=5"); Reminders.reconcile(this,db); reminders(); });
        for(Db.Row r:db.rows("SELECT * FROM reminder ORDER BY fire DESC LIMIT 100")) label(body,r.s("title")+"\n"+Instant.ofEpochMilli(r.n("fire")).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm"))+" · "+r.s("state")+(r.s("error").isEmpty()?"":"\n"+r.s("error")),16);
    }
    private void showSetup(LinearLayout parent,boolean always) {
        setupPanel=Ui.card(this,parent,Color.WHITE);setupStatus=label(setupPanel,app.downloads.status,14);
        setupProgress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);setupProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.TEAL));setupProgress.setProgress(app.downloads.progress);setupPanel.addView(setupProgress,new LinearLayout.LayoutParams(-1,dp(6)));
        setupRetry=button(setupPanel,"Retry setup",()->app.downloads.retry());setupRetry.setVisibility(app.downloads.error?View.VISIBLE:View.GONE);
        if(!always && app.downloads.complete)setupPanel.setVisibility(View.GONE);
    }
    private void models() {
        clear("models");label(body,"Offline setup",28);showSetup(body,true);
        if(!app.downloads.complete) {
            label(body,"1.82 GB · downloads automatically over Wi-Fi",13);
            button(body,"Use mobile data",()->new AlertDialog.Builder(this).setTitle("Download using mobile data?").setMessage("Offline setup can use up to 1.82 GB. Your mobile provider may charge for data.")
                .setNegativeButton("Wi-Fi only",null).setPositiveButton("Use mobile data",(d,w)->app.downloads.useMobileData()).show());
        }
        for(String kind:new String[]{"asr","llm"}) {
            LinearLayout card=Ui.card(this,body,Color.WHITE);label(card,kind.equals("asr")?"Speech recognition":"Study notes",19);label(card,Models.installed(this,kind)?"Ready offline":"Setting up",13);
        }
    }
    private void updateLoading() {
        if(loadingOverlay==null || app==null)return;
        boolean blocked=classBusy || (app.pipeline.busy.get() && app.pipeline.activeLecture==0);
        loadingOverlay.setVisibility(blocked?View.VISIBLE:View.GONE);
        if(blocked)loadingMessage.setText(classCancelled?"Stopping…":classBusy?(app.pipeline.busy.get()?app.pipeline.message:classMessage):app.pipeline.message);
        if(loadingCancel!=null){loadingCancel.setVisibility(classBusy&&!classMessage.startsWith("Sending")?View.VISIBLE:View.GONE);loadingCancel.setEnabled(!classCancelled);}
    }
    private void cancelClassRequest(){
        if(!classBusy || classMessage.startsWith("Sending"))return;
        classCancelled=true;updateLoading();
        if(app.pipeline.busy.get()&&app.pipeline.jobKind.equals("email"))app.pipeline.cancel();
        new Thread(()->classroom.cancelRequest(),"cancel-classroom-request").start();
    }
    private void busyStage(String text) {handler.post(()->{if(!classCancelled){classMessage=text;updateLoading();}});}
    private void classRequest(ClassWork work,ClassResult done) {classRequest("Loading…",work,done);}
    private void classRequest(String message,ClassWork work,ClassResult done) {
        if(classBusy){alert("Please wait for the current action to finish.");return;}
        classBusy=true;classCancelled=false;classMessage=message;updateLoading();
        classWorker.execute(()->{try {
            if(classCancelled)throw new InterruptedIOException("Cancelled");
            JSONObject result=work.run();handler.post(()->{classBusy=false;updateLoading();if(!isDestroyed()&&!classCancelled)safely(()->done.run(result));});
        }catch(Exception error){handler.post(()->{classBusy=false;updateLoading();if(!isDestroyed()&&!classCancelled){
            if(error instanceof DirectGoogle.AuthorizationNeeded){DirectGoogle.AuthorizationNeeded auth=(DirectGoogle.AuthorizationNeeded)error;safely(()->startIntentSenderForResult(auth.resolution.getIntentSender(),31,null,0,0,0));}
            else alert(error.getMessage()==null?"Connection failed":error.getMessage());}});}});
    }
    @Override public void onBackPressed(){
        if(classBusy&&!classMessage.startsWith("Sending")){cancelClassRequest();return;}
        if(classBusy || (app!=null && app.pipeline.busy.get() && app.pipeline.activeLecture==0)){Toast.makeText(this,"Please wait for the current action to finish.",Toast.LENGTH_SHORT).show();return;}
        super.onBackPressed();
    }
    private void classroomScreen() throws Exception { classroomScreen(false); }
    private void classroomScreen(boolean forRecording) throws Exception {
        idle();choosingRecord=forRecording;clear("classroom");label(body,forRecording?"Choose your class":"Classroom",28);
        if(!classroom.configured()) {label(body,"Classroom connection is unavailable in this build. Recording needs a connected class.",15);return;}
        if(!classroom.connected()) {
            button(body,"Sign in with Google",this::beginClassroomSignIn);
            label(body,"Use the account that teaches your class.",13);
            if(classroom.pending())button(body,"Continue sign-in",this::finishClassroom);
            return;
        }
        label(body,classroom.email(),13);
        if(!forRecording && selected!=0 && !db.lecture(selected).isEmpty())label(body,db.lecture(selected).s("title"),20);
        LinearLayout courses=new LinearLayout(this);courses.setOrientation(LinearLayout.VERTICAL);body.addView(courses);
        TextView loading=label(courses,"Loading classes…",14);
        button(body,"Email deliveries",this::classDeliveries);
        button(body,"Sign out",()-> {idle();classRequest(()->classroom.call("POST","/logout",new JSONObject()),result->{classroom.clear();classroomScreen(forRecording);});});
        button(body,"Disconnect Google",()-> {
            idle();new AlertDialog.Builder(this).setTitle("Disconnect Google?").setMessage("Cancels pending class emails on this phone. Sent emails and shared recordings remain.")
                .setNegativeButton("Keep connected",null).setPositiveButton("Disconnect",(d,w)->safely(()->classRequest(()->classroom.call("POST","/disconnect",new JSONObject()),result->{classroom.clear();classroomScreen(forRecording);}))).show();
        });
        classRequest(()->classroom.call("GET","/classes",null),result-> {
            if(!screen.equals("classroom") || courses.getParent()!=body || choosingRecord!=forRecording)return;
            courses.removeAllViews();JSONArray all=result.getJSONArray("classes");
            if(all.length()==0) {label(courses,"No teaching classes found",17);label(courses,"Switch to the account you use as a teacher.",13);return;}
            label(courses,"Choose a class",18);
            for(int i=0;i<all.length();i++) {
                JSONObject course=all.getJSONObject(i);String section=course.optString("section");
                String name=course.getString("name")+(section.isEmpty()?"":" · "+section)+(course.optBoolean("archived")?" · Archived":"");
                if(forRecording && course.optBoolean("archived"))continue;
                button(courses,name,()-> {idle();classRequest(()->classroom.call("POST","/class/lookup",Db.obj("course_id",course.getString("id"))),roster->{
                    if(forRecording) {
                        classroom.chooseCourse(roster.getString("id"),name);
                        if(pendingResume!=0) {long resume=pendingResume;pendingResume=0;requestRecord(resume,pendingTitle,pendingLanguage);}
                        else recordScreen();
                    } else classRoster(roster);
                });});
            }
        });
    }
    private void beginClassroomSignIn() throws Exception {
        idle();classBusy=true;classCancelled=false;classMessage="Connecting to Google…";updateLoading();
        classroom.authorize().addOnSuccessListener(result->{classBusy=false;updateLoading();safely(()->{
            if(result.hasResolution())startIntentSenderForResult(result.getPendingIntent().getIntentSender(),31,null,0,0,0);
            else acceptGoogle(result);
        });}).addOnFailureListener(error->{classBusy=false;updateLoading();alert("Google sign-in failed: "+error.getMessage());});
    }
    private void acceptGoogle(com.google.android.gms.auth.api.identity.AuthorizationResult result){
        classRequest("Loading Google account…",()->classroom.accept(result),connected->{if(connected.optInt("imported_reminders")>0)Toast.makeText(this,"Previous reminder emails restored on this phone",Toast.LENGTH_LONG).show();classroomScreen(choosingRecord);});
    }
    private void finishClassroom(){safely(this::beginClassroomSignIn);}
    private void classRoster(JSONObject roster) throws Exception {
        clear("classroom");label(body,roster.getString("name"),25);JSONArray students=roster.getJSONArray("students");label(body,students.length()+" students",15);
        if(roster.optInt("missing_emails")>0)label(body,roster.optInt("missing_emails")+" students have no accessible email and will be skipped.",14);
        for(int i=0;i<students.length();i++){JSONObject student=students.getJSONObject(i);label(body,student.optString("name")+"\n"+student.getString("email"),14);}
        if(selected==0 || db.lecture(selected).isEmpty())button(body,"Choose lecture",()-> {
            idle();List<Db.Row> lectures=db.rows("SELECT * FROM lecture WHERE status='analyzed' AND reviewed_rev=revision AND notes_rev=revision ORDER BY created DESC");
            if(lectures.isEmpty())throw new IOException("Approve a lecture before sending it to a class.");
            String[] names=new String[lectures.size()];for(int i=0;i<names.length;i++)names[i]=lectures.get(i).s("title");
            new AlertDialog.Builder(this).setTitle("Lecture").setItems(names,(d,index)->safely(()->{selected=lectures.get(index).n("id");classRoster(roster);})).show();
        });
        else button(body,"Review student email",()-> {idle();final long lecture=selected;final JSONObject content=ClassroomClient.content(db,lecture);
            JSONObject email=EmailDraft.cached(this,content);
            if(email==null || !EmailDraft.ready(email)){detailTab="Email";detail();return;}
            requestEmailPreview(lecture,content,roster,email);});
        button(body,"Back",this::classroomScreen);
    }
    private void requestEmailPreview(long lecture,JSONObject content,JSONObject roster,JSONObject email) throws Exception {
        if(!ClassroomClient.content(db,lecture).toString().equals(content.toString()))throw new IOException("Lecture changed. Draft a fresh email.");
        JSONObject payload=new JSONObject(content.toString());payload.put("course_id",roster.getString("id"));
        payload.put("email",Db.obj("subject",email.getString("subject"),"introduction",email.getString("introduction"),"closing",email.getString("closing"),"summary",EmailDraft.summary(email),"format","english_summary_v1"));
        classRequest("Preparing email preview…",()->classroom.call("POST","/drafts",payload),draft->classPreview(lecture,content,draft,roster));
    }
    private void editClassEmail(long lecture,JSONObject content,JSONObject roster,JSONObject email) throws Exception {
        clear("classroom");LinearLayout panel=readingCard();label(panel,"Student email",25);
        JSONArray recipients=roster.getJSONArray("students");label(panel,roster.getString("name")+" · "+recipients.length()+" recipients",15);
        for(int i=0;i<recipients.length();i++){JSONObject recipient=recipients.getJSONObject(i);label(panel,recipient.optString("name")+" · "+recipient.optString("email"),13);}
        label(panel,email.optString("origin")+" · review and edit before sending",13);
        EditText subject=input(panel,"Subject",email.getString("subject"));subject.setSingleLine(true);
        EditText introduction=input(panel,"Opening message",email.getString("introduction"));introduction.setMinLines(3);
        label(panel,"Confirmed dates appear first, followed by the English lecture summary and private recording link.",14);
        EditText summary=input(panel,"English lecture summary",EmailDraft.summary(email));summary.setMinLines(5);
        EditText closing=input(panel,"Closing",email.getString("closing"));closing.setMinLines(3);
        button(panel,"Save changes",()-> {
            idle();if(!ClassroomClient.content(db,lecture).toString().equals(content.toString()))throw new IOException("Lecture changed. Draft a fresh email.");
            JSONObject payload=new JSONObject(content.toString());payload.put("course_id",roster.getString("id"));
            payload.put("email",Db.obj("subject",subject.getText().toString(),"introduction",introduction.getText().toString(),"closing",closing.getText().toString(),"summary",summary.getText().toString(),"format","english_summary_v1"));
            classRequest("Updating email preview…",()->classroom.call("POST","/drafts",payload),draft->classPreview(lecture,content,draft,roster));
        });
        button(panel,"Back",()->classRoster(roster));
    }
    private void classPreview(long lecture,JSONObject content,JSONObject draft,JSONObject roster) throws Exception {
        clear("classroom");label(body,"Email preview",25);
        LinearLayout recipients=readingCard();JSONArray students=draft.getJSONArray("students");label(recipients,draft.getString("course_name")+" · "+students.length()+" recipients",19);
        for(int i=0;i<students.length();i++){JSONObject student=students.getJSONObject(i);label(recipients,student.optString("name")+" · "+student.optString("email"),14);}
        if(draft.optInt("missing_emails")>0)label(recipients,draft.optInt("missing_emails")+" students have no accessible email and will be skipped.",14);
        LinearLayout previewPanel=readingCard();label(previewPanel,"Subject: "+draft.getJSONObject("email").getString("subject"),19);
        TextView message=label(previewPanel,draft.getString("email_preview"),16);message.setTextIsSelectable(true);
        int reminders=0;JSONArray tasks=draft.getJSONArray("tasks");for(int i=0;i<tasks.length();i++)reminders+=tasks.getJSONObject(i).getJSONArray("fires").length();
        if(reminders>0)label(previewPanel,reminders+" approved reminder times will also be scheduled · "+draft.getString("timezone"),13);
        Button send=button(previewPanel,"Send",()->{
            idle();if(!ClassroomClient.content(db,lecture).toString().equals(content.toString()))throw new IOException("Lecture changed. Review a fresh email.");
            classRequest("Sending… Preparing recording",()->{
                File audio=ClassroomClient.recording(this,db,lecture);
                try{busyStage("Sending… Preparing recording");classroom.upload(draft.getString("id"),audio);}finally{audio.delete();}
                busyStage("Sending… Queuing student emails");return classroom.call("POST","/drafts/"+draft.getString("id")+"/send",new JSONObject());
            },result->classDeliveries());
        });Ui.button(send,"share",true,false);send.setEnabled(students.length()>0);
        if(students.length()==0)label(previewPanel,"This class has no available student email addresses.",14);
        button(previewPanel,"Edit message",()->classRequest("Opening editor…",()->classroom.call("POST","/drafts/"+draft.getString("id")+"/cancel",new JSONObject()),result->{
            JSONObject email=new JSONObject(draft.getJSONObject("email").toString());
            email.put("summary",new JSONArray().put(Db.obj("text",email.getString("summary"))));email.put("origin","Edited email draft");
            editClassEmail(lecture,content,roster,email);
        }));
        button(previewPanel,"Cancel",()->classRequest("Cancelling preview…",()->classroom.call("POST","/drafts/"+draft.getString("id")+"/cancel",new JSONObject()),result->{detailTab="Email";detail();}));
    }
    private void classDeliveries() {
        classRequest("Loading delivery status…",()->classroom.call("GET","/deliveries",null),this::renderDeliveries);
    }
    private void renderDeliveries(JSONObject result) throws Exception {
        clear("deliveries");label(body,"Email deliveries",25);JSONArray deliveries=result.getJSONArray("deliveries");boolean sending=false;
        if(deliveries.length()==0)label(body,"No deliveries yet",15);
        for(int i=0;i<deliveries.length();i++) {
            JSONObject delivery=deliveries.getJSONObject(i);LinearLayout card=readingCard();label(card,delivery.getString("title"),20);label(card,delivery.getString("course"),13);
            JSONObject counts=delivery.getJSONObject("counts");JSONObject immediate=delivery.optJSONObject("recording_counts");if(immediate==null)immediate=counts;
            int pending=immediate.optInt("pending")+immediate.optInt("sending"),sent=immediate.optInt("sent");
            if(pending>0){sending=true;ProgressBar spinner=new ProgressBar(this);card.addView(spinner,new LinearLayout.LayoutParams(dp(36),dp(36)));label(card,"Sending… "+sent+" sent · "+pending+" remaining",18);}
            else label(card,sent+" emails sent",18);
            JSONObject reminders=delivery.optJSONObject("reminder_counts");if(reminders!=null&&reminders.optInt("pending")>0)label(card,reminders.optInt("pending")+" future reminder emails scheduled",14);
            if(counts.optInt("uncertain")>0)label(card,counts.optInt("uncertain")+" need checking in Google Sent mail",14);
            if(counts.optInt("failed")>0)label(card,counts.optInt("failed")+" emails failed",14);
            if(!delivery.optString("error").isEmpty())label(card,delivery.getString("error"),14);
            if(counts.optInt("pending")>0 || delivery.getString("state").equals("draft"))button(card,"Cancel pending emails",()->classRequest("Cancelling pending emails…",()->classroom.call("POST","/drafts/"+delivery.getString("id")+"/cancel",new JSONObject()),r->classDeliveries()));
        }
        button(body,"Refresh",this::classDeliveries);button(body,"Back",this::classroomScreen);
        if(sending)scheduleDeliveryRefresh();
    }
    private void scheduleDeliveryRefresh() {
        final int epoch=screenEpoch;
        handler.postDelayed(()->{
            if(screenEpoch!=epoch || !screen.equals("deliveries") || classBusy)return;
            classWorker.execute(()->{
                try{JSONObject result=classroom.call("GET","/deliveries",null);handler.post(()->{if(screenEpoch==epoch&&!classBusy)safely(()->renderDeliveries(result));});}
                catch(Exception e){handler.post(()->{if(screenEpoch==epoch)label(body,"Could not refresh delivery status. Tap Refresh to try again.",14);});}
            });
        },3000);
    }
    private void confirmDelete(boolean audioOnly) throws Exception {
        idle(); List<Db.Row> parts=db.rows("SELECT * FROM part WHERE lecture=?",selected); int tasks=db.tasks(selected).size(); long count=db.one("SELECT COUNT(*) AS n FROM reminder r JOIN task t ON t.id=r.task WHERE t.lecture=? AND r.state NOT IN ('cancelled','fired','time_passed','skipped_past')",selected).n("n");
        new AlertDialog.Builder(this).setTitle(audioOnly?"Delete source audio?":"Delete this lecture?").setMessage(audioOnly?"Transcript, notes and tasks stay. Source playback will no longer be available.":"This removes the lecture, "+tasks+" tasks and cancels "+count+" active reminders.").setNegativeButton("Keep",null).setPositiveButton("Delete",(d,w)->safely(()-> {
            idle(); playback.stop();
            if(!audioOnly) { db.transaction(()-> {for(Db.Row t:db.tasks(selected)) db.cancelReminders(t.n("id"));db.exec("DELETE FROM lecture WHERE id=?",selected);}); Reminders.reconcile(this,db); }
            for(Db.Row p:parts) { File file=new File(p.s("path")).getCanonicalFile(); String root=getFilesDir().getCanonicalPath()+File.separator; if(!file.getPath().startsWith(root)) throw new IOException("Unexpected audio path"); if(file.exists() && !file.delete()) throw new IOException("Unable to remove source audio"); }
            if(!audioOnly) {
                File exports=new File(getCacheDir(),"exports"); File[] copies=exports.listFiles();
                if(copies!=null) for(File copy:copies) if(copy.getName().startsWith("ClassEcho-"+selected+"-")) { revokeUriPermission(new Uri.Builder().scheme("content").authority("org.classecho.app.exports").appendPath(copy.getName()).build(),Intent.FLAG_GRANT_READ_URI_PERMISSION); copy.delete(); }
                for(Db.Row p:parts) {
                    File parent=new File(p.s("path")).getCanonicalFile().getParentFile(); File legacy=new File(getFilesDir(),"lectures").getCanonicalFile();
                    if(legacy.equals(parent.getParentFile())) new File(parent,"transcript.txt").delete();
                    parent.delete(); // Only removes an empty directory; other audio parts are never traversed.
                }
            }
            if(audioOnly) detail(); else { selected=0; history(); }
        })).show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data) { super.onActivityResult(request,result,data);
        if(request==31){if(result==RESULT_OK&&data!=null)safely(()->acceptGoogle(com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data)));else alert("Google connection was cancelled.");return;}
        if((request==20 || request==21) && result==RESULT_OK && data!=null && data.getData()!=null) safely(()-> { if(!app.pipeline.importModel(data.getData(),request==21?"asr":"llm")) throw new IOException("Finish the current operation before importing"); models(); }); }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(request,permissions,results);
        if(request==7) { if(results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED) safely(this::startCapture); else alert("Microphone permission is required to record."); }
        if(request==8) { Reminders.reconcile(this,db); if(screen.equals("reminders")) reminders(); }
    }
    @Override protected void onResume() { super.onResume();if(classroom!=null && classroom.pending() && !classBusy)finishClassroom(); if(db!=null) { Reminders.reconcile(this,db); if(screen.equals("reminders")) reminders(); } }
    @Override protected void onPause() {
        playback.stop(); if(app!=null) {
            // Recording is owned by RecordingService and continues after minimizing.

        } super.onPause();
    }
    @Override protected void onSaveInstanceState(Bundle state) { super.onSaveInstanceState(state); state.putLong("lecture",selected);state.putString("detailTab",detailTab);state.putBoolean("choosingRecord",choosingRecord);state.putLong("pendingResume",pendingResume);state.putString("pendingTitle",pendingTitle);state.putString("pendingLanguage",pendingLanguage); }
    @Override protected void onDestroy() { handler.removeCallbacks(pulse);classWorker.shutdown(); playback.stop(); super.onDestroy(); }
}
