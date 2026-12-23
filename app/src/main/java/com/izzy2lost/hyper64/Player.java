// SPDX-License-Identifier: GPL-2.0-only
package com.izzy2lost.hyper64;

import android.app.*;
import android.content.SharedPreferences;
import android.os.*;
import android.view.*;
import android.widget.*;
import android.graphics.*;
import android.window.OnBackInvokedDispatcher;
import java.util.*;

public class Player extends Activity implements SurfaceHolder.Callback {
    static native void surface(Surface s);
    static native boolean start(String dir,String id);
    static native boolean frame(int keys,int x,int y,int gas,int brake);
    static native void stop();
    static native void options(int scale,int filter);
    static native float fps();

    // Internal resolution in tenths, as the core expects, and the screen filters (bridge.c order).
    static final int[] SCALES={10,15,20,25,30,35,40,50,60};
    static final String[] SCALE_NAMES={"1× native (512×448)","1.5× (768×672)","2× (1024×896)","2.5× (1280×1120)","3× (1536×1344)",
        "3.5× (1792×1568)","4× (2048×1792)","5× (2560×2240)","6× (3072×2688)"};
    static final String[] FILTERS={"Sharp","Smooth","Pixels","CRT"};
    static final String[] FILTER_NAMES={"Sharp: crisp, evenly scaled","Smooth: soft bilinear","Pixels: nearest neighbour","CRT: scanlines and mask"};

    volatile boolean active,paused,exit;
    volatile Surface target;
    volatile int buttons,hat,stickX,stickY,gas,brake,touch,tx,ty;
    int game;
    Pad pad;
    TextView status,counter;
    boolean done,showFps;
    volatile boolean running;
    int scale=10,filter,dialogs;
    SharedPreferences prefs;
    final Handler ui=new Handler(Looper.getMainLooper());
    final Runnable tick=new Runnable(){public void run(){
        if(running&&showFps)counter.setText(String.format(Locale.US,"%.1f FPS · %s",fps(),scaleLabel()));
        if(showFps)ui.postDelayed(this,500);
    }};

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        game=getIntent().getIntExtra("set",0);
        if(game<1||game>=Sets.ids.length){finish();return;}
        prefs=getSharedPreferences("video",MODE_PRIVATE);
        scale=prefs.getInt("scale",10);
        filter=Math.max(0,Math.min(FILTERS.length-1,prefs.getInt("filter",0)));
        showFps=prefs.getBoolean("fps",false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout box=new FrameLayout(this);
        box.setBackgroundColor(Color.BLACK);
        SurfaceView screen=new SurfaceView(this){
            @Override protected void onMeasure(int ws,int hs){
                int w=MeasureSpec.getSize(ws),h=MeasureSpec.getSize(hs);
                setMeasuredDimension(Math.min(w,h*4/3),Math.min(h,w*3/4));
            }
        };
        screen.getHolder().addCallback(this);
        box.addView(screen,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        pad=new Pad(); box.addView(pad);
        status=new TextView(this); status.setTextColor(Color.WHITE); status.setTextSize(18);
        status.setText("Loading "+Sets.titles[game]+"…");
        box.addView(status,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
        counter=new TextView(this); counter.setTextColor(0xffbcfa59); counter.setTextSize(13);
        counter.setTypeface(Typeface.MONOSPACE,Typeface.BOLD); counter.setShadowLayer(3,0,0,Color.BLACK);
        counter.setPadding(0,12,0,0); counter.setVisibility(showFps?View.VISIBLE:View.GONE);
        box.addView(counter,new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        setContentView(box);
        immersive(); // needs the decor view that setContentView creates
        if(showFps)ui.post(tick);
        // Android 13+ delivers Back through the dispatcher; onBackPressed covers older releases.
        if(Build.VERSION.SDK_INT>=33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::menu);
        new Thread(null,this::play,"MAME",8388608).start();
    }
    @SuppressWarnings("deprecation")
    void immersive(){
        if(Build.VERSION.SDK_INT>=30){
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c=getWindow().getInsetsController();
            if(c!=null){
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else getWindow().getDecorView().setSystemUiVisibility(5894);
    }
    void play(){
        String error=null;
        try{
            System.loadLibrary("hyper");
            Surface bound=null;
            while(!exit && target==null)SystemClock.sleep(16);
            if(!exit){
                options(scale,filter);
                surface(bound=target);
                if(!start(getFilesDir().getAbsolutePath(),Sets.ids[game]))
                    error="MAME could not start the game. Check the game and hng64.zip against MAME 0.289.";
                else {
                    running=true;
                    runOnUiThread(()->status.setVisibility(View.GONE));
                    while(!exit){
                        Surface s=target;
                        if(bound!=s){surface(s);bound=s;}
                        if(!active||paused||s==null||!s.isValid()){SystemClock.sleep(16);continue;}
                        if(!frame(buttons|hat|touch,tx!=0?tx:stickX,ty!=0?ty:stickY,gas,brake))break;
                    }
                }
                running=false;
                stop();
            }
        }catch(LinkageError e){error="Unable to load the ARM64 core. "+e.getMessage();}
        final String msg=error;
        runOnUiThread(()->{
            done=true;
            if(isDestroyed()){terminate();return;}
            if(msg==null||exit)finish();
            else new AlertDialog.Builder(this).setTitle("Launch failed").setMessage(msg)
                .setCancelable(false).setPositiveButton("Library",(d,w)->finish()).show();
        });
    }
    // The core has process-global state. Each new session starts in a fresh game process.
    void terminate(){android.os.Process.killProcess(android.os.Process.myPid());}
    @Override protected void onDestroy(){exit=true;ui.removeCallbacks(tick);super.onDestroy();if(done)terminate();}
    @Override protected void onResume(){super.onResume();active=true;immersive();}
    @Override protected void onPause(){active=false;buttons=hat=gas=brake=stickX=stickY=touch=tx=ty=0;super.onPause();}
    @Override public void surfaceCreated(SurfaceHolder h){target=h.getSurface();}
    @Override public void surfaceChanged(SurfaceHolder h,int f,int w,int v){target=h.getSurface();}
    @Override public void surfaceDestroyed(SurfaceHolder h){target=null;}
    @SuppressWarnings("deprecation")
    @Override public void onBackPressed(){menu();}
    String scaleLabel(){
        for(int i=0;i<SCALES.length;i++)if(SCALES[i]==scale)return SCALE_NAMES[i].substring(0,SCALE_NAMES[i].indexOf(' '));
        return "1×";
    }
    // The game stays paused while any menu dialog is open, including one opened from another.
    void show(AlertDialog.Builder b){
        paused=true; touch=tx=ty=buttons=hat=0; dialogs++;
        b.setOnDismissListener(d->{if(--dialogs==0){paused=false;immersive();}}).show();
    }
    void menu(){
        if(dialogs>0||exit||done)return;
        String[] items={"Resume","Resolution: "+scaleLabel(),"Screen filter: "+FILTERS[filter],
            pad.hidden?"Show controls":"Hide controls",showFps?"Hide FPS":"Show FPS","Quit game"};
        show(new AlertDialog.Builder(this).setTitle(Sets.titles[game]).setItems(items,(d,w)->{
            switch(w){
                case 1:resolution();break;
                case 2:show(new AlertDialog.Builder(this).setTitle("Screen filter")
                    .setSingleChoiceItems(FILTER_NAMES,filter,(x,i)->{filter=i;apply();x.dismiss();}));break;
                case 3:pad.hidden=!pad.hidden;pad.invalidate();break;
                case 4:showFps=!showFps;prefs.edit().putBoolean("fps",showFps).apply();
                    counter.setText("");counter.setVisibility(showFps?View.VISIBLE:View.GONE);
                    ui.removeCallbacks(tick);if(showFps)ui.post(tick);break;
                case 5:exit=true;status.setText("Closing…");status.setVisibility(View.VISIBLE);break;
            }
        }));
    }
    void resolution(){
        int current=0;
        for(int i=0;i<SCALES.length;i++)if(SCALES[i]==scale)current=i;
        TextView note=new TextView(this);
        note.setText("Sharper 3D, drawn by the CPU. Each step costs more speed; turn on Show FPS to check it stays near 59. The racing games need the most. Sizes taller than your screen smooth the edges instead of adding detail.");
        note.setPadding(64,24,64,0);
        show(new AlertDialog.Builder(this).setTitle("Internal resolution").setView(note)
            .setSingleChoiceItems(SCALE_NAMES,current,(x,i)->{scale=SCALES[i];apply();x.dismiss();}));
    }
    void apply(){
        prefs.edit().putInt("scale",scale).putInt("filter",filter).apply();
        if(running)options(scale,filter);
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e){
        int id;
        switch(e.getKeyCode()){
            case KeyEvent.KEYCODE_BUTTON_A:id=0;break;
            case KeyEvent.KEYCODE_BUTTON_B:id=8;break;
            case KeyEvent.KEYCODE_BUTTON_X:id=1;break;
            case KeyEvent.KEYCODE_BUTTON_Y:id=9;break;
            case KeyEvent.KEYCODE_BUTTON_L1:id=10;break;
            case KeyEvent.KEYCODE_BUTTON_R1:id=11;break;
            case KeyEvent.KEYCODE_BUTTON_L2:id=12;break;
            case KeyEvent.KEYCODE_BUTTON_R2:id=13;break;
            case KeyEvent.KEYCODE_BUTTON_THUMBL:id=14;break;
            case KeyEvent.KEYCODE_BUTTON_THUMBR:id=15;break;
            case KeyEvent.KEYCODE_BUTTON_SELECT:id=2;break;
            case KeyEvent.KEYCODE_BUTTON_START:id=3;break;
            case KeyEvent.KEYCODE_DPAD_UP:id=4;break;
            case KeyEvent.KEYCODE_DPAD_DOWN:id=5;break;
            case KeyEvent.KEYCODE_DPAD_LEFT:id=6;break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:id=7;break;
            default:return super.dispatchKeyEvent(e);
        }
        if(e.getAction()==KeyEvent.ACTION_DOWN) buttons|=1<<id;
        else buttons&=~(1<<id);
        return true;
    }
    static int axis(float v){return Math.round(Math.max(-1,Math.min(1,v))*32767);}
    static int directions(float x,float y){
        return (x<-.36?64:x>.36?128:0)|(y<-.36?16:y>.36?32:0);
    }
    @Override public boolean onGenericMotionEvent(MotionEvent e){
        if(!e.isFromSource(InputDevice.SOURCE_JOYSTICK))return super.onGenericMotionEvent(e);
        stickX=axis(e.getAxisValue(MotionEvent.AXIS_X));stickY=axis(e.getAxisValue(MotionEvent.AXIS_Y));
        hat=directions(e.getAxisValue(MotionEvent.AXIS_HAT_X),e.getAxisValue(MotionEvent.AXIS_HAT_Y));
        gas=axis(Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER),e.getAxisValue(MotionEvent.AXIS_GAS)));
        brake=axis(Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER),e.getAxisValue(MotionEvent.AXIS_BRAKE)));
        return true;
    }
    class Pad extends View {
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean hidden;
        float u,cx,cy;
        class Key {
            String title;float x,y,r;int id;
            Key(String t,float x,float y,float r,int id){title=t;this.x=x;this.y=y;this.r=r;this.id=id;}
        }
        List<Key> keys=new ArrayList<>();
        Pad(){super(Player.this);p.setTextAlign(Paint.Align.CENTER);p.setTypeface(Typeface.DEFAULT_BOLD);}
        @Override protected void onSizeChanged(int w,int h,int ow,int oh){
            keys.clear();u=Math.min(h/10f,w/15f);cx=u*2.55f;cy=h-u*2.65f;
            keys.add(new Key("Ⅱ",w-u,u,.68f,16));
            keys.add(new Key("COIN",u*1.25f,u,.84f,2));
            keys.add(new Key("START",u*3.2f,u,.84f,3));
            boolean drive=game==1||game==3;
            String[] names=drive?new String[]{"BRAKE","GAS","−","+","VIEW 1","VIEW 2"}:
                game==4?new String[]{"PUMP","FIRE","BOMB"}:new String[]{"A","B","C","D"};
            int[] ids=drive?new int[]{12,13,14,15,10,11}:game==4?new int[]{8,0,1}:new int[]{0,8,1,9};
            for(int i=0;i<ids.length;i++) keys.add(new Key(names[i],w-u*(3.45f-2*(i%2)),h-u*(1.35f+2*(i/2)),.9f,ids[i]));
        }
        void circle(float x,float y,float r,int color){p.setColor(color);canvas.drawCircle(x,y,r,p);}
        Canvas canvas;
        @Override protected void onDraw(Canvas c){
            canvas=c;
            if(!hidden){
                circle(cx,cy,2*u,0x66212a38);
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(2);
                circle(cx,cy,2*u,0x99ffffff);p.setStyle(Paint.Style.FILL);
                circle(cx+tx*u/32767,cy+ty*u/32767,.83f*u,0xb9bcfa59);
            }
            for(Key k:keys){
                if(hidden&&k.id!=16)continue;
                boolean down=(touch&(1<<k.id))!=0;
                circle(k.x,k.y,k.r*u,down?Library.green:0xa4212a38);
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(2);circle(k.x,k.y,k.r*u,0xaaffffff);
                p.setStyle(Paint.Style.FILL);p.setColor(down?Library.ink:Color.WHITE);
                p.setTextSize(u*(k.title.length()>1?.37f:.6f));
                c.drawText(k.title,k.x,k.y-(p.ascent()+p.descent())/2,p);
            }
            canvas=null;
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            int bits=0,a=0,b=0,action=e.getActionMasked();
            if(action!=MotionEvent.ACTION_CANCEL&&action!=MotionEvent.ACTION_UP)
            for(int i=0;i<e.getPointerCount();i++){
                if(action==MotionEvent.ACTION_POINTER_UP&&i==e.getActionIndex())continue;
                float x=e.getX(i),y=e.getY(i);
                if(!hidden&&x<cx+u*3&&y>cy-u*3){
                    float dx=(x-cx)/(1.35f*u),dy=(y-cy)/(1.35f*u);
                    a=axis(dx);b=axis(dy);bits|=directions(dx,dy);
                }
                for(Key k:keys)if((!hidden||k.id==16)&&Math.hypot(x-k.x,y-k.y)<k.r*u*1.1){
                    if(k.id==16){menu();return true;}
                    bits|=1<<k.id;
                }
            }
            tx=a;ty=b;touch=bits;invalidate();return true;
        }
    }
}
