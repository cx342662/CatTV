package tv.home;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.io.File;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

public final class AssLayer extends View {
    private static native boolean start(byte[] data,String font,boolean embedded);
    private static native void size(int w,int h,double scale);
    private static native int[] frame(int ms,int w,int h);
    private static native void close();
    private static native void font(byte[] data,int index);
    private static native boolean add(byte[] line,int age,int duration);
    public interface Clock { long position(); }
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    private static Object owner;
    private static byte[][] activeFonts;
    private static final android.os.Handler main=new android.os.Handler(android.os.Looper.getMainLooper());
    private static final Runnable idle=()->worker.execute(()->{
        if(owner==null && activeFonts!=null){close();activeFonts=null;}
    });
    private volatile Object token;
    private View fallback;
    private float alpha;
    private Clock clock;
    private Bitmap bitmap;
    private final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF dst=new RectF();
    private int w,h;
    private long previous=-1;
    private boolean busy;
    private float shift;
    private final boolean low;
    private boolean compatible;
    public void setCompatibility(boolean value){ compatible=value; }
    public AssLayer(Context context){
        super(context);setFocusable(false);
        android.app.ActivityManager am=(android.app.ActivityManager)context.getSystemService(Context.ACTIVITY_SERVICE);
        low=am!=null&&am.isLowRamDevice();
    }
    public void clear(){
        Object old=token;
        token=null;
        removeCallbacks(tick);
        if(fallback!=null)fallback.setAlpha(alpha);
        fallback=null;clock=null;bitmap=null;busy=false;previous=-1;
        invalidate();
        if(old!=null){
            worker.execute(()->{if(owner==old)owner=null;});
            main.removeCallbacks(idle);
            main.postDelayed(idle,5000);
        }
    }
    public void show(View base,Clock source,byte[] data,byte[][] chunks,int[] ages,int[] lengths,
                     float scale,float offset,boolean pink,byte[][] fonts){
        clear();
        if(android.os.Build.VERSION.SDK_INT<23||data==null||data.length==0||data.length>4194304)return;
        Object key=new Object();token=key;fallback=base;alpha=base.getAlpha();clock=source;shift=offset;
        paint.setColorFilter(pink?new PorterDuffColorFilter(0xffffb6c1,PorterDuff.Mode.MULTIPLY):null);
        worker.execute(()->{
            if(token!=key)return;
            try{
                System.loadLibrary("cattvass");
                if(activeFonts!=fonts){
                    close();
                    for(int i=0;i<fonts.length;i++)font(fonts[i],i);
                    activeFonts=fonts;
                }
                owner=key;
                String path="/system/fonts/NotoSansCJK-Regular.ttc";
                if(!new File(path).exists())path="/system/fonts/Roboto-Regular.ttf";
                if(!start(data,path,chunks!=null))return;
                if(chunks!=null)for(int i=0;i<chunks.length;i++)
                    if(!add(chunks[i],ages[i],lengths[i]))return;
                post(()->{if(token==key){fontScale=scale;w=h=0;tick.run();}});
            }catch(LinkageError|RuntimeException ignored){post(()->{if(token==key)clear();});}
        });
    }
    protected void onAttachedToWindow(){
        super.onAttachedToWindow();
        if(token!=null&&!busy){removeCallbacks(tick);post(tick);}
    }
    private float fontScale=1;
    private final Runnable tick=this::refresh;
    private void refresh(){
        Object key=token;
        if(key==null||busy||!isAttachedToWindow())return;
        if(getWindowVisibility()!=VISIBLE||!isShown()||getWidth()<2||getHeight()<2||fallback.getVisibility()!=VISIBLE){
            if(bitmap!=null){bitmap=null;invalidate();previous=-1;w=h=0;}
            fallback.setAlpha(alpha);
            postDelayed(tick,200);return;
        }
        boolean low=this.low||compatible;
        float ratio=Math.min(1f,Math.min((low?1280f:1920f)/getWidth(),(low?720f:1080f)/getHeight()));
        int width=(int)(getWidth()*ratio),height=(int)(getHeight()*ratio);
        int ms=(int)Math.min(Integer.MAX_VALUE,Math.max(0,clock.position()));
        boolean resize=w!=width||h!=height;
        if(!resize&&previous==ms){postDelayed(tick,80);return;}
        previous=ms;w=width;h=height;busy=true;
        worker.execute(()->{
            if(token!=key||owner!=key)return;
            try{
                if(resize)size(width,height,fontScale);
                int[] a=frame(ms,width,height);
                Bitmap image=a!=null&&a.length>4?Bitmap.createBitmap(a,4,a[2],a[2],a[3],Bitmap.Config.ARGB_8888):null;
                post(()->{
                    if(token!=key)return;
                    busy=false;
                    if(a!=null){
                        bitmap=image;
                        if(image!=null)dst.set(a[0]/ratio,a[1]/ratio-shift*getHeight(),
                            (a[0]+a[2])/ratio,(a[1]+a[3])/ratio-shift*getHeight());
                        fallback.setAlpha(image==null?alpha:0);
                        invalidate();
                    }
                    postDelayed(tick,low?66:40);
                });
            }catch(RuntimeException|LinkageError e){post(()->{if(token==key)clear();});}
        });
    }
    private float verticalOffset;
    public void setVerticalOffset(float offset) {
        if (verticalOffset == offset) return;
        verticalOffset = offset;
        invalidate();
    }
    @Override protected void onDraw(Canvas canvas) {
        if (bitmap == null) return;
        float top = Math.max(0f, Math.min(getHeight() - dst.height(), dst.top + verticalOffset * getHeight()));
        int saved = canvas.save();
        canvas.translate(0f, top - dst.top);
        canvas.drawBitmap(bitmap, null, dst, paint);
        canvas.restoreToCount(saved);
    }
    protected void onDetachedFromWindow(){clear();super.onDetachedFromWindow();}
}