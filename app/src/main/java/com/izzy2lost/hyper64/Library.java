// SPDX-License-Identifier: GPL-2.0-only
package com.izzy2lost.hyper64;

import android.app.*;
import android.os.*;
import android.content.*;
import android.content.res.AssetFileDescriptor;
import android.content.res.Configuration;
import android.database.Cursor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

public class Library extends Activity implements Carousel.Listener {
    static final int green=0xffbcfa59,muted=0xffabb7cb,ink=0xff10141c;
    // Artwork for Sets.ids[1..7], in the same order.
    static final int[] LOGOS={R.drawable.logo_roadedge,R.drawable.logo_sams64,R.drawable.logo_xrally,R.drawable.logo_bbust2,
        R.drawable.logo_sams64_2,R.drawable.logo_fatfurwa,R.drawable.logo_buriki};
    static final int[] POSTERS={R.drawable.poster_roadedge,R.drawable.poster_sams64,R.drawable.poster_xrally,R.drawable.poster_bbust2,
        R.drawable.poster_sams64_2,R.drawable.poster_fatfurwa,R.drawable.poster_buriki};

    Carousel carousel;
    TextView title,meta,status,bios,sound;
    Button play,picker,folder;
    boolean importing,resumed,mutedSound;
    int current;
    // The centred cabinet's preview video.
    TextureView video;
    MediaPlayer player;
    Surface surface;
    int videoIndex=-1;
    SharedPreferences prefs;

    int dp(int v){return Math.round(v*getResources().getDisplayMetrics().density);}
    GradientDrawable fill(int color){
        GradientDrawable bg=new GradientDrawable(); bg.setColor(color); bg.setCornerRadius(dp(12)); return bg;
    }
    TextView label(String t,int size,int color,boolean bold){
        TextView v=new TextView(this); v.setText(t); v.setTextSize(size); v.setTextColor(color);
        if(bold) v.setTypeface(Typeface.DEFAULT_BOLD); return v;
    }
    Button button(String text,boolean primary){
        Button b=new Button(this); b.setText(text); b.setAllCaps(false); b.setTypeface(Typeface.DEFAULT_BOLD);
        if(primary){b.setTextColor(ink);b.setBackground(fill(green));}
        else{b.setTextColor(green);GradientDrawable o=fill(0);o.setStroke(dp(2),green);b.setBackground(o);}
        return b;
    }
    static String kind(int set){return set==1||set==3?"Racing":set==4?"Shooter":"Fighting";}

    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        prefs=getSharedPreferences("library",MODE_PRIVATE);
        mutedSound=prefs.getBoolean("muted",false);
        current=Math.max(0,Math.min(LOGOS.length-1,prefs.getInt("current",0)));
        buildUi();
    }
    @Override public void onConfigurationChanged(Configuration c){
        super.onConfigurationChanged(c);
        stopVideo(); buildUi();
    }
    void buildUi(){
        boolean wide=getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
        FrameLayout root=new FrameLayout(this);
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xff1a2232,ink,0xff07090d}));
        root.setOnApplyWindowInsetsListener((v,insets)->{
            if(Build.VERSION.SDK_INT>=30){
                Insets i=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                v.setPadding(i.left,i.top,i.right,i.bottom);
            } else legacyPadding(v,insets);
            return insets;
        });

        LinearLayout header=new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20),dp(12),dp(12),0);
        header.addView(label("HYPER NEO GEO 64",13,green,true),new LinearLayout.LayoutParams(0,-2,1));
        sound=label("",13,muted,true); sound.setPadding(dp(12),dp(8),dp(12),dp(8));
        sound.setOnClickListener(v->{mutedSound=!mutedSound;prefs.edit().putBoolean("muted",mutedSound).apply();applyVolume();});
        header.addView(sound);

        carousel=new Carousel(this,this);
        for(int i=0;i<LOGOS.length;i++) carousel.add(new Cabinet(this,POSTERS[i],LOGOS[i]));

        LinearLayout info=new LinearLayout(this); info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(20),dp(4),dp(20),dp(16));
        title=label("",24,Color.WHITE,true); info.addView(title);
        LinearLayout line=new LinearLayout(this); line.setGravity(Gravity.CENTER_VERTICAL);
        meta=label("",13,muted,false); line.addView(meta,new LinearLayout.LayoutParams(0,-2,1));
        status=label("",11,green,true); line.addView(status);
        info.addView(line);
        play=button("",true); play.setTextSize(17);
        LinearLayout.LayoutParams plp=new LinearLayout.LayoutParams(-1,dp(52)); plp.topMargin=dp(12);
        info.addView(play,plp);
        LinearLayout imports=new LinearLayout(this);
        picker=button("＋ Import ZIPs",false);
        picker.setOnClickListener(v->{
            Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
            startActivityForResult(pick,1);
        });
        folder=button("＋ Import folder",false);
        folder.setOnClickListener(v->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),2));
        LinearLayout.LayoutParams half=new LinearLayout.LayoutParams(0,dp(46),1);
        imports.addView(picker,half);
        LinearLayout.LayoutParams half2=new LinearLayout.LayoutParams(0,dp(46),1); half2.leftMargin=dp(8);
        imports.addView(folder,half2);
        LinearLayout.LayoutParams ilp=new LinearLayout.LayoutParams(-1,-2); ilp.topMargin=dp(8);
        info.addView(imports,ilp);
        bios=label("",13,muted,false); bios.setPadding(0,dp(14),0,0);
        bios.setOnLongClickListener(v->{if(have(0))confirmRemove(0);return true;});
        info.addView(bios);
        TextView about=label("MAME 0.289   /   Controls & licenses  ↗",13,green,true);
        about.setPadding(0,dp(10),0,dp(4)); about.setOnClickListener(v->help()); info.addView(about);

        if(wide){
            LinearLayout row=new LinearLayout(this);
            LinearLayout left=new LinearLayout(this); left.setOrientation(LinearLayout.VERTICAL);
            left.addView(header);
            left.addView(carousel,new LinearLayout.LayoutParams(-1,0,1));
            row.addView(left,new LinearLayout.LayoutParams(0,-1,1.25f));
            ScrollView side=new ScrollView(this); side.setFillViewport(true);
            LinearLayout centre=new LinearLayout(this); centre.setGravity(Gravity.CENTER_VERTICAL); centre.setOrientation(LinearLayout.VERTICAL);
            centre.addView(info);
            side.addView(centre);
            row.addView(side,new LinearLayout.LayoutParams(0,-1,1));
            root.addView(row);
        } else {
            LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
            col.addView(header);
            LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(-1,0,1); clp.topMargin=dp(8);
            col.addView(carousel,clp);
            col.addView(info);
            root.addView(col);
        }
        setContentView(root);
        applyVolume();
        carousel.jumpTo(current);
        refresh();
    }

    // Carousel callbacks
    @Override public void onFocus(int index){current=index;prefs.edit().putInt("current",index).apply();refresh();}
    @Override public void onSettle(int index){onFocus(index);playVideo(index);}
    @Override public void onTap(int index){launch(index);}
    @Override public void onLongPress(int index){if(have(index+1))confirmRemove(index+1);}

    void refresh(){
        if(title==null)return;
        int set=current+1;
        boolean game=have(set),hasBios=have(0);
        title.setText(Sets.titles[set]);
        meta.setText(kind(set)+"   /   "+Sets.ids[set]+".zip");
        status.setText(!game?"MISSING ZIP":hasBios?"READY":"NEEDS BIOS");
        status.setTextColor(game&&hasBios?green:0xffffb454);
        play.setText(importing?"Checking archives…":game&&hasBios?"▶   Play":!game?"Import "+Sets.ids[set]+".zip":"Import hng64.zip (BIOS)");
        play.setOnClickListener(v->launch(current));
        play.setEnabled(!importing); picker.setEnabled(!importing); folder.setEnabled(!importing);
        bios.setText("System BIOS   hng64.zip   /   "+(hasBios?"installed":"missing"));
        bios.setTextColor(hasBios?muted:0xffffb454);
        sound.setText(mutedSound?"🔇  Muted":"🔊  Sound");
    }
    void launch(int index){
        if(importing)return;
        if(have(index+1)&&have(0))startActivity(new Intent(this,Player.class).putExtra("set",index+1));
        else picker.performClick();
    }
    void confirmRemove(int set){
        if(importing)return;
        new AlertDialog.Builder(this).setMessage("Remove the app’s copy of "+Sets.ids[set]+".zip?")
            .setPositiveButton("Remove",(d,w)->{if(!importing){deleteFile(Sets.ids[set]+".zip");refresh();}})
            .setNegativeButton("Cancel",null).show();
    }

    // Preview video: one MediaPlayer, shown on the centred cabinet only.
    void playVideo(int index){
        if(!resumed||carousel==null||(index==videoIndex&&video!=null))return;
        stopVideo();
        videoIndex=index;
        TextureView v=new TextureView(this); v.setAlpha(0f); video=v;
        v.setSurfaceTextureListener(new TextureView.SurfaceTextureListener(){
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st,int w,int h){if(video==v)startPlayer(v,st,index);}
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st,int w,int h){}
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st){if(video==v)releasePlayer();return true;}
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st){}
        });
        carousel.get(index).attachVideo(v);
    }
    void startPlayer(TextureView v,SurfaceTexture st,int index){
        releasePlayer();
        try(AssetFileDescriptor afd=getAssets().openFd("previews/"+Sets.ids[index+1]+".mp4")){
            MediaPlayer mp=new MediaPlayer(); player=mp;
            mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build());
            mp.setDataSource(afd.getFileDescriptor(),afd.getStartOffset(),afd.getLength());
            surface=new Surface(st); mp.setSurface(surface);
            mp.setLooping(true);
            mp.setOnPreparedListener(m->{if(player==m){applyVolume();m.start();}});
            mp.setOnInfoListener((m,what,extra)->{
                if(what==MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START)v.animate().alpha(1f).setDuration(300).start();
                return false;
            });
            mp.setOnErrorListener((m,what,extra)->{if(player==m)releasePlayer();return true;});
            mp.prepareAsync();
        }catch(IOException|RuntimeException e){releasePlayer();}
    }
    void applyVolume(){
        float vol=mutedSound?0f:1f;
        if(player!=null)try{player.setVolume(vol,vol);}catch(IllegalStateException ignored){}
        if(sound!=null)sound.setText(mutedSound?"🔇  Muted":"🔊  Sound");
    }
    void releasePlayer(){
        if(player!=null){player.release();player=null;}
        if(surface!=null){surface.release();surface=null;}
    }
    void stopVideo(){
        releasePlayer();
        if(video!=null){
            TextureView v=video; video=null;
            if(v.getParent() instanceof ViewGroup)((ViewGroup)v.getParent()).removeView(v);
        }
        videoIndex=-1;
    }
    @Override protected void onResume(){super.onResume();resumed=true;refresh();if(carousel!=null)playVideo(carousel.index());}
    @Override protected void onPause(){resumed=false;stopVideo();super.onPause();}

    @Override public boolean dispatchKeyEvent(KeyEvent e){
        int code=e.getKeyCode();
        boolean down=e.getAction()==KeyEvent.ACTION_DOWN;
        switch(code){
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT:
                // Let the D-pad move between the two import buttons; elsewhere it turns the carousel.
                View f=getCurrentFocus();
                if(f==picker||f==folder)return super.dispatchKeyEvent(e);
                if(down)carousel.step(code==KeyEvent.KEYCODE_DPAD_LEFT?-1:1); return true;
            case KeyEvent.KEYCODE_BUTTON_L1: case KeyEvent.KEYCODE_BUTTON_R1:
                if(down)carousel.step(code==KeyEvent.KEYCODE_BUTTON_L1?-1:1); return true;
            case KeyEvent.KEYCODE_BUTTON_A: case KeyEvent.KEYCODE_BUTTON_START:
                if(down&&e.getRepeatCount()==0)launch(current); return true;
            default: return super.dispatchKeyEvent(e);
        }
    }
    @SuppressWarnings("deprecation")
    static void legacyPadding(View v,WindowInsets insets){
        v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                     insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
    }
    boolean have(int i){return getFileStreamPath(Sets.ids[i]+".zip").isFile();}
    void help(){
        StringBuilder text=new StringBuilder("Swipe or use the D-pad / bumpers to pick a cabinet, then tap it or press A to play. Coin adds credit. Start begins play. Use the stick and buttons or a gamepad. Tap Pause or press Back for the menu. Long-press a cabinet to remove its ZIP.\n\nGraphics and audio are imperfect. Racing LAN is unavailable.\n\nHyper 64 is an unofficial GPLv2 frontend. MAME libretro source and build instructions\nhttps://github.com/libretro/mame/tree/cc989eb6a2682f4f49ed968cfe24176714c933bf\n");
        for(String f:new String[]{"MAME.txt","GPL-2.txt"})try(BufferedReader r=new BufferedReader(new InputStreamReader(getAssets().open(f)))){
            for(String l;(l=r.readLine())!=null;)text.append('\n').append(l);
        }catch(IOException ignored){}
        new AlertDialog.Builder(this).setMessage(text).setPositiveButton("Close",null).show();
    }
    String name(Uri uri)throws IOException{
        try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(c!=null&&c.moveToFirst())return c.getString(0);
        }
        throw new IOException("Cannot read filename");
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK||data==null||importing)return;
        if(request==1){
            List<Uri> files=new ArrayList<>();
            ClipData clip=data.getClipData();
            if(clip!=null)for(int i=0;i<clip.getItemCount();i++)files.add(clip.getItemAt(i).getUri());
            else if(data.getData()!=null)files.add(data.getData());
            startImport(()->{
                Map<String,Uri> found=new LinkedHashMap<>();
                for(Uri uri:files){
                    try{found.put(name(uri),uri);}
                    catch(IOException e){found.put(uri.getLastPathSegment()+"  —  "+e.getMessage(),null);}
                }
                return found;
            });
        } else if(request==2&&data.getData()!=null){
            Uri tree=data.getData();
            startImport(()->{
                Map<String,Uri> found=new LinkedHashMap<>();
                scan(tree,DocumentsContract.getTreeDocumentId(tree),found,0);
                return found;
            });
        }
    }
    interface Finder{Map<String,Uri> find()throws Exception;}
    // Collects the known set ZIPs in a picked folder and up to three levels of subfolders.
    void scan(Uri tree,String parent,Map<String,Uri> found,int depth){
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,parent);
        String[] cols={DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE};
        List<String> dirs=new ArrayList<>();
        try(Cursor c=getContentResolver().query(children,cols,null,null,null)){
            while(c!=null&&c.moveToNext()){
                String id=c.getString(0),name=c.getString(1),mime=c.getString(2);
                if(DocumentsContract.Document.MIME_TYPE_DIR.equals(mime))dirs.add(id);
                else if(name!=null&&Sets.index(name)>=0&&!found.containsKey(Sets.ids[Sets.index(name)]+".zip"))
                    found.put(Sets.ids[Sets.index(name)]+".zip",DocumentsContract.buildDocumentUriUsingTree(tree,id));
            }
        }catch(RuntimeException ignored){}
        if(depth<3)for(String d:dirs)scan(tree,d,found,depth+1);
    }
    void startImport(Finder finder){
        importing=true;
        refresh();
        new Thread(()->{
            StringBuilder report=new StringBuilder();
            try{
                Map<String,Uri> files=finder.find();
                if(files.isEmpty())report.append("No Hyper Neo Geo 64 ZIPs were found. Expected names: hng64.zip, roadedge.zip, sams64.zip, xrally.zip, bbust2.zip, sams64_2.zip, fatfurwa.zip, buriki.zip.");
                for(Map.Entry<String,Uri> f:files.entrySet()){
                    report.append(f.getKey());
                    if(f.getValue()==null){report.append("\n");continue;}
                    report.append("  —  ");
                    try(InputStream src=getContentResolver().openInputStream(f.getValue());InputStream table=getAssets().open("sets.txt")){
                        report.append(Sets.install(getFilesDir(),f.getKey(),src,table)).append("\n");
                    }catch(Exception e){report.append(e.getMessage()).append("\n");}
                }
            }catch(Exception e){report.append(e.getMessage());}
            runOnUiThread(()->{
                if(isFinishing()||isDestroyed())return;
                importing=false; refresh();
                new AlertDialog.Builder(this).setTitle("Import results").setMessage(report).setPositiveButton("OK",null).show();
            });
        }).start();
    }
}
