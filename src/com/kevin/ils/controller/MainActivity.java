package com.kevin.ils.controller;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.content.res.Configuration;
import android.view.MotionEvent;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class MainActivity extends Activity {
    static final UUID NUS = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e");
    static final UUID RX  = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e");
    static final UUID TX  = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    final Handler ui = new Handler(Looper.getMainLooper());
    BluetoothAdapter adapter;
    BluetoothLeScanner scanner;
    BluetoothGatt gatt;
    BluetoothGattCharacteristic rxChar;
    // Frame-level command queue: one whole !...; frame at a time, chunked
    // at 20B inside the frame, with an optional settle delay after the
    // frame completes (used after mode switches so the firmware has time
    // to change mode before the dependent command arrives).
    static class QueuedCmd {
        final String cmd; final long delayAfterMs;
        QueuedCmd(String cmd, long delayAfterMs) {
            this.cmd = cmd; this.delayAfterMs = delayAfterMs;
        }
    }
    final ArrayDeque<QueuedCmd> cmdQueue = new ArrayDeque<>();
    QueuedCmd activeCmd = null;
    final ArrayDeque<byte[]> chunkQueue = new ArrayDeque<>();
    boolean writing = false, scanning = false;
    int writeGen = 0; // watchdog token: stale watchdogs must not kill a later chunk
    long nextFrameAtMs = 0; // settle-delay gate: no new frame before this time
    String currentMode = "unknown";        // road / visualizer / demo / settings
    String currentVisualizerMode = "basic"; // basic / dynamic
    String lastDemoRoutine = null;          // last routine tapped (null = none/stopped)
    final Set<String> seen = new HashSet<>();
    final StringBuilder txBuffer = new StringBuilder();
    final Map<String,String> settings = new HashMap<>();

    TextView status, logView;
    LinearLayout deviceList, root;
    LinearLayout[] pages; Button[] tabBtns;
    SharedPreferences prefs;

    // color state: R G B W brightness
    final int[] drl = {0,0,0,255,100};
    final int[] ts  = {255,132,0,0,100};
    TextView drlPreview, tsPreview;
    SeekBar[] drlBars = new SeekBar[5], tsBars = new SeekBar[5];
    boolean liveColor = true; // always live (Kevin 2026-12-21)
    Runnable pendingColor;
    boolean cycling = false;
    int cycleStep = 0;

    boolean mainShown = false;
    boolean dark = true;
    int BGc, CARDc, BORDERc, TEXTc, MUTEDc, ACCENTc;
    void applyTheme() {
        dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        if (dark) { BGc=Color.rgb(10,11,17); CARDc=Color.rgb(20,23,36); BORDERc=Color.rgb(45,55,85);
            TEXTc=Color.rgb(245,247,252); MUTEDc=Color.rgb(140,150,170); ACCENTc=Color.rgb(50,110,240); }
        else { BGc=Color.rgb(246,247,250); CARDc=Color.WHITE; BORDERc=Color.rgb(228,230,238);
            TEXTc=Color.rgb(25,28,38); MUTEDc=Color.rgb(120,128,145); ACCENTc=Color.rgb(25,28,38); }
    }
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("ils", MODE_PRIVATE);
        applyTheme();
        BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = bm != null ? bm.getAdapter() : null;
        showSplash();
        ui.postDelayed(this::showMain, 5000);
    }
    void showMain() {
        if (mainShown || isFinishing()) return;
        mainShown = true;
        buildUi();
        requestPerms();
        String last = prefs.getString("mac", null);
        if (last != null) log("Last controller: " + last + " — tap Reconnect, or Scan.");
    }
    void showSplash() {
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.setBackgroundColor(Color.rgb(5,6,12));
        frame.setOnClickListener(v -> showMain());
        android.widget.ImageView img = new android.widget.ImageView(this);
        int resId = getResources().getIdentifier("splash", "drawable", getPackageName());
        if (resId != 0) img.setImageResource(resId);
        img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        frame.addView(img, new android.widget.FrameLayout.LayoutParams(-1, -1));
        LinearLayout overlay = col();
        overlay.setPadding(48, 120, 48, 64);
        TextView title = label("ILS CONTROLLER", 34, true);
        title.setTextColor(Color.rgb(245,247,252));
        title.setGravity(Gravity.CENTER); title.setLetterSpacing(0.08f);
        overlay.addView(title);
        TextView sub = label("D R L  &  T U R N  S I G N A L S", 14, false);
        sub.setTextColor(Color.rgb(180,190,210));
        sub.setGravity(Gravity.CENTER);
        overlay.addView(sub);
        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1f));
        overlay.addView(spacer);
        TextView credit = label("kevin_credible_ & muse", 17, true);
        credit.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        credit.setTextColor(Color.rgb(235,238,245));
        credit.setGravity(Gravity.END);
        overlay.addView(credit);
        TextView ver = label("v1.5.1", 13, false);
        ver.setTypeface(android.graphics.Typeface.MONOSPACE);
        ver.setTextColor(Color.rgb(150,160,180));
        ver.setGravity(Gravity.END);
        overlay.addView(ver);
        frame.addView(overlay, new android.widget.FrameLayout.LayoutParams(-1, -1));
        setContentView(frame);
    }

    void requestPerms() {
        if (Build.VERSION.SDK_INT >= 31) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT}, 1);
        } else {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 1);
        }
    }
    boolean hasPerm(String p) {
        return Build.VERSION.SDK_INT < 23 || checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    // ---------- UI helpers ----------
    LinearLayout col() { LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout row() { LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL); return l; }
    static final int BG=Color.rgb(13,15,22), CARD=Color.rgb(27,31,43),
        BLUE=Color.rgb(74,144,226), MUTED=Color.rgb(170,176,190);
    GradientDrawable cardBg(int fill,int stroke){ GradientDrawable d=new GradientDrawable();
        d.setColor(fill); d.setCornerRadius(36); d.setStroke(2,stroke); return d; }
    TextView label(String s, float size, boolean bold) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(size);
        t.setTextColor(TEXTc); if (bold) t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setPadding(8, 14, 8, 6); return t;
    }
    TextView muted(String s,float size){ TextView t=label(s,size,false); t.setTextColor(MUTEDc); return t; }
    Button btn(String s, Runnable r) {
        Button btn = new Button(this); btn.setText(s); btn.setAllCaps(false);
        btn.setTextColor(dark?Color.rgb(140,190,255):Color.rgb(40,90,200)); btn.setBackground(cardBg(CARDc,BORDERc));
        btn.setPadding(10,18,10,18);
        btn.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(4,4,4,4); btn.setLayoutParams(lp); return btn;
    }
    void section(String title) { TextView t=label(title.toUpperCase(),17,true); t.setTextColor(MUTEDc); t.setLetterSpacing(0.12f); t.setPadding(8,32,8,10); root.addView(t); }
    void buttonRow(String[] labels, java.util.function.IntConsumer onTap) {
        LinearLayout r = row();
        for (int i = 0; i < labels.length; i++) { final int idx = i;
            r.addView(btn(labels[i], () -> onTap.accept(idx))); }
        root.addView(r);
    }
    /** Which firmware mode a control belongs to. The iOS app switches mode
     *  before touching a section, and the controller appears to ignore
     *  demo/visualizer/settings writes made from the wrong mode, so every
     *  contextual tap re-sends the mode first (with a settle delay). */
    enum Ctx { NONE, SETTINGS, VIS_BASIC, VIS_DYNAMIC, VIS_CURRENT, DEMO }

    void sendInCtx(Ctx ctx, String cmd) {
        switch (ctx) {
            case DEMO:
                // Re-assert demo mode, apply the setting, then restart the
                // last routine (if any) so timing/palette/fire changes are
                // actually visible instead of landing on an idle demo mode.
                if (lastDemoRoutine != null && !cmd.contains("activeDemoRoutine")) {
                    sendSequence("demo", "!W,mode:demo;", cmd,
                        "!W,activeDemoRoutine:" + lastDemoRoutine + ";");
                } else {
                    sendSequence("demo", "!W,mode:demo;", cmd);
                }
                break;
            case VIS_BASIC:
                currentVisualizerMode = "basic";
                sendSequence("visualizer/basic", "!W,mode:visualizer;",
                    "!W,visualizerMode:basic;", cmd);
                break;
            case VIS_DYNAMIC:
                currentVisualizerMode = "dynamic";
                sendSequence("visualizer/dynamic", "!W,mode:visualizer;",
                    "!W,visualizerMode:dynamic;", cmd);
                break;
            case VIS_CURRENT:
                sendSequence("visualizer/" + currentVisualizerMode,
                    "!W,mode:visualizer;",
                    "!W,visualizerMode:" + currentVisualizerMode + ";", cmd);
                break;
            case SETTINGS:
                // Settings writes land in settings mode, then return to road
                // so normal DRL/turn-signal operation resumes and the change
                // is visible (mirrors leaving the iOS settings screen).
                sendSequence("settings→road", "!W,mode:settings;", cmd,
                    "!W,mode:road;");
                break;
            default:
                send(cmd);
        }
    }

    /** Numbered selector 1..n, sends !W,key:N; */
    void selector(String title, String key, int n) { selector(title, key, n, Ctx.NONE); }
    void selector(String title, String key, int n, Ctx ctx) {
        root.addView(label(title, 16, false));
        int per = 7;
        for (int start = 1; start <= n; start += per) {
            LinearLayout r = row();
            for (int i = start; i <= Math.min(n, start + per - 1); i++) {
                final int v = i;
                r.addView(btn(String.valueOf(v),
                    () -> sendInCtx(ctx, "!W," + key + ":" + v + ";")));
            }
            root.addView(r);
        }
    }
    /** Named selector; labels are in firmware value order (1-based). */
    void namedSelector(String title,String key,String[] names,Ctx ctx){
        root.addView(label(title,16,true));
        for(int i=0;i<names.length;i+=2){ LinearLayout r=row();
            for(int j=i;j<Math.min(names.length,i+2);j++){ final int v=j+1;
                r.addView(btn(names[j],()->sendInCtx(ctx,"!W,"+key+":"+v+";"))); }
            root.addView(r); }
    }
    void toggle(String title, String key) { toggle(title, key, Ctx.NONE); }
    void toggle(String title, String key, Ctx ctx) {
        LinearLayout r = row();
        TextView t = label(title, 16, false);
        t.setLayoutParams(new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(this);
        sw.setOnCheckedChangeListener((v, on) ->
            sendInCtx(ctx, "!W," + key + ":" + on + ";"));
        r.addView(t); r.addView(sw); root.addView(r);
    }
    /** Toggle with explicit on/off frames (mirrors-off is a 2-key frame in iOS). */
    void toggleCustom(String title, Ctx ctx, String onCmd, String offCmd) {
        LinearLayout r = row();
        TextView t = label(title, 16, false);
        t.setLayoutParams(new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(this);
        sw.setOnCheckedChangeListener((v, on) -> sendInCtx(ctx, on ? onCmd : offCmd));
        r.addView(t); r.addView(sw); root.addView(r);
    }
    void timing(String title, String key, int min, int max, int initial) {
        timing(title, key, min, max, initial, Ctx.NONE);
    }
    void timing(String title, String key, int min, int max, int initial, Ctx ctx) {
        LinearLayout r = row();
        TextView t = label(title, 16, false);
        t.setLayoutParams(new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setText(String.valueOf(initial)); et.setTextColor(TEXTc);
        et.setLayoutParams(new LinearLayout.LayoutParams(220,
            LinearLayout.LayoutParams.WRAP_CONTENT));
        r.addView(t); r.addView(et);
        r.addView(btn("Send", () -> {
            try { int v = Integer.parseInt(et.getText().toString().trim());
                v = Math.max(min, Math.min(max, v)); et.setText(String.valueOf(v));
                sendInCtx(ctx, "!W," + key + ":" + v + ";");
            } catch (Exception e) { toast("Enter " + min + "–" + max); }
        }));
        root.addView(r);
    }

    void showPage(int idx){
        for(int i=0;i<pages.length;i++){ pages[i].setVisibility(i==idx?View.VISIBLE:View.GONE);
            tabBtns[i].setTextColor(i==idx?(dark?Color.rgb(120,180,255):Color.rgb(70,110,220)):MUTEDc);
            tabBtns[i].setBackground(cardBg(i==idx?(dark?Color.rgb(30,45,90):Color.rgb(235,240,255)):BGc, i==idx?(dark?Color.rgb(30,45,90):Color.rgb(235,240,255)):BGc)); }
    }
    void buildUi() {
        LinearLayout shell=col(); shell.setBackgroundColor(BGc);
        LinearLayout header=col(); header.setPadding(20,16,20,4); shell.addView(header);
        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(BGc);
        sv.setLayoutParams(new LinearLayout.LayoutParams(-1,0,1f));
        LinearLayout pageHost=col(); pageHost.setPadding(20,4,20,60); sv.addView(pageHost);
        shell.addView(sv);
        pages=new LinearLayout[4];
        for(int i=0;i<4;i++){ pages[i]=col(); pageHost.addView(pages[i]); }
        LinearLayout tabs=row(); tabs.setBackgroundColor(dark?Color.rgb(13,15,24):Color.WHITE); tabs.setPadding(6,8,6,14);
        String[] tabNames={"🚗\nRoad","🎵\nVisualizer","✨\nDemo","⚙️\nSettings"};
        tabBtns=new Button[4];
        for(int i=0;i<4;i++){ final int idx=i;
            tabBtns[i]=btn(tabNames[i],()->{ showPage(idx);
                String m=new String[]{"road","visualizer","demo","settings"}[idx];
                if(m.equals("visualizer")) sendSequence("visualizer/"+currentVisualizerMode,
                    "!W,mode:visualizer;","!W,visualizerMode:"+currentVisualizerMode+";");
                else if(m.equals("demo")&&lastDemoRoutine!=null) sendSequence("demo",
                    "!W,mode:demo;","!W,activeDemoRoutine:"+lastDemoRoutine+";");
                else sendSequence(m,"!W,mode:"+m+";"); });
            tabs.addView(tabBtns[i]); }
        shell.addView(tabs); setContentView(shell);
        root=header;
        root.addView(label("ILS Controller", 30, true));
        root.addView(muted("YAMAHA R6 · DRL & TURN SIGNALS · v1.5.1", 14));
        status = label("Not connected", 16, false); root.addView(status);
        LinearLayout r = row();
        r.addView(btn("Scan", this::startScan));
        r.addView(btn("Reconnect", this::reconnect));
        r.addView(btn("Disconnect", this::disconnect));
        root.addView(r);
        deviceList = col(); root.addView(deviceList);
        LinearLayout r2 = row();
        r2.addView(btn("Read Settings", () -> send("!R;")));
        r2.addView(btn("Clear Log", () -> logView.setText("")));
        root.addView(r2);

        root=pages[0];
        section("Road");
        root.addView(muted("Normal riding mode. Pick DRL / turn-signal colors below.",14));

        section("DRL Color");
        drlPreview = colorBlock(drl, drlBars, "drlColor");
        section("Turn Signal Color");
        tsPreview = colorBlock(ts, tsBars, "tsColor");
        LinearLayout cr = row();
        cr.addView(btn("🌈 Custom DRL cycle", this::toggleCycle));
        root.addView(cr);

        root=pages[1];
        section("Visualizer Mode");
        root.addView(muted("Your lights are in visualizer mode and will respond to external audio inputs.",14));
        LinearLayout vr = row();
        vr.addView(btn("▶ Activate Visualizer", () ->
            sendSequence("visualizer/" + currentVisualizerMode,
                "!W,mode:visualizer;",
                "!W,visualizerMode:" + currentVisualizerMode + ";")));
        root.addView(vr);
        buttonRow(new String[]{"Basic","Dynamic"}, i -> {
            currentVisualizerMode = i == 0 ? "basic" : "dynamic";
            sendSequence("visualizer/" + currentVisualizerMode,
                "!W,mode:visualizer;",
                "!W,visualizerMode:" + currentVisualizerMode + ";");
        });
        toggle("Use color palette (Basic)", "basicVisualizerColorPaletteEnabled", Ctx.VIS_BASIC);
        String[] palettes={"Rainbow","Sunset","Ocean","Pina Colada","Sulfur","No Green"};
        namedSelector("Basic Colors","basicVisualizerColorPalette",palettes,Ctx.VIS_BASIC);
        selector("Basic Animation (one is Volume Meter)", "basicVisualizerAnimation", 2, Ctx.VIS_BASIC);
        namedSelector("Dynamic Colors","dynamicVisualizerColorPalette",palettes,Ctx.VIS_DYNAMIC);
        selector("Dynamic Animation (one is Pulse)", "dynamicVisualizerAnimation", 7, Ctx.VIS_DYNAMIC);
        namedSelector("Frequency","visualizerFrequency",
            new String[]{"63 Hz","2","3","4","5","6","7"},Ctx.VIS_CURRENT);

        root=pages[2];
        section("Demo Mode");
        root.addView(muted("Your lights are in demo mode. Select a routine below to begin demo…",14));
        LinearLayout dr = row();
        dr.addView(btn("▶ Activate Demo", () -> {
            if (lastDemoRoutine != null) {
                sendSequence("demo", "!W,mode:demo;",
                    "!W,activeDemoRoutine:" + lastDemoRoutine + ";");
            } else {
                sendSequence("demo", "!W,mode:demo;");
                log("Demo mode on — tap a routine below to start it.");
            }
        }));
        root.addView(dr);
        String[] routines = {"turnSignalPatterns","startupAnimations","rainbowCycle1",
            "rainbowCycle2","theaterChase1","fireDemo","kittDemo","meteorDemo","null"};
        String[] routineNames={"Turn Signal Patterns","Start Up Animations","Rainbow Cycle 1",
            "Rainbow Cycle 2","Theater Chase 1","Fire Demo","Kitt Demo","Meteor Demo","Stop"};
        String[] routineDesc={
            "Run through pre-programmed animations. 15 seconds of turn signal animations + 3 seconds idle time",
            "Run through pre-programmed startup animations",
            "Scrolling rainbow across all zones.","Scrolling rainbow across all zones.",
            "Theater billboard style animation changing through pre-programmed animations, timing is adjustable.",
            "Burn baby burn. Fire will be animated on all 4 zones of the vehicle (DRL's and rear signals). Select red, green, or blue fire.",
            "KITT-style scanning demo.","Meteor demo.","Stop the active demo routine."};
        for(int i=0;i<routines.length;i++){ final String name=routines[i];
            LinearLayout card=col(); card.setBackground(cardBg(CARDc,BORDERc)); card.setPadding(18,10,18,16);
            LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(-1,-2); clp.setMargins(0,8,0,8);
            card.setLayoutParams(clp);
            card.addView(label(routineNames[i],19,false));
            card.addView(muted(routineDesc[i],14));
            LinearLayout rr=row(); rr.addView(btn(name.equals("null")?"STOP":"START",()->{
                lastDemoRoutine=name.equals("null")?null:name;
                sendInCtx(Ctx.DEMO,"!W,activeDemoRoutine:"+name+";"); }));
            card.addView(rr); root.addView(card); }
        root.addView(muted("Theater Chase 2 appears in the original app but its command was not in the capture, so it is not guessed here.",13));
        timing("Turn-signal patterns timing ms", "demoTurnSignalPatternsTiming", 50, 3000, 900, Ctx.DEMO);
        timing("Rainbow 1 timing", "demoRainbowCycle1Timing", 1, 1000, 200, Ctx.DEMO);
        namedSelector("Rainbow 1 Colors","demoRainbowCycle1ColorPalette",palettes,Ctx.DEMO);
        timing("Rainbow 2 timing", "demoRainbowCycle2Timing", 1, 1000, 200, Ctx.DEMO);
        namedSelector("Rainbow 2 Colors","demoRainbowCycle2ColorPalette",palettes,Ctx.DEMO);
        timing("Theater chase timing", "demoTheaterChase1Timing", 1, 1000, 250, Ctx.DEMO);
        namedSelector("Fire front-right","demoFireColorFrontRight",new String[]{"Red","Green","Blue"},Ctx.DEMO);
        namedSelector("Fire front-left","demoFireColorFrontLeft",new String[]{"Red","Green","Blue"},Ctx.DEMO);
        namedSelector("Fire rear-right","demoFireColorRearRight",new String[]{"Red","Green","Blue"},Ctx.DEMO);
        namedSelector("Fire rear-left","demoFireColorRearLeft",new String[]{"Red","Green","Blue"},Ctx.DEMO);

        root=pages[3];
        section("Settings");
        root.addView(muted("Adjust system settings and setup your lighting configuration or apply a system preset.",14));
        section("Basic options");
        selector("Turn Signal Animation (current in iOS: Double Pulse)", "tsAnimation", 7, Ctx.SETTINGS);
        namedSelector("Startup Animation","startupAnimation",
            new String[]{"Ramp Up","Wipe In/Out","Look","Blink","Wink","Stepped Wipe","Rainbow Wipe"},Ctx.SETTINGS);
        namedSelector("Shutdown Animation","shutdownAnimation",
            new String[]{"Ramp Down","Wipe In","Wipe Out","Stepped Wipe","Look","Wink"},Ctx.SETTINGS);
        namedSelector("Hazard Animation","hazardAnimation",
            new String[]{"Standard","Strobe (L+R)","Strobe","Chunk","Wipe"},Ctx.SETTINGS);
        section("Advanced options");
        timing("TS on ms", "tsOnTime", 50, 1500, 50, Ctx.SETTINGS);
        timing("TS off ms", "tsOffTime", 50, 1500, 50, Ctx.SETTINGS);
        timing("Signal on ms", "sigOnTime", 50, 1500, 50, Ctx.SETTINGS);
        timing("Signal off ms", "sigOffTime", 50, 1500, 50, Ctx.SETTINGS);
        toggle("Aux input", "auxInputEnabled", Ctx.SETTINGS);
        selector("Aux input type", "auxInputType", 2, Ctx.SETTINGS);
        // iOS sends mirrors-off as one 2-key frame (also kills turn-assist).
        toggleCustom("Mirrors", Ctx.SETTINGS,
            "!W,mirrorsEnabled:true;",
            "!W,mirrorsEnabled:false,mirrorsTurnAssistLightingEnabled:false;");
        selector("Mirrors idle mode", "mirrorsIdleMode", 4, Ctx.SETTINGS);
        toggle("Mirrors turn-assist lighting", "mirrorsTurnAssistLightingEnabled", Ctx.SETTINGS);

        section("⚠️ Auto-learn");
        root.addView(label("Teaches turn-signal flash rate. Only rerun if you "
            + "changed turn-signal bulbs/resistors. Bike parked, signals working.", 14, false));
        LinearLayout ar = row();
        ar.addView(btn("Run auto-learn…", this::confirmAutolearn));
        ar.addView(btn("Stop auto-learn", () -> send("!W,runningAutolearn:false;")));
        root.addView(ar);

        section("Raw command");
        LinearLayout raw = row();
        EditText rawEt = new EditText(this);
        rawEt.setHint("!W,mode:road;"); rawEt.setTextColor(TEXTc);
        rawEt.setHintTextColor(Color.GRAY);
        rawEt.setLayoutParams(new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 2f));
        raw.addView(rawEt);
        raw.addView(btn("Send", () -> { String s = rawEt.getText().toString().trim();
            if (!s.isEmpty()) send(s.endsWith(";") ? s : s + ";"); }));
        root.addView(raw);

        section("Log");
        logView = label("", 12, false);
        logView.setTypeface(android.graphics.Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        root.addView(logView);
        refreshPreviews(); showPage(0);
    }


    /** Gradient slider: track fades base->color (or full hue), big thumb. */
    class FadeSlider extends View {
        int max = 255, value = 0; int endColor; boolean hueMode = false;
        java.util.function.IntConsumer onChange;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        FadeSlider(Context c, int endColor) { super(c); this.endColor = endColor;
            setMinimumHeight(96); }
        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), 96); }
        float frac() { return max == 0 ? 0 : value / (float) max; }
        int thumbColor() {
            if (hueMode) return Color.HSVToColor(new float[]{frac() * 360f, 1f, 1f});
            int base = dark ? Color.rgb(25,28,40) : Color.rgb(235,238,245);
            float t = frac();
            return Color.rgb((int)(Color.red(base)+(Color.red(endColor)-Color.red(base))*t),
                (int)(Color.green(base)+(Color.green(endColor)-Color.green(base))*t),
                (int)(Color.blue(base)+(Color.blue(endColor)-Color.blue(base))*t));
        }
        @Override protected void onDraw(Canvas cv) {
            float pad = 34, w = getWidth() - pad * 2, cy = getHeight() / 2f;
            RectF track = new RectF(pad, cy - 13, pad + w, cy + 13);
            int base = dark ? Color.rgb(25,28,40) : Color.rgb(235,238,245);
            Shader sh;
            if (hueMode) {
                int[] cols = new int[13];
                for (int i = 0; i < 13; i++)
                    cols[i] = Color.HSVToColor(new float[]{i * 30f, 1f, 1f});
                sh = new LinearGradient(pad, 0, pad + w, 0, cols, null, Shader.TileMode.CLAMP);
            } else {
                sh = new LinearGradient(pad, 0, pad + w, 0, base, endColor, Shader.TileMode.CLAMP);
            }
            paint.setShader(sh); paint.setStyle(Paint.Style.FILL);
            cv.drawRoundRect(track, 13, 13, paint);
            paint.setShader(null); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(2);
            paint.setColor(BORDERc); cv.drawRoundRect(track, 13, 13, paint);
            float tx = pad + w * frac();
            paint.setStyle(Paint.Style.FILL); paint.setColor(thumbColor());
            cv.drawCircle(tx, cy, 30, paint);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(7);
            paint.setColor(Color.WHITE); cv.drawCircle(tx, cy, 30, paint);
        }
        void setFromX(float x) {
            float pad = 34, w = getWidth() - pad * 2;
            float t = Math.max(0, Math.min(1, (x - pad) / w));
            int v = Math.round(t * max);
            if (v != value) { value = v; invalidate();
                if (onChange != null) onChange.accept(v); }
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    setFromX(e.getX()); return true;
                case MotionEvent.ACTION_MOVE: setFromX(e.getX()); return true;
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                    getParent().requestDisallowInterceptTouchEvent(false); return true;
            }
            return super.onTouchEvent(e);
        }
        void setValue(int v) { value = Math.max(0, Math.min(max, v)); invalidate(); }
    }
    // sync handles so hue/presets/customs can refresh channel sliders
    final java.util.List<Runnable> colorSyncs = new java.util.ArrayList<>();
    void syncColors() { for (Runnable r : colorSyncs) r.run(); refreshPreviews(); }

    TextView colorBlock(int[] vals, SeekBar[] bars, String key) {
        LinearLayout card = col();
        card.setBackground(cardBg(CARDc, BORDERc));
        card.setPadding(28, 20, 28, 24);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.setMargins(0, 8, 0, 16); card.setLayoutParams(clp);
        root.addView(card);
        LinearLayout host = root; root = card;
        TextView preview = label("", 16, true);
        preview.setGravity(Gravity.CENTER); preview.setPadding(8, 30, 8, 30);
        root.addView(preview);
        // Hue slider: one rainbow pick sets R/G/B (keeps W + brightness)
        LinearLayout hr = row();
        TextView ht = label("Hue", 16, true);
        ht.setLayoutParams(new LinearLayout.LayoutParams(110, -2));
        FadeSlider hue = new FadeSlider(this, Color.RED);
        hue.hueMode = true; hue.max = 360;
        float[] hsv = new float[3];
        Color.RGBToHSV(vals[0], vals[1], vals[2], hsv);
        hue.value = Math.round(hsv[0]);
        hue.setLayoutParams(new LinearLayout.LayoutParams(0, 96, 1f));
        TextView hv = label("", 15, false);
        hv.setLayoutParams(new LinearLayout.LayoutParams(90, -2));
        hue.onChange = v -> {
            int c = Color.HSVToColor(new float[]{v, 1f, 1f});
            vals[0] = Color.red(c); vals[1] = Color.green(c); vals[2] = Color.blue(c);
            syncColors();
            if (liveColor) debounceColor(key, vals);
        };
        hr.addView(ht); hr.addView(hue); hr.addView(hv); root.addView(hr);
        String[] names = {"R","G","B","W","☀"};
        int[] maxes = {255,255,255,255,100};
        int[] endCols = {Color.rgb(255,60,60), Color.rgb(60,220,110),
            Color.rgb(80,140,255), Color.rgb(240,245,255), Color.rgb(255,210,90)};
        FadeSlider[] sliders = new FadeSlider[5];
        TextView[] valLabels = new TextView[5];
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            LinearLayout r = row();
            TextView t = label(names[i], 17, true);
            t.setTextColor(endCols[i]);
            t.setLayoutParams(new LinearLayout.LayoutParams(110, -2));
            FadeSlider fs = new FadeSlider(this, endCols[i]);
            fs.max = maxes[i]; fs.value = vals[i];
            fs.setLayoutParams(new LinearLayout.LayoutParams(0, 96, 1f));
            TextView v = label(String.valueOf(vals[i]) + (i == 4 ? "%" : ""), 16, true);
            v.setLayoutParams(new LinearLayout.LayoutParams(90, -2));
            fs.onChange = p2 -> { vals[idx] = p2;
                v.setText(String.valueOf(p2) + (idx == 4 ? "%" : ""));
                refreshPreviews();
                if (liveColor) debounceColor(key, vals); };
            sliders[i] = fs; valLabels[i] = v;
            r.addView(t); r.addView(fs); r.addView(v); root.addView(r);
        }
        colorSyncs.add(() -> {
            for (int i = 0; i < 5; i++) { sliders[i].setValue(vals[i]);
                valLabels[i].setText(String.valueOf(vals[i]) + (i == 4 ? "%" : "")); }
            float[] h2 = new float[3];
            Color.RGBToHSV(vals[0], vals[1], vals[2], h2);
            if (h2[1] > 0.05f) hue.setValue(Math.round(h2[0]));
        });
        // preset swatches
        Object[][] presets = {
            {"White",0,0,0,255,100},{"Warm",255,180,80,120,100},
            {"Red",255,0,0,0,100},{"Green",0,255,0,0,100},
            {"Blue",0,0,255,0,100},{"Amber",255,132,0,0,100},
            {"Purple",160,0,255,0,100},{"Cyan",0,255,255,0,100},
            {"Pink",255,60,160,0,100},{"Off",0,0,0,0,0}};
        for (int i = 0; i < presets.length; i += 5) {
            LinearLayout r = row();
            for (int j = i; j < Math.min(presets.length, i + 5); j++) {
                final Object[] pr = presets[j];
                r.addView(btn((String) pr[0], () -> {
                    for (int k = 0; k < 5; k++) vals[k] = (Integer) pr[k + 1];
                    syncColors(); sendColor(key, vals);
                }));
            }
            root.addView(r);
        }
        // saved customs (per key, persisted)
        LinearLayout customHost = col(); root.addView(customHost);
        Runnable[] rebuild = new Runnable[1];
        rebuild[0] = () -> {
            customHost.removeAllViews();
            String raw = prefs.getString("customs_" + key, "");
            if (!raw.isEmpty()) {
                TextView h = muted("My customs — tap to apply, long-press to delete", 14);
                customHost.addView(h);
                String[] items = raw.split(";");
                for (int i = 0; i < items.length; i += 3) {
                    LinearLayout r = row();
                    for (int j = i; j < Math.min(items.length, i + 3); j++) {
                        String[] parts = items[j].split(":");
                        if (parts.length != 2) continue;
                        final String name = parts[0];
                        final String[] nums = parts[1].split(" ");
                        Button b = btn("★ " + name, () -> {
                            for (int k = 0; k < 5 && k < nums.length; k++)
                                vals[k] = Integer.parseInt(nums[k]);
                            syncColors(); sendColor(key, vals);
                        });
                        b.setOnLongClickListener(v -> {
                            new AlertDialog.Builder(this)
                                .setTitle("Delete custom?")
                                .setMessage("Delete \"" + name + "\"?")
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("Delete", (d, w) -> {
                                    String cur = prefs.getString("customs_" + key, "");
                                    java.util.List<String> keep = new java.util.ArrayList<>();
                                    for (String it : cur.split(";"))
                                        if (!it.startsWith(name + ":")) keep.add(it);
                                    prefs.edit().putString("customs_" + key,
                                        String.join(";", keep)).apply();
                                    rebuild[0].run();
                                }).show();
                            return true;
                        });
                        r.addView(b);
                    }
                    customHost.addView(r);
                }
            }
        };
        rebuild[0].run();
        LinearLayout r = row();
        r.addView(btn("★ Save as custom", () -> {
            EditText et = new EditText(this);
            et.setHint("Name (e.g. Night purple)");
            et.setTextColor(TEXTc);
            new AlertDialog.Builder(this)
                .setTitle("Save custom color")
                .setView(et)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> {
                    String name = et.getText().toString().trim()
                        .replace(":", "").replace(";", "");
                    if (name.isEmpty()) name = "Custom";
                    String entry = name + ":" + vals[0] + " " + vals[1] + " "
                        + vals[2] + " " + vals[3] + " " + vals[4];
                    String cur = prefs.getString("customs_" + key, "");
                    java.util.List<String> keep = new java.util.ArrayList<>();
                    if (!cur.isEmpty()) for (String it : cur.split(";"))
                        if (!it.startsWith(name + ":")) keep.add(it);
                    keep.add(entry);
                    prefs.edit().putString("customs_" + key,
                        String.join(";", keep)).apply();
                    rebuild[0].run();
                    toast("Saved ★ " + name);
                }).show();
        }));
        root.addView(r);
        root = host;
        return preview;
    }
    void refreshPreviews() {
        if (drlPreview != null) stylePreview(drlPreview, drl, "DRL");
        if (tsPreview != null) stylePreview(tsPreview, ts, "TS");
    }
    void stylePreview(TextView t, int[] v, String name) {
        int r = Math.min(255, v[0] + v[3]), g = Math.min(255, v[1] + v[3]),
            b = Math.min(255, v[2] + v[3]);
        float f = v[4] / 100f;
        GradientDrawable pd = new GradientDrawable(); pd.setCornerRadius(28);
        pd.setColor(Color.rgb((int)(r*f), (int)(g*f), (int)(b*f)));
        t.setBackground(pd);
        t.setTextColor((r*f + g*f + b*f) > 380 ? Color.BLACK : Color.WHITE);
        t.setText("");
    }
    void sendColor(String key, int[] v) {
        String cmd = "!W," + key + ":" + v[0] + " " + v[1] + " " + v[2]
            + " " + v[3] + " " + v[4] + ";";
        // Colors worked bare in road/settings, so don't force a mode there.
        // But from demo/visualizer the strips are busy — return to road first.
        if (currentMode.equals("demo") || currentMode.equals("visualizer")) {
            sendSequence("road/color", "!W,mode:road;", cmd);
        } else {
            send(cmd);
        }
    }
    void debounceColor(String key, int[] v) {
        if (pendingColor != null) ui.removeCallbacks(pendingColor);
        int[] copy = v.clone();
        pendingColor = () -> sendColor(key, copy);
        ui.postDelayed(pendingColor, 250);
    }
    void toggleCycle() {
        cycling = !cycling;
        toast(cycling ? "Custom cycle ON" : "Custom cycle OFF");
        if (cycling) {
            // Streaming drlColor only shows in road mode.
            sendSequence("road/cycle", "!W,mode:road;");
            ui.postDelayed(this::cycleTick, 600);
        }
    }
    void cycleTick() {
        if (!cycling) return;
        float hue = (cycleStep++ % 36) * 10f;
        int c = Color.HSVToColor(new float[]{hue, 1f, 1f});
        send("!W,drlColor:" + Color.red(c) + " " + Color.green(c) + " "
            + Color.blue(c) + " 0 100;");
        ui.postDelayed(this::cycleTick, 400);
    }
    void confirmAutolearn() {
        new AlertDialog.Builder(this)
            .setTitle("Run auto-learn?")
            .setMessage("This reteaches the controller your turn-signal flash rate. "
                + "Only do this if the signal setup changed. Continue?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Yes, run it", (d, w) ->
                new AlertDialog.Builder(this)
                    .setTitle("Really sure?")
                    .setMessage("Parked, ignition on, signals working?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Run auto-learn",
                        (d2, w2) -> sendSequence("settings/autolearn",
                            "!W,mode:settings;", "!W,runningAutolearn:true;"))
                    .show())
            .show();
    }

    // ---------- BLE ----------
    void startScan() {
        if (adapter == null || !adapter.isEnabled()) { toast("Bluetooth off"); return; }
        if (Build.VERSION.SDK_INT >= 31 && !hasPerm(Manifest.permission.BLUETOOTH_SCAN)) {
            requestPerms(); return;
        }
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) { toast("No BLE scanner"); return; }
        seen.clear(); deviceList.removeAllViews();
        scanning = true; setStatus("Scanning…");
        scanner.startScan(scanCb);
        ui.postDelayed(() -> { if (scanning) { stopScan(); setStatus("Scan done"); } }, 12000);
    }
    void stopScan() {
        scanning = false;
        try { if (scanner != null) scanner.stopScan(scanCb); } catch (Exception ignored) {}
    }
    final ScanCallback scanCb = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult res) {
            BluetoothDevice d = res.getDevice();
            String name = null;
            try { name = d.getName(); } catch (SecurityException ignored) {}
            if (name == null && res.getScanRecord() != null)
                name = res.getScanRecord().getDeviceName();
            boolean nus = res.getScanRecord() != null
                && res.getScanRecord().getServiceUuids() != null
                && res.getScanRecord().getServiceUuids().toString().contains("6e400001");
            if (!nus && (name == null || !name.contains("I.L.S."))) return;
            if (!seen.add(d.getAddress())) return;
            final String label = (name != null ? name : "ILS") + "  " + d.getAddress()
                + "  " + res.getRssi() + " dBm";
            ui.post(() -> { LinearLayout r = row();
                r.addView(btn("Connect: " + label, () -> connect(d)));
                deviceList.addView(r); log("Found " + label); });
        }
        @Override public void onScanFailed(int e) {
            ui.post(() -> { scanning = false; setStatus("Scan failed: " + e); });
        }
    };
    void reconnect() {
        String mac = prefs.getString("mac", null);
        if (mac == null || adapter == null) { toast("No saved controller — Scan first"); return; }
        connect(adapter.getRemoteDevice(mac));
    }
    void connect(BluetoothDevice d) {
        stopScan(); disconnect();
        setStatus("Connecting " + d.getAddress() + "…");
        prefs.edit().putString("mac", d.getAddress()).apply();
        try {
            gatt = Build.VERSION.SDK_INT >= 23
                ? d.connectGatt(this, false, gattCb, BluetoothDevice.TRANSPORT_LE)
                : d.connectGatt(this, false, gattCb);
        } catch (SecurityException e) { toast("Bluetooth permission needed"); requestPerms(); }
    }
    void clearQueues() {
        synchronized (cmdQueue) {
            cmdQueue.clear(); chunkQueue.clear();
            activeCmd = null; writing = false; writeGen++; nextFrameAtMs = 0;
        }
    }
    void disconnect() {
        cycling = false;
        clearQueues();
        currentMode = "unknown";
        if (gatt != null) { try { gatt.disconnect(); gatt.close(); } catch (Exception ignored) {}
            gatt = null; rxChar = null; setStatus("Not connected"); }
    }
    final BluetoothGattCallback gattCb = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int st, int newState) {
            ui.post(() -> {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    setStatus("Connected — discovering…"); log("CONNECTED");
                    try { g.discoverServices(); } catch (SecurityException ignored) {}
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    setStatus("Disconnected"); log("DISCONNECTED status=" + st);
                    rxChar = null; currentMode = "unknown";
                    clearQueues();
                }
            });
        }
        @Override public void onServicesDiscovered(BluetoothGatt g, int st) {
            BluetoothGattService svc = g.getService(NUS);
            if (svc == null) { ui.post(() -> { setStatus("No Nordic UART service!");
                log("Services: " + g.getServices()); }); return; }
            rxChar = svc.getCharacteristic(RX);
            BluetoothGattCharacteristic tx = svc.getCharacteristic(TX);
            ui.post(() -> { setStatus("Connected ✓"); log("NUS ready"); });
            if (tx != null) {
                try {
                    g.setCharacteristicNotification(tx, true);
                    BluetoothGattDescriptor cccd = tx.getDescriptor(CCCD);
                    if (cccd != null) {
                        if (Build.VERSION.SDK_INT >= 33) {
                            g.writeDescriptor(cccd,
                                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                        } else {
                            cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                            g.writeDescriptor(cccd);
                        }
                    } else ui.postDelayed(() -> send("!R;"), 400);
                } catch (SecurityException ignored) {}
            } else ui.postDelayed(() -> send("!R;"), 400);
        }
        @Override public void onDescriptorWrite(BluetoothGatt g,
                BluetoothGattDescriptor d, int st) {
            ui.post(() -> { log("TX notifications on"); send("!R;"); });
        }
        @Override public void onCharacteristicWrite(BluetoothGatt g,
                BluetoothGattCharacteristic c, int st) {
            synchronized (cmdQueue) { writing = false; writeGen++; }
            pump();
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g,
                BluetoothGattCharacteristic c) { onTx(c.getValue()); }
        @Override public void onCharacteristicChanged(BluetoothGatt g,
                BluetoothGattCharacteristic c, byte[] value) { onTx(value); }
    };
    void onTx(byte[] value) {
        if (value == null) return;
        String s = new String(value, StandardCharsets.UTF_8);
        ui.post(() -> {
            log("RX← " + s);
            txBuffer.append(s);
            int idx;
            while ((idx = txBuffer.indexOf(";")) >= 0) {
                String frame = txBuffer.substring(0, idx);
                txBuffer.delete(0, idx + 1);
                parseFrame(frame);
            }
        });
    }
    void parseFrame(String frame) {
        String f = frame.trim();
        if (f.startsWith("!")) f = f.substring(1);
        if (f.startsWith("R,") || f.startsWith("W,")) f = f.substring(2);
        for (String pair : f.split(",")) {
            int c = pair.indexOf(':');
            if (c > 0) settings.put(pair.substring(0, c).trim(),
                                    pair.substring(c + 1).trim());
        }
        if (!settings.isEmpty()) log("Settings: " + settings);
        // If the !R; reply carries state, adopt it for mode tracking.
        if (settings.containsKey("mode")) currentMode = settings.get("mode");
        if (settings.containsKey("visualizerMode"))
            currentVisualizerMode = settings.get("visualizerMode");
        if (settings.containsKey("activeDemoRoutine")) {
            String r = settings.get("activeDemoRoutine");
            lastDemoRoutine = "null".equals(r) ? null : r;
        }
    }
    static final long MODE_SETTLE_MS = 500;   // after a mode switch
    static final long SUBMODE_SETTLE_MS = 350; // after visualizerMode
    static final long FRAME_GAP_MS = 120;      // between other frames

    void send(String cmd) { enqueue(cmd, FRAME_GAP_MS); }

    /** Send frames strictly in order, waiting for each frame's writes to
     *  complete plus a settle delay after mode/submode switches, so a
     *  dependent command never lands before the firmware changed mode. */
    void sendSequence(String label, String... cmds) {
        if (gatt == null || rxChar == null) {
            toast("Not connected");
            log("DROP sequence [" + label + "] (offline): " + Arrays.toString(cmds));
            return;
        }
        log("SEQ [" + label + "] → " + String.join("  ", cmds));
        for (String cmd : cmds) {
            long delay = FRAME_GAP_MS;
            if (cmd.startsWith("!W,mode:")) {
                delay = MODE_SETTLE_MS;
                currentMode = cmd.substring(8, cmd.length() - 1);
            } else if (cmd.startsWith("!W,visualizerMode:")) {
                delay = SUBMODE_SETTLE_MS;
                currentVisualizerMode = cmd.substring(18, cmd.length() - 1);
            }
            enqueue(cmd, delay);
        }
    }

    void enqueue(String cmd, long delayAfterMs) {
        if (gatt == null || rxChar == null) {
            toast("Not connected"); log("DROP (offline): " + cmd); return;
        }
        // Keep mode tracking honest for raw commands too.
        if (cmd.startsWith("!W,mode:") && cmd.endsWith(";"))
            currentMode = cmd.substring(8, cmd.length() - 1);
        synchronized (cmdQueue) { cmdQueue.add(new QueuedCmd(cmd, delayAfterMs)); }
        pump();
    }

    void pump() {
        byte[] chunk;
        synchronized (cmdQueue) {
            if (writing) return;
            if (chunkQueue.isEmpty()) {
                if (activeCmd != null) {
                    // Frame finished: gate the next frame behind its settle
                    // delay (even if the queue is momentarily empty, so a
                    // quick follow-up tap still waits for the mode switch).
                    nextFrameAtMs = System.currentTimeMillis()
                        + activeCmd.delayAfterMs;
                    activeCmd = null;
                }
                if (cmdQueue.isEmpty()) return;
                long wait = nextFrameAtMs - System.currentTimeMillis();
                if (wait > 0) { ui.postDelayed(this::pump, wait); return; }
                activeCmd = cmdQueue.poll();
                log("TX→ " + activeCmd.cmd);
                byte[] bytes = activeCmd.cmd.getBytes(StandardCharsets.UTF_8);
                for (int i = 0; i < bytes.length; i += 20)
                    chunkQueue.add(Arrays.copyOfRange(bytes, i,
                        Math.min(bytes.length, i + 20)));
            }
            chunk = chunkQueue.poll();
            writing = true;
        }
        final int gen;
        synchronized (cmdQueue) { gen = ++writeGen; }
        boolean ok = false;
        try {
            rxChar.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            if (Build.VERSION.SDK_INT >= 33) {
                ok = gatt.writeCharacteristic(rxChar, chunk,
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == 0;
            } else {
                rxChar.setValue(chunk);
                ok = gatt.writeCharacteristic(rxChar);
            }
        } catch (SecurityException ignored) {}
        if (!ok) {
            // Put the chunk back at the head and retry shortly.
            synchronized (cmdQueue) { writing = false; chunkQueue.addFirst(chunk); }
            ui.postDelayed(this::pump, 150);
        } else {
            // Watchdog: only unstick if THIS chunk's callback never fired.
            // (v1.0's watchdog could fire during a later chunk and force a
            // concurrent write.)
            ui.postDelayed(() -> {
                synchronized (cmdQueue) {
                    if (writing && writeGen == gen) {
                        writing = false; writeGen++;
                        log("Watchdog: write callback timeout, continuing");
                    } else return;
                }
                pump();
            }, 2000);
        }
    }

    void setStatus(String s) { ui.post(() -> status.setText(s)); }
    void toast(String s) { ui.post(() -> Toast.makeText(this, s, Toast.LENGTH_SHORT).show()); }
    void log(String s) {
        String line = "[" + new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date())
            + "] " + s + "\n";
        ui.post(() -> { if (logView != null) logView.append(line); });
    }
    @Override protected void onDestroy() { stopScan(); disconnect(); super.onDestroy(); }
}
