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
import androidx.media3.ui.PlayerView;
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
    private int choice, generation;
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
            if (slides()>1) buttons.add("›");
            return buttons;
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        storage=new Storage(this);
        try { server=storage.read(); }
        catch (Exception e) { server=new Server("","","",storage.device); toast("Χρειάζεται νέα σύνδεση."); }
        root=new FrameLayout(this);
        screen=new Screen();
        root.addView(screen); setContentView(root);
        home();
    }
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
    }
    private void toast(String message) { Toast.makeText(this,message,Toast.LENGTH_LONG).show(); }
    private void draw() { screen.invalidate(); }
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
                new AlertDialog.Builder(this).setTitle("Rivulet TV  0.1")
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
                else connect(new Server(server.base,server.token,value,storage.device),true);
            }).show();
    }
    private void pin(int serial,String id,long deadline) {
        Server client=server;
        data.execute(()->{
            try {
                JSONObject result=client.pin(id);
                String token=text(result,"authToken");
                String code=result.getString("code"), key=result.getString("id");
                if (!token.isEmpty()) {
                    List<Item> servers=client.servers(token);
                    if (servers.isEmpty()) throw new IllegalStateException();
                    ui.post(()->{ if (generation==serial) show("Διάλεξε Plex",Collections.singletonList(new Row("Διακομιστές",servers)),false); });
                    return;
                }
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
                ui.post(()->{
                    if (serial!=generation) return;
                    server=next; clearArt();
                    try { storage.save(next); } catch (Exception e) { toast("Η σύνδεση ισχύει μόνο μέχρι την έξοδο."); }
                    show(live?"Ζωντανή TV":"Αρχική",rows,true);
                });
            } catch (Exception e) { fail(serial,"Έλεγξε τη διεύθυνση και τα στοιχεία σύνδεσης."); }
        });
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
        } else if (item.kind.equals("server")) connect(new Server(item.path,item.id,server.tv,storage.device),false);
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
        if (player!=null) releaseVideo();
        playing=item; retried=fallback;
        session=UUID.randomUUID().toString();
        video=new PlayerView(this);
        player=new ExoPlayer.Builder(this).build();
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
        report("stopped"); releaseVideo(); draw();
    }
    @Override protected void onStop() { stopVideo(); super.onStop(); }
    @Override protected void onDestroy() {
        ++generation; stopVideo(); ui.removeCallbacksAndMessages(null);
        data.shutdownNow(); pictures.shutdownNow(); reports.shutdown();
        super.onDestroy();
    }
    private void clearArt() { art.evictAll(); pending.clear(); missing.clear(); }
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
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        final Bitmap logo=BitmapFactory.decodeResource(getResources(),R.drawable.tv_brand);
        final Typeface regular=Typeface.create("sans-serif",Typeface.NORMAL);
        final Typeface bold=Typeface.create("sans-serif-medium",Typeface.NORMAL);
        Screen(){super(TVActivity.this);}
        void rect(Canvas c,float x,float y,float w,float h,float radius,int color) {
            p.setColor(color); c.drawRoundRect(x,y,x+w,y+h,radius,radius,p);
        }
        void label(Canvas c,String s,float x,float y,float size,float width,int color,boolean heavy) {
            if (s==null || s.isEmpty()) return;
            p.setTypeface(heavy?bold:regular); p.setTextSize(size); p.setColor(color);
            s=s.replace('\n',' ');
            if (p.measureText(s)>width) s=s.substring(0,p.breakText(s,true,width-size,null))+"…";
            c.drawText(s,x,y,p);
        }
        void bitmap(Canvas c,Bitmap b,float x,float y,float w,float h,float radius,boolean fit) {
            if (b==null) return;
            float scale=fit?Math.min(w/b.getWidth(),h/b.getHeight()):Math.max(w/b.getWidth(),h/b.getHeight());
            float dw=b.getWidth()*scale,dh=b.getHeight()*scale;
            Path clip=new Path();
            clip.addRoundRect(x,y,x+w,y+h,radius,radius,Path.Direction.CW);
            c.save(); c.clipPath(clip);
            p.setColor(Color.WHITE);
            c.drawBitmap(b,null,new RectF(x+(w-dw)/2,y+(h-dh)/2,x+(w+dw)/2,y+(h+dh)/2),p);
            c.restore();
        }
        void fade(Canvas c,float x,float y,float right,float bottom,int from,int to) {
            p.setShader(new LinearGradient(x,y,right,bottom,from,to,Shader.TileMode.CLAMP));
            p.setAlpha(255); c.drawRect(0,0,1280,720,p); p.setShader(null);
        }
        void controls(Canvas c,float y) {
            float x=52;
            List<String> buttons=page.buttons();
            for (int i=0;i<buttons.size();i++) {
                boolean focus=page.button==i && !drawer;
                float w=i==0?218:48;
                rect(c,x,y,w,48,24,focus?Color.WHITE:0x55ffffff);
                label(c,i==0?"▶   "+buttons.get(i):buttons.get(i),x+(i==0?22:14),y+31,i==0?20:25,w-18,focus?Color.BLACK:Color.WHITE,true);
                x+=w+15;
            }
            if (page.slides()>1) {
                x=640-page.slides()*7-6;
                for (int i=0;i<page.slides();i++) {
                    boolean active=i==page.slide;
                    rect(c,x,568,active?19:6,6,3,active?Color.WHITE:0x66ffffff);
                    x+=active?27:14;
                }
            }
        }
        void rows(Canvas c,float y) {
            for (int i=Math.max(0,page.row);i<page.rows.size() && y<720;i++,y+=213) {
                Row row=page.rows.get(i);
                label(c,row.name,53,y,22,1160,0xddffffff,true);
                int start=i==page.row?Math.max(0,page.column-3):0;
                for (int k=start;k<Math.min(start+6,row.items.size());k++) {
                    Item it=row.items.get(k);
                    boolean focus=page.row==i && k==page.column && !drawer;
                    float x=53+(k-start)*240, top=y+18,d=focus?5:0;
                    if (focus) rect(c,x-9,top-9,234,140,17,Color.WHITE);
                    rect(c,x-d,top-d,216+2*d,122+2*d,13,0xff142e3b);
                    Bitmap card=image(it.live()||it.art.isEmpty()?it.thumb:it.art,false);
                    if (card!=null) bitmap(c,card,x-d,top-d,216+2*d,122+2*d,13,it.live()||card.getWidth()<card.getHeight());
                    else label(c,it.title,x+13,top+67,19,190,Color.WHITE,true);
                    if (it.duration>0 && it.offset>0) {
                        rect(c,x+10,top+108,196,5,2,0x99000000);
                        rect(c,x+10,top+108,196*Math.min(1,it.offset/(float)it.duration),5,2,Color.WHITE);
                    }
                    label(c,it.title,x,top+154,16,218,focus?Color.WHITE:0xbbffffff,focus);
                }
            }
        }
        void sidebar(Canvas c) {
            rect(c,0,0,1280,720,0,0x66000000);
            fade(c,100,0,645,0,0xff05080e,0x0005080e);
            rect(c,22,20,350,680,27,0xeb090e14);
            bitmap(c,logo,47,45,63,49,0,true);
            label(c,"Rivulet",123,81,31,230,Color.WHITE,true);
            for (int i=0;i<options.size();i++) {
                float y=122+i*58;
                if (choice==i) rect(c,36,y,321,50,25,Color.WHITE);
                label(c,options.get(i),58,y+33,21,286,choice==i?Color.BLACK:0xeeffffff,true);
            }
            label(c,"↑ ↓   Επιλογή      OK   Άνοιγμα      ↩   Πίσω",47,670,15,300,0xbfffffff,false);
        }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            c.drawColor(0xff06141f);
            float scale=Math.min(getWidth()/1280f,getHeight()/720f);
            c.save(); c.translate((getWidth()-1280*scale)/2,(getHeight()-720*scale)/2); c.scale(scale,scale);
            Item item=page.selected();
            Bitmap backdrop=item==null?null:image(item.art,true);
            if (backdrop!=null) bitmap(c,backdrop,0,0,1280,720,0,false);
            else {
                fade(c,210,720,1100,0,0xff070d17,0xff135667);
                bitmap(c,logo,667,93,460,340,0,true);
            }
            fade(c,0,0,930,0,0x99000000,0x00000000);
            fade(c,0,182,0,720,0x00000000,0xff000000);
            if (page.detail==null && item!=null) {
                rect(c,35,34,214,44,22,0x77000000);
                label(c,"‹   ⌂   "+page.title,49,64,21,188,Color.WHITE,true);
            }
            if (item!=null) {
                boolean top=page.row<0;
                float y=top?(page.detail==null?478:568):263;
                label(c,item.title,52,y-130,44,965,Color.WHITE,true);
                label(c,item.live()?"●  Ζωντανά     "+item.info:item.info,54,y-81,19,890,0xebffffff,true);
                label(c,item.summary,54,y-38,19,850,0xe6ffffff,false);
                if (top) controls(c,y);
                rows(c,top?(page.detail==null?634:661):y+38);
            } else if (drawer) {
                label(c,"Rivulet TV",757,482,51,418,Color.WHITE,true);
                label(c,"Plex    ·    Ζωντανή TV",777,530,21,400,0xbfffffff,false);
            } else label(c,page.message,52,478,26,1130,Color.WHITE,true);
            if (drawer) sidebar(c);
            if (!loading.isEmpty()) {
                rect(c,0,0,1280,720,0,0xbb05090c);
                label(c,loading,147,360,47,1020,Color.WHITE,true);
                label(c,"Πίσω για ακύρωση",150,423,21,800,0xcfffffff,false);
            }
            c.restore();
        }
    }
}
