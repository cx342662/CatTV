package com.github.avbox.osc.sync;

import android.graphics.*;
import android.util.Base64;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** Public TMDB thumbnails only. A peer thumbnail is a placeholder, never a replacement for the original. */
public final class LanArt {
    private static final Map<String,Bitmap> local=new LinkedHashMap<>(),remote=new LinkedHashMap<>();
    private static final Set<String> sent=new HashSet<>();
    private static final ExecutorService worker=new ThreadPoolExecutor(0,1,15,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(12),new ThreadPoolExecutor.DiscardOldestPolicy());
    private static int epoch;
    private static String key(String path){
        if(path==null||!path.matches("/[A-Za-z0-9_-]{5,100}[.](jpg|png|webp)"))return "";
        return LanPair.source("https://image.tmdb.org/t/p/w185"+path).substring(8,40);
    }
    private static void put(Map<String,Bitmap> map,String k,Bitmap bmp){
        map.put(k,bmp);
        if(map.size()>24){String old=map.keySet().iterator().next();map.remove(old);if(map==local)sent.remove(old);}
    }
    public static synchronized Bitmap preview(String path){return remote.get(key(path));}
    public static synchronized void offer(String path,Bitmap b){
        if(!LanAuto.linked()||b==null||b.isRecycled()||b.getWidth()<48||b.getHeight()<48)return;
        String k=key(path);
        if(k.isEmpty()||local.containsKey(k))return;
        int generation=epoch;
        int w=b.getWidth(),h=b.getHeight();
        float ratio=Math.min(1f,180f/Math.max(w,h));
        Bitmap copy;
        try{
            copy=Bitmap.createBitmap(Math.max(1,Math.round(w*ratio)),Math.max(1,Math.round(h*ratio)),Bitmap.Config.ARGB_8888);
            new Canvas(copy).drawBitmap(b,null,new Rect(0,0,copy.getWidth(),copy.getHeight()),new Paint(Paint.FILTER_BITMAP_FLAG));
        }catch(RuntimeException unsupported){return;}
        if(generation==epoch)put(local,k,copy);
    }
    static synchronized void clear(){epoch++;local.clear();remote.clear();sent.clear();}
    static JSONObject outgoing()throws Exception{
        Map<String,Bitmap> pending=new LinkedHashMap<>();
        synchronized(LanArt.class){
            for(String id:local.keySet())if(!sent.contains(id)&&pending.size()<6)pending.put(id,local.get(id));
        }
        JSONObject result=new JSONObject();
        for(Map.Entry<String,Bitmap> e:pending.entrySet()){
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            if(e.getValue().compress(Bitmap.CompressFormat.JPEG,76,bytes)&&bytes.size()<32768)
                result.put(e.getKey(),Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP));
        }
        return result;
    }
    static void received(JSONObject data,JSONObject delivered){
        if(data==null||data.length()>6)return;
        int generation;
        synchronized(LanArt.class){
            generation=epoch;
            if(delivered!=null)for(Iterator<String> it=delivered.keys();it.hasNext();){
                String k=it.next();if(local.containsKey(k))sent.add(k);
            }
        }
        for(Iterator<String> it=data.keys();it.hasNext();){
            String k=it.next(),s=data.optString(k);
            if(!k.matches("[0-9a-f]{32}")||s.length()>45000)continue;
            worker.execute(()->{
                try{
                    byte[] bytes=Base64.decode(s,Base64.NO_WRAP);
                    BitmapFactory.Options opt=new BitmapFactory.Options();
                    opt.inJustDecodeBounds=true;
                    BitmapFactory.decodeByteArray(bytes,0,bytes.length,opt);
                    if(!"image/jpeg".equals(opt.outMimeType)||opt.outWidth>180||opt.outHeight>180)return;
                    Bitmap b=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
                    synchronized(LanArt.class){if(b!=null&&generation==epoch)put(remote,k,b);}
                }catch(RuntimeException ignored){}
            });
        }
    }
}
