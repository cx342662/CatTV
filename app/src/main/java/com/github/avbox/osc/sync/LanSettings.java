package com.github.avbox.osc.sync;

import android.os.SystemClock;
import java.net.URI;
import org.json.*;

/** One explicit share at a time. Never persist a peer subscription or activate it on receipt. */
public final class LanSettings {
    private static String queued="",received="";
    private static long expires,until;
    private static String validated(String raw){
        try{
            JSONObject obj=new JSONObject(raw);
            String url=obj.getString("url");
            URI uri=new URI(url);
            if(!"https".equals(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null||
                uri.getQuery()!=null||uri.getFragment()!=null||url.length()>512)return "";
            JSONArray sites=obj.getJSONArray("sites");
            if(sites.length()>5)return "";
            for(int i=0;i<sites.length();i++)
                if(!sites.getString(i).matches("[\\p{L}\\p{N}._ -]{0,80}"))return "";
            return new JSONObject().put("url",url).put("sites",sites).toString();
        }catch(Exception ignored){return "";}
    }
    public static String draft(String url,String[] keys){
        try{return validated(new JSONObject().put("url",url).put("sites",new JSONArray(java.util.Arrays.asList(keys))).toString());}
        catch(Exception e){return "";}
    }
    public static void share(String draft){
        synchronized(LanSettings.class){
        if(!LanAuto.linked()||validated(draft).isEmpty())return;
        queued=draft;expires=SystemClock.elapsedRealtime()+300000;
        }
        LanAuto.trigger();
    }
    static synchronized String outgoing(){return SystemClock.elapsedRealtime()<expires?queued:"";}
    static synchronized void accept(String sent,String value){
        if(sent.equals(queued))queued="";
        if(!value.isEmpty()&&value.length()<1600){
            received=validated(value);
            until=SystemClock.elapsedRealtime()+300000;
        }
    }
    public static synchronized String latest(){return SystemClock.elapsedRealtime()<until?received:"";}
    static synchronized void clear(){queued=received="";}
    public static String url(String draft){
        try{return new JSONObject(draft).getString("url");}catch(Exception ex){return "";}
    }
    public static String[] keys(String draft){
        try{
            JSONArray arr=new JSONObject(draft).getJSONArray("sites");
            String[] keys=new String[arr.length()];
            for(int i=0;i<keys.length;i++)keys[i]=arr.getString(i);
            return keys;
        }catch(Exception ex){return new String[0];}
    }
}
