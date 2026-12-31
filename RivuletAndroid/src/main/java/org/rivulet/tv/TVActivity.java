// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.rivulet.tv;

import android.app.*;
import android.graphics.*;
import android.os.*;
import android.text.InputType;
import android.util.LruCache;
import android.view.*;
import android.widget.*;
import androidx.media3.common.*;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.AspectRatioFrameLayout;
import org.json.JSONObject;
import java.util.*;
import java.util.concurrent.*;
import static org.rivulet.tv.Catalog.*;

public final class TVActivity extends Activity {
    private final ExecutorService data=Executors.newFixedThreadPool(3);
    private final ExecutorService pictures=Executors.newFixedThreadPool(3);
    private final ExecutorService reports=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ArrayDeque<Page> stack=new ArrayDeque<>();
    private final Set<String> pending=new HashSet<>(), missing=new HashSet<>();
    private final LruCache<String,Bitmap> art=new LruCache<String,Bitmap>(32*1024*1024) {
        @Override protected int sizeOf(String key,Bitmap image) { return image.getByteCount(); }
    };
    private Storage storage;
    private Server server;
    private FrameLayout root;
    private Screen screen;
    private Page page=new Page();
    private List<String> options=new ArrayList<>();
    private boolean drawer;
    private int choice;
    private volatile int generation;
    private String loading="";
    private ExoPlayer player;
    private PlayerView video;
    private Item playing;
    private String session;
    private boolean retried;

    static final class Page {
        String title="Αρχική", message="";
        int row=-1, column, button, slide;
        List<Row> rows=Collections.emptyList();
        Item detail;
        Item hero() { return detail!=null ? detail : rows.isEmpty() ? null : rows.get(0).items.get(slide); }
        Item selected() { return row<0 ? hero() : rows.get(row).items.get(column); }
        int slides() { return detail!=null || rows.isEmpty() ? 1 : Math.min(5,rows.get(0).items.size()); }
        List<String> buttons() {
            List<String> buttons=new ArrayList<>();
            Item item=hero();
            if(item==null) return buttons;
            buttons.add(item.folder() || item.kind.equals("server") ? "Άνοιγμα" : item.offset>0 ? "Συνέχεια" : "Αναπαραγωγή");
            if (!item.live() && !item.folder() && !item.kind.equals("server")) {
                if (detail==null) buttons.add("ⓘ");
                else if (item.offset>0) buttons.add("↺");
            }
            if (item.resource!=null && !item.resource.requiresTls) buttons.add("IP");
            if (slides()>1) buttons.add("›");
            return buttons;
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        storage=new Storage(this);
        try { server=storage.read(); }
        catch (Exception e) { server=new Server("","","",storage.device); toast("Χρειάζεται νέα σύνδεση."); }
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.BLACK));
        root=new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        screen=new Screen();
        root.addView(screen,new FrameLayout.LayoutParams(-1,-1)); setContentView(root);
        home();
    }
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
    }
    private void toast(String message) { Toast.makeText(this,message,Toast.LENGTH_LONG).show(); }
    private void draw() { if (player==null) screen.postInvalidateOnAnimation(); }
    private void menu() {
        choice=0; drawer=true; options.clear();
        if (!server.base.isEmpty()) { options.add("Αρχική"); options.add("Αναζήτηση"); }
        if (!server.tv.isEmpty()) options.add("Ζωντανή TV");
        options.add("Σύνδεση Plex"); options.add("Plex με διεύθυνση"); options.add("Λίστα M3U / HLS");
        if (!server.base.isEmpty() || !server.tv.isEmpty()) options.add("Αποσύνδεση");
        options.add("Πληροφορίες"); options.add("Έξοδος"); draw();
    }
    private void choose() {
        drawer=false;
        switch(options.get(choice)) {
            case "Αρχική": home(); break;
            case "Ζωντανή TV": load("Ζωντανή TV",server::channels,false); break;
            case "Σύνδεση Plex":
                generation++; loading="Αίτημα κωδικού Plex…";
                pin(generation,"",SystemClock.uptimeMillis()+240000); break;
            case "Αναζήτηση": form(0); break;
            case "Plex με διεύθυνση": form(1); break;
            case "Λίστα M3U / HLS": form(2); break;
            case "Αποσύνδεση":
                new AlertDialog.Builder(this).setTitle("Διαγραφή των αποθηκευμένων συνδέσεων;")
                    .setNegativeButton("Άκυρο",null).setPositiveButton("Αποσύνδεση",(d,i)->{
                        storage.clear(); server=new Server("","","",storage.device); clearArt(); home();
                    }).show(); break;
            case "Πληροφορίες":
                new AlertDialog.Builder(this).setTitle("Rivulet TV  0.1.2")
                    .setMessage("Δοκιμαστική έκδοση για Android TV\n\nRequired Notice: Copyright (C) 2025-2026 Bain Gurley\n\nPolyForm Noncommercial 1.0.0\nhttps://polyformproject.org/licenses/noncommercial/1.0.0")
                    .setPositiveButton("Κλείσιμο",null).show(); break;
            case "Έξοδος": finish(); break;
        }
        draw();
    }
    private void form(int mode) {
        LinearLayout form=new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL); form.setPadding(42,12,42,12);
        EditText first=new EditText(this), token=new EditText(this);
        first.setSingleLine(true); token.setSingleLine(true);
        first.setHint(mode==0 ? "Τίτλος" : mode==1 ? "http://server.local:32400" : "https://server/playlist.m3u");
        if (mode!=0) first.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        form.addView(first);
        if (mode==1) {
            first.setText(server.base); token.setHint("X-Plex-Token");
            token.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
            form.addView(token);
        }
        new AlertDialog.Builder(this).setTitle(mode==0?"Αναζήτηση":mode==1?"Plex Media Server":"Λίστα M3U / HLS").setView(form)
            .setNegativeButton("Άκυρο",null).setPositiveButton("Συνέχεια",(d,i)->{
                String value=first.getText().toString().trim();
                if (value.isEmpty()) return;
                if (mode==0) {
                    Item query=new Item(value,"page"); query.path="/search?query="+encode(value);
                    load(value,()->server.browse(query),false);
                } else if (!web(value) || (mode==1 && value.contains("?"))) toast("Έλεγξε τη διεύθυνση HTTP ή HTTPS.");
                else if (mode==1) connect(new Server(value.replaceAll("/+$",""),token.getText().toString().trim(),server.tv,storage.device),false);
                else connect(new Server(server.base,server.token,value,storage.device,server.lan),true);
            }).show();
    }
    private void pin(int serial,String id,long deadline) {
        Server client=server;
        data.execute(()->{
            try {
                JSONObject result=client.pin(id);
                String token=text(result,"authToken");
                if (!token.isEmpty()) {
                    List<Item> servers;
                    try { servers=client.servers(token); }
                    catch (Exception e) { fail(serial,"Το PIN εγκρίθηκε αλλά δεν φορτώθηκε η λίστα διακομιστών."); return; }
                    if (servers.isEmpty()) { fail(serial,"Το PIN εγκρίθηκε. Ο λογαριασμός δεν έδωσε διαθέσιμο Plex Media Server."); return; }
                    ui.post(()->{ if (generation==serial) show("Διάλεξε Plex",Collections.singletonList(new Row("Διακομιστές",servers)),false); });
                    return;
                }
                String code=result.getString("code"), key=result.getString("id");
                if (SystemClock.uptimeMillis()>deadline) throw new IllegalStateException();
                ui.post(()->{
                    if (serial!=generation) return;
                    loading="plex.tv/link     •     "+code; draw();
                    ui.postDelayed(()->{ if (serial==generation) pin(serial,key,deadline); },3000);
                });
            } catch (Exception e) { fail(serial,"Δεν έγινε σύνδεση με το Plex. Δοκίμασε ξανά ή βάλε τη διεύθυνση του server."); }
        });
    }
    private void fail(int serial,String message) {
        ui.post(()->{
            if (serial!=generation) return;
            loading=""; toast(message);
            if (page.hero()==null) menu(); else draw();
        });
    }
    private void connect(Server next,boolean live) {
        int serial=++generation;
        loading="Έλεγχος σύνδεσης…"; draw();
        data.execute(()->{
            try {
                List<Row> rows=live ? next.channels() : next.home();
                if (live && rows.isEmpty()) throw new IllegalArgumentException();
                connected(serial,next,rows,live);
            } catch (Exception e) { fail(serial,"Έλεγξε τη διεύθυνση και τα στοιχεία σύνδεσης."); }
        });
    }
    private void connected(int serial,Server next,List<Row> rows,boolean live) {
        ui.post(()->{
            if (serial!=generation) return;
            server=next; clearArt();
            try { storage.save(next); } catch (Exception e) { toast("Η σύνδεση ισχύει μόνο μέχρι την έξοδο."); }
            show(live?"Ζωντανή TV":"Αρχική",rows,true);
        });
    }
    private void openPlex(PlexDiscovery resource,String approvedLan) {
        int serial=++generation;
        Server current=server;
        loading="Σύνδεση με "+resource.name+"…"; draw();
        data.execute(()->{
            try {
                PlexDiscovery.Opened result=resource.open(current,approvedLan,()->serial==generation);
                connected(serial,result.server,result.rows,false);
            } catch (CancellationException ignored) {
                // Back was pressed or the user started another connection.
            } catch (Exception error) {
                ui.post(()->{
                    if (generation!=serial) return;
                    loading=""; draw();
                    String reason=error instanceof PlexDiscovery.Problem ? error.getMessage() : "Η σύνδεση δεν ολοκληρώθηκε.";
                    AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(resource.name)
                        .setMessage(reason+(resource.requiresTls?" Ο διακομιστής απαιτεί HTTPS.":""))
                        .setNegativeButton("Πίσω",null)
                        .setPositiveButton("Ξανά", (d,i)->openPlex(resource,null));
                    if (!resource.requiresTls)
                        dialog.setNeutralButton("Τοπική IP",(d,i)->localPlex(resource,approvedLan));
                    dialog.show();
                });
            }
        });
    }
    private void localPlex(PlexDiscovery resource,String previous) {
        if (resource.requiresTls) return;
        EditText field=new EditText(this);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        field.setHint("192.168.x.x:32400");
        field.setText(previous==null?resource.suggested():previous);
        field.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this).setTitle("Τοπική IP · "+resource.name)
            .setMessage("Έλεγξε τη διεύθυνση του Plex. Το HTTP μεταδίδει το token χωρίς κρυπτογράφηση. Συνδέσου μόνο στο έμπιστο τοπικό σου δίκτυο.")
            .setView(field).setNegativeButton("Άκυρο",null)
            .setPositiveButton("Σύνδεση HTTP",(d,i)->openPlex(resource,field.getText().toString())).show();
    }
    private void home() {
        if (server.base.isEmpty() && server.tv.isEmpty()) { page=new Page(); stack.clear(); menu(); }
        else load(server.base.isEmpty()?"Ζωντανή TV":"Αρχική",server::home,true);
    }
    private void load(String title,Callable<List<Row>> task,boolean clear) {
        int serial=++generation;
        loading="Φόρτωση…"; draw();
        data.execute(()->{
            try {
                List<Row> rows=task.call();
                ui.post(()->{ if (serial==generation) show(title,rows,clear); });
            } catch(Exception e) { fail(serial,"Δεν ήταν δυνατή η φόρτωση. Έλεγξε τον διακομιστή."); }
        });
    }
    private void show(String title,List<Row> rows,boolean clear) {
        loading=""; drawer=false;
        if (clear) stack.clear(); else if (page.hero()!=null) stack.push(page);
        page=new Page(); page.title=title; page.rows=rows;
        if (rows.isEmpty()) { page.message="Δεν βρέθηκαν τίτλοι."; if (stack.isEmpty()) menu(); }
        draw();
    }
    private void activate() {
        Item item=page.selected();
        if (item==null) { menu(); return; }
        String label=page.row>=0 ? "" : page.buttons().get(page.button);
        if (label.equals("›")) {
            page.slide=(page.slide+1)%page.slides(); page.button=page.buttons().size()-1;
        } else if (item.resource!=null) {
            if (label.equals("IP")) localPlex(item.resource,null);
            else openPlex(item.resource,null);
        }
        else if (item.folder()) load(item.title,()->server.browse(item),false);
        else if (!item.live() && (label.equals("ⓘ") || page.row>=0)) {
            List<Item> related=new ArrayList<>(page.rows.get(Math.max(0,page.row)).items);
            related.remove(item);
            stack.push(page); page=new Page(); page.detail=item; page.title="Πληροφορίες";
            if (!related.isEmpty()) page.rows=Collections.singletonList(new Row("Στην ίδια σειρά",related));
        } else startVideo(item,label.equals("↺") ? 0 : item.offset,false);
        draw();
    }
    @Override public void onBackPressed() {
        if (player!=null) { stopVideo(); return; }
        if (!loading.isEmpty()) { ++generation; loading=""; if (page.hero()==null) menu(); }
        else if (drawer) { if (page.hero()==null) finish(); else drawer=false; }
        else if (!stack.isEmpty()) page=stack.pop();
        else menu();
        draw();
    }
    @Override public boolean onKeyDown(int key,KeyEvent e) {
        if (key==KeyEvent.KEYCODE_BACK) return super.onKeyDown(key,e);
        boolean ok=key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER||key==KeyEvent.KEYCODE_NUMPAD_ENTER;
        int x=key==KeyEvent.KEYCODE_DPAD_LEFT ? -1 : key==KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
        int y=key==KeyEvent.KEYCODE_DPAD_UP ? -1 : key==KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
        if (player!=null) return super.onKeyDown(key,e);
        if (!ok && x==0 && y==0 && key!=KeyEvent.KEYCODE_MENU) return super.onKeyDown(key,e);
        if (!loading.isEmpty() || (ok && e.getRepeatCount()!=0)) return true;
        if (drawer) {
            if (ok) choose();
            else if (x==1 && page.hero()!=null) drawer=false;
            else choice=Math.max(0,Math.min(options.size()-1,choice+y));
        } else if (key==KeyEvent.KEYCODE_MENU || page.hero()==null) menu();
        else if (ok) activate();
        else if (y!=0) {
            page.row=Math.max(-1,Math.min(page.rows.size()-1,page.row+y));
            page.column=page.row<0 ? 0 : Math.min(page.column,page.rows.get(page.row).items.size()-1);
        } else if (x<0 && (page.row<0 ? page.button : page.column)==0) menu();
        else if (page.row<0) page.button=Math.max(0,Math.min(page.buttons().size()-1,page.button+x));
        else page.column=Math.max(0,Math.min(page.rows.get(page.row).items.size()-1,page.column+x));
        draw(); return true;
    }
    private final Runnable pulse=new Runnable() {
        public void run() {
            if (player!=null) {
                report(player.isPlaying()?"playing":"paused");
                ui.postDelayed(this,10000);
            }
        }
    };
    private void report(String state) {
        if (player==null || playing.live() || player.getPlaybackState()==Player.STATE_IDLE) return;
        Server owner=server; Item item=playing; String id=session;
        long pos=Math.max(0,player.getCurrentPosition());
        item.offset=player.getPlaybackState()==Player.STATE_ENDED?0:pos;
        reports.execute(()->owner.progress(item,id,pos,state));
    }
    private void startVideo(Item item,long offset,boolean fallback) {
        // The catalog must not participate in compositing, even between two decoders.
        if (screen.getParent()==root) root.removeView(screen);
        if (player!=null) releaseVideo();
        playing=item; retried=fallback;
        session=UUID.randomUUID().toString();
        video=new PlayerView(this);
        video.setBackgroundColor(Color.BLACK);
        video.setShutterBackgroundColor(Color.BLACK);
        video.setKeepContentOnPlayerReset(false);
        video.setUseArtwork(false);
        video.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        video.setControllerAutoShow(false);
        ExoPlayer.Builder builder=new ExoPlayer.Builder(this);
        if (!item.live() && !server.lan.isEmpty()) {
            OkHttpDataSource.Factory source=new OkHttpDataSource.Factory(server.http);
            builder.setMediaSourceFactory(new DefaultMediaSourceFactory(source));
        }
        player=builder.build();
        ExoPlayer current=player;
        video.setPlayer(player);
        video.setKeepScreenOn(true);
        video.setFocusable(true);
        root.addView(video,new FrameLayout.LayoutParams(-1,-1)); video.requestFocus();
        player.setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT,true);
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setPreferredTextLanguage("el").build());
        player.addListener(new Player.Listener(){
            @Override public void onPlayerError(PlaybackException error) {
                ui.post(()->{
                    if (current!=player) return;
                    if (!retried && !item.live() && !item.stream.isEmpty() && !item.kind.equals("track"))
                        startVideo(item,Math.max(offset,current.getCurrentPosition()),true);
                    else { stopVideo(); toast("Αποτυχία αναπαραγωγής. Έλεγξε τη ροή ή τη μετατροπή στον server."); }
                });
            }
            @Override public void onPlaybackStateChanged(int state) {
                if (state==Player.STATE_ENDED) ui.post(()->{ if (player==current) stopVideo(); });
                if (state==Player.STATE_READY && current==player) report("playing");
            }
        });
        player.setMediaItem(MediaItem.fromUri(server.stream(item,session,fallback)));
        if (!item.live() && offset>0) player.seekTo(offset);
        player.prepare(); player.play(); ui.postDelayed(pulse,10000);
    }
    private void releaseVideo() {
        ui.removeCallbacks(pulse);
        video.setPlayer(null); root.removeView(video); video=null;
        player.release(); player=null; playing=null;
    }
    private void stopVideo() {
        if (player==null) return;
        report("stopped");
        releaseVideo();
        if (screen.getParent()==null) root.addView(screen,new FrameLayout.LayoutParams(-1,-1));
        screen.requestFocus();
        draw();
    }
    @Override protected void onStop() { stopVideo(); super.onStop(); }
    @Override protected void onDestroy() {
        ++generation; stopVideo(); ui.removeCallbacksAndMessages(null);
        data.shutdownNow(); pictures.shutdownNow(); reports.shutdown();
        super.onDestroy();
    }
    private void clearArt() { screen.resetBackdrop(); art.evictAll(); pending.clear(); missing.clear(); }
    private Bitmap image(String url,boolean hero) {
        if (url.isEmpty()) return null;
        String key=(hero?"H":"T")+url;
        Bitmap cached=art.get(key);
        if (cached!=null || pending.contains(key) || missing.contains(key)) return cached;
        if (pending.size()>=12) return null;
        pending.add(key); Server owner=server;
        pictures.execute(()->{
            Bitmap result=null;
            try {
                byte[] bytes=owner.art(url,hero);
                BitmapFactory.Options opts=new BitmapFactory.Options();
                opts.inJustDecodeBounds=true; BitmapFactory.decodeByteArray(bytes,0,bytes.length,opts);
                int max=hero?1920:512; opts.inSampleSize=1;
                while (Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>max) opts.inSampleSize*=2;
                opts.inJustDecodeBounds=false;
                result=BitmapFactory.decodeByteArray(bytes,0,bytes.length,opts);
            } catch (Exception ignored) { }
            Bitmap value=result;
            ui.post(()->{
                if (owner!=server || isDestroyed()) return;
                pending.remove(key);
                if (value==null) missing.add(key); else art.put(key,value);
                draw();
            });
        });
        return null;
    }


    private final class Screen extends View {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        private final Bitmap logo=BitmapFactory.decodeResource(getResources(),R.drawable.tv_brand);
        private final Typeface regular=Typeface.create("sans-serif",Typeface.NORMAL);
        private final Typeface bold=Typeface.create("sans-serif-medium",Typeface.NORMAL);
        private final Path mask=new Path();
        private final RectF dest=new RectF();
        private final LinearGradient shadeLeft=new LinearGradient(0,0,925,0,0xaa000000,0x00000000,Shader.TileMode.CLAMP);
        private final LinearGradient shadeBottom=new LinearGradient(0,150,0,678,0x00000000,0xff000000,Shader.TileMode.CLAMP);
        private final LinearGradient curtain=new LinearGradient(341,0,590,0,0xff000000,0x00000000,Shader.TileMode.CLAMP);

        // These are positions, not queued transitions. Every new D-pad input uses the
        // position actually on screen. Only a moving screen requests another frame.
        private final Motion panel=new Motion(0), highlight=new Motion(0), shelf=new Motion(0),
            baseline=new Motion(0), focus=new Motion(0), pillX=new Motion(52), pillW=new Motion(218),
            entrance=new Motion(0), blend=new Motion(1), slideMark=new Motion(0), lift=new Motion(1);
        private final Motion[] motions={panel,highlight,shelf,baseline,focus,pillX,pillW,entrance,blend,slideMark,lift};
        private final android.util.SparseArray<Motion> offsets=new android.util.SparseArray<>();
        private Page lastPage;
        private int lastRow=-2, oldColumn=-1, lastColumn, lastDepth, lastSlide;
        private Bitmap scene, previous;
        private long frame;
        private boolean animate, moving;
        private int duration(int ms) { return animate ? ms : 0; }

        Screen(){
            super(TVActivity.this);
            setBackgroundColor(Color.BLACK);
            setFocusable(true);
        }
        void resetBackdrop() { scene=null; previous=null; }
        private void syncMotion() {
            frame=SystemClock.uptimeMillis();
            animate=Build.VERSION.SDK_INT<26 || android.animation.ValueAnimator.areAnimatorsEnabled();
            boolean fresh=lastPage!=page;
            boolean rowChange=fresh || lastRow!=page.row;
            boolean top=page.row<0;
            if (drawer && panel.value(frame)==0) highlight.snap(choice);
            panel.move(drawer?1:0,frame,duration(drawer?235:185));
            highlight.move(choice,frame,duration(145));
            float y=top?(page.detail==null?478:568):263;
            float target=Motion.shelfTop(page.row,page.detail!=null);
            if (fresh) {
                offsets.clear();
                shelf.snap(target); baseline.snap(y); slideMark.snap(page.slide);
                entrance.snap(stack.size()<lastDepth?-28:34);
                entrance.move(0,frame,duration(215));
            } else {
                if (lastSlide!=page.slide) {
                    entrance.snap(22); entrance.move(0,frame,duration(210));
                }
                shelf.move(target,frame,duration(250));
                baseline.move(y,frame,duration(245));
                slideMark.move(page.slide,frame,duration(205));
            }
            if (!top) {
                int count=page.rows.get(page.row).items.size();
                float end=Motion.firstColumn(page.column,count)*240f;
                Motion offset=offsets.get(page.row);
                if (offset==null) { offset=new Motion(end); offsets.put(page.row,offset); }
                offset.move(end,frame,duration(215));
                if (rowChange) {
                    oldColumn=-1;
                    focus.snap(page.column);
                    lift.snap(0);
                } else if (lastColumn!=page.column) {
                    oldColumn=lastColumn;
                    lift.snap(0);
                }
                lift.move(1,frame,duration(175));
                focus.move(page.column,frame,duration(155));
            }
            float x=page.button==0?52:52+218+15+(page.button-1)*63;
            float w=page.button==0?218:48;
            if (rowChange) { pillX.snap(x); pillW.snap(w); }
            else { pillX.move(x,frame,duration(155)); pillW.move(w,frame,duration(155)); }
            lastDepth=stack.size(); lastPage=page; lastRow=page.row;
            lastColumn=page.column; lastSlide=page.slide;
            moving=false;
        }
        private void rect(Canvas c,float x,float y,float w,float h,float r,int color) {
            p.setColor(color); c.drawRoundRect(x,y,x+w,y+h,r,r,p);
        }
        private void label(Canvas c,String s,float x,float y,float size,float width,int color,boolean heavy) {
            if (s==null || s.isEmpty()) return;
            p.setTypeface(heavy?bold:regular); p.setTextSize(size); p.setColor(color);
            if (s.indexOf('\n')>=0) s=s.replace('\n',' ');
            if (p.measureText(s)>width) s=s.substring(0,p.breakText(s,true,width-size,null))+"…";
            c.drawText(s,x,y,p);
        }
        private void bitmap(Canvas c,Bitmap b,float x,float y,float w,float h,float radius,boolean fit,int alpha) {
            if (b==null || alpha<=0) return;
            float sx=w/b.getWidth(), sy=h/b.getHeight();
            float scale=fit?Math.min(sx,sy):Math.max(sx,sy);
            float dw=b.getWidth()*scale,dh=b.getHeight()*scale;
            c.save();
            if (radius>0) {
                mask.rewind();
                mask.addRoundRect(x,y,x+w,y+h,radius,radius,Path.Direction.CW);
                c.clipPath(mask);
            } else c.clipRect(x,y,x+w,y+h);
            dest.set(x+(w-dw)/2,y+(h-dh)/2,x+(w+dw)/2,y+(h+dh)/2);
            p.setColor(Color.WHITE); p.setAlpha(alpha);
            c.drawBitmap(b,null,dest,p);
            p.setAlpha(255); c.restore();
        }
        private void gradient(Canvas c,Shader shader) {
            p.setColor(Color.WHITE); p.setShader(shader);
            c.drawRect(0,0,1280,720,p); p.setShader(null);
        }
        private void backdrop(Canvas c,Item item) {
            String path=item==null?"":item.art;
            Bitmap next=path.isEmpty()?logo:image(path,true);
            if (next==null && missing.contains("H"+path)) next=logo;
            // Keep the last loaded image until its replacement is decoded. Never
            // alternate between the logo and a poster during fast navigation.
            if (next!=null && next!=scene) {
                previous=scene;
                scene=next;
                blend.snap(previous==null?1:0);
                blend.move(1,frame,duration(240));
            }
            if (!blend.active(frame)) previous=null;
            if (previous!=null) paintScene(c,previous,255);
            if (scene!=null) paintScene(c,scene,Math.round(blend.value(frame)*255));
            gradient(c,shadeLeft); gradient(c,shadeBottom);
        }
        private void paintScene(Canvas c,Bitmap b,int alpha) {
            if (b==logo) {
                rect(c,0,0,1280,720,0,Color.argb(alpha,2,4,16));
                bitmap(c,logo,550,20,730,480,0,true,alpha);
            } else bitmap(c,b,0,0,1280,720,0,false,alpha);
        }
        private void controls(Canvas c,float y) {
            List<String> buttons=page.buttons();
            float left=pillX.value(frame),width=pillW.value(frame);
            float x=52;
            for (int i=0;i<buttons.size();i++) {
                float w=i==0?218:48;
                rect(c,x,y,w,48,24,0xff303238);
                x+=w+15;
            }
            if (!drawer) rect(c,left,y,width,48,24,Color.WHITE);
            x=52;
            for (int i=0;i<buttons.size();i++) {
                float w=i==0?218:48;
                String name=i==0?"▶   "+buttons.get(i):buttons.get(i);
                float textX=x+(i==0?22:14);
                label(c,name,textX,y+31,i==0?20:25,w-18,Color.WHITE,true);
                if (!drawer && x+w>=left && x<left+width) {
                    c.save(); mask.rewind(); mask.addRoundRect(left,y,left+width,y+48,24,24,Path.Direction.CW);
                    c.clipPath(mask);
                    label(c,name,textX,y+31,i==0?20:25,w-18,Color.BLACK,true);
                    c.restore();
                }
                x+=w+15;
            }
            if (page.slides()>1) {
                x=640-page.slides()*10;
                for (int i=0;i<page.slides();i++) rect(c,x+20*i,568,6,6,3,0xff67696e);
                rect(c,x+20*slideMark.value(frame)-5,568,16,6,3,Color.WHITE);
            }
        }
        private void rows(Canvas c) {
            float y=shelf.value(frame);
            float header=baseline.value(frame)+2;
            c.save(); c.clipRect(0,header,1280,720);
            int first=Math.max(0,(int)Math.floor((header-y)/213f));
            y+=213*first;
            for (int i=first;i<page.rows.size() && y<750;i++,y+=213) {
                Row row=page.rows.get(i);
                label(c,row.name,53,y,22,1160,0xffdedee2,true);
                Motion offset=offsets.get(i);
                float scroll=offset==null?0:offset.value(frame);
                if (offset!=null && offset.active(frame)) moving=true;
                int start=Math.max(0,(int)(scroll/240)-1);
                boolean selected=i==page.row && !drawer;
                float top=y+18;
                if (selected) {
                    float ringX=53+focus.value(frame)*240-scroll;
                    rect(c,ringX-9,top-9,234,140,17,Color.WHITE);
                    rect(c,ringX-5,top-5,226,132,13,Color.BLACK);
                }
                for (int k=start;k<row.items.size();k++) {
                    float x=53+k*240-scroll;
                    if (x>1290) break;
                    if (x+226<0) continue;
                    Item it=row.items.get(k);
                    boolean focused=selected && k==page.column;
                    float strength=focused?lift.value(frame):(selected && k==oldColumn?1-lift.value(frame):0);
                    float d=5*strength;
                    rect(c,x-d,top-d,216+2*d,122+2*d,13,0xff142e3b);
                    Bitmap card=image(it.live()||it.art.isEmpty()?it.thumb:it.art,false);
                    if (card!=null) bitmap(c,card,x-d,top-d,216+2*d,122+2*d,13,it.live()||card.getWidth()<card.getHeight(),255);
                    else label(c,it.title,x+13,top+67,19,190,Color.WHITE,true);
                    if (it.duration>0 && it.offset>0) {
                        rect(c,x+10,top+108,196,5,2,Color.BLACK);
                        rect(c,x+10,top+108,196*Math.min(1,it.offset/(float)it.duration),5,2,Color.WHITE);
                    }
                    label(c,it.title,x,top+154,16,218,focused?Color.WHITE:0xffbcbec3,focused);
                }
            }
            c.restore();
        }
        private void sidebar(Canvas c,float progress) {
            // Dim the poster only. The drawer itself is always opaque.
            rect(c,0,0,1280,720,0,Color.argb(Math.round(108*progress),0,0,0));
            c.save(); c.translate(-385*(1-progress),0);
            gradient(c,curtain);
            rect(c,0,0,372,720,0,Color.BLACK);
            bitmap(c,logo,42,42,75,54,10,true,255);
            label(c,"Rivulet",125,81,31,230,Color.WHITE,true);
            float markerY=122+highlight.value(frame)*58;
            rect(c,36,markerY,321,50,25,Color.WHITE);
            for (int i=0;i<options.size();i++) {
                float y=122+i*58;
                label(c,options.get(i),58,y+33,21,286,0xffededf0,true);
                if (y+50>markerY && y<markerY+50) {
                    c.save(); c.clipRect(36,markerY,357,markerY+50);
                    label(c,options.get(i),58,y+33,21,286,Color.BLACK,true);
                    c.restore();
                }
            }
            label(c,"↑ ↓   Επιλογή      OK   Άνοιγμα      ↩   Πίσω",47,670,15,300,0xffc7c7cb,false);
            c.restore();
        }
        @Override protected void onDraw(Canvas c) {
            c.drawColor(Color.BLACK);
            if (player!=null) return;
            syncMotion();
            float scale=Math.min(getWidth()/1280f,getHeight()/720f);
            c.save(); c.translate((getWidth()-1280*scale)/2,(getHeight()-720*scale)/2); c.scale(scale,scale);
            c.clipRect(0,0,1280,720);
            if (!loading.isEmpty()) {
                label(c,loading,147,360,47,1020,Color.WHITE,true);
                label(c,"Πίσω για ακύρωση",150,423,21,800,0xffcccccc,false);
                c.restore(); return;
            }
            Item item=page.selected();
            backdrop(c,item);
            if (page.detail==null && item!=null) {
                rect(c,35,34,214,44,22,Color.BLACK);
                label(c,"‹   ⌂   "+page.title,49,64,21,188,Color.WHITE,true);
            }
            if (item!=null) {
                c.save(); c.translate(entrance.value(frame),0);
                float y=baseline.value(frame);
                label(c,item.title,52,y-130,44,965,Color.WHITE,true);
                label(c,item.live()?"●  Ζωντανά     "+item.info:item.info,54,y-81,19,890,0xffefefef,true);
                label(c,item.summary,54,y-38,19,850,0xffe6e6e6,false);
                if (page.row<0) controls(c,y);
                rows(c); c.restore();
            } else if (drawer) {
                label(c,"Rivulet TV",757,482,51,418,Color.WHITE,true);
                label(c,"Plex    ·    Ζωντανή TV",777,530,21,400,0xffcdcdcd,false);
            } else label(c,page.message,52,478,26,1130,Color.WHITE,true);
            float shown=panel.value(frame);
            if (shown>0) sidebar(c,shown);
            c.restore();
            for (Motion m:motions) if (m.active(frame)) { moving=true; break; }
            if (moving) postInvalidateOnAnimation();
        }
    }
}
