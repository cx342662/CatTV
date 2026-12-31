package com.github.avbox.osc.sync;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import java.util.function.BooleanSupplier;
import org.json.*;

/** Deletion is only transmitted for a previously shared, unchanged favorite.
 * Missing subscriptions and rows omitted by portable export are never deletions. */
public final class LanMirror implements LanPair.Library {
    public interface Store extends LanPair.Library {
        Set<String> allFavoriteKeys() throws Exception;
        void removeFavorite(JSONObject original) throws Exception;
    }
    private final Store store;
    private final BooleanSupplier valid;
    private final SharedPreferences prefs;
    private final Map<String,JSONObject> mine=new HashMap<>();
    private JSONObject previous,removed,art;
    private Set<String> scope;
    private String sent;

    LanMirror(Context app,String peer,LanPair.Library library,BooleanSupplier valid){
        prefs=app.getSharedPreferences("lan-"+peer,0);
        this.store=(Store)library;
        this.valid=valid;
    }
    static void clear(Context app,String peer){app.getSharedPreferences("lan-"+peer,0).edit().clear().apply();}
    public Set<String> sources()throws Exception{return store.sources();}
    public JSONArray exportRows()throws Exception{return store.exportRows();}
    public JSONArray watchRows()throws Exception{return store.watchRows();}
    public int merge(JSONArray rows,JSONArray watch){throw new IllegalStateException();}
    public static String key(String url,String site,String id){
        return LanPair.source("https://"+new JSONArray().put(url).put(site).put(id));
    }
    private static String key(JSONObject row)throws Exception{
        JSONObject p=row.getJSONObject("payload");
        return key(p.getString("url"),p.getString("site"),p.getString("vodId"));
    }
    JSONObject prepare(Set<String> shared,JSONArray exact)throws Exception{
        scope=shared;
        previous=new JSONObject(prefs.getString("confirmed","{}"));
        removed=new JSONObject();
        for(int i=0;i<exact.length();i++){
            JSONObject row=exact.getJSONObject(i);
            if("favorites".equals(row.optString("recordType")))mine.put(key(row),row);
        }
        Set<String> all=store.allFavoriteKeys();
        for(Iterator<String> it=previous.keys();it.hasNext();){
            String id=it.next();
            JSONArray entry=previous.getJSONArray(id);
            if(scope.contains(entry.getString(0))&&!mine.containsKey(id)&&!all.contains(id))
                removed.put(id,entry.getLong(2));
        }
        art=LanArt.outgoing();sent=LanSettings.outgoing();
        return new JSONObject().put("removed",removed).put("art",art).put("config",sent);
    }
    int apply(JSONArray rows,JSONArray watch,JSONObject metadata)throws Exception{
        if(!valid.getAsBoolean())throw new java.io.IOException();
        JSONObject absent=metadata.getJSONObject("removed");
        JSONArray keep=new JSONArray();
        Set<String> present=new HashSet<>();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.getJSONObject(i);
            if("favorites".equals(row.optString("recordType"))){
                String id=key(row);
                long stamp=row.getLong("updatedAt");
                present.add(id);
                if(removed.has(id)&&stamp==removed.getLong(id))continue;
                JSONObject local=mine.get(id);
                if(local!=null)previous.put(id,new JSONArray().put(local.getJSONObject("payload").getString("url"))
                    .put(local.getLong("updatedAt")).put(stamp));
            }
            keep.put(row);
        }
        int count=store.merge(keep,watch);
        if(valid.getAsBoolean())LanSettings.accept(sent,metadata.optString("config"));
        if(valid.getAsBoolean())LanArt.received(metadata.optJSONObject("art"),art);
        for(Iterator<String> it=previous.keys();it.hasNext();){
            String id=it.next();
            JSONArray entry=previous.getJSONArray(id);
            if(!scope.contains(entry.getString(0))||present.contains(id))continue;
            JSONObject local=mine.get(id);
            if(local==null){if(removed.has(id))it.remove();continue;}
            if(absent.has(id)&&absent.getLong(id)==entry.getLong(1)&&entry.getLong(1)==local.getLong("updatedAt")){
                if(!valid.getAsBoolean())throw new java.io.IOException();
                store.removeFavorite(local);
                it.remove();
            }
        }
        if(valid.getAsBoolean())prefs.edit().putString("confirmed",previous.toString()).apply();
        return count;
    }
}
