package com.github.avbox.osc.sync;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class RemoteWatch {
    private static final int MAX = 1000;
    private static final long MAX_MS = 31536000000L;
    private static final Pattern NUMBER = Pattern.compile("(?i)(?:第([0-9]{1,5})[集期话話]|(?:ep?|集)?([0-9]{1,5}))");
    private static final Pattern FEATURE = Pattern.compile("(?i)(正片|影片|[电電]影|全片|完整版|4k|hd|bd|蓝光|1080p|720p)");
    private static final Pattern PRIVATE = Pattern.compile("(?i)[\\x00-\\x1f]|://|authorization|cookie|token=|password=|api[_-]?key=|[?&]sign=");

    public static final class Item {
        public final String title, episode;
        public final long positionMs, durationMs, updatedAt;
        public final boolean favorite;

        public Item(String title, String episode, long positionMs, long durationMs, long updatedAt, boolean favorite) {
            this.title = title;
            this.episode = episode;
            this.positionMs = positionMs;
            this.durationMs = durationMs;
            this.updatedAt = updatedAt;
            this.favorite = favorite;
        }

        public JSONObject json() {
            try {
                return new JSONObject().put("title", title).put("episode", episode).put("positionMs", positionMs)
                    .put("durationMs", durationMs).put("updatedAt", updatedAt).put("favorite", favorite);
            } catch (Exception e) { throw new IllegalArgumentException(e); }
        }
    }

    private static String normalized(String text) {
        return text == null ? "" : text.replaceAll("[\\s　]+", "").toLowerCase(Locale.ROOT);
    }

    private static String label(String raw) {
        String text = normalized(raw);
        Matcher match = NUMBER.matcher(text);
        if (match.matches()) return "ep:" + Integer.parseInt(match.group(1) == null ? match.group(2) : match.group(1));
        if (FEATURE.matcher(text).matches()) return "feature";
        return text.isEmpty() ? "" : "label:" + text;
    }

    public static boolean matches(Item item, String title, String episode, long durationMs) {
        return item != null && item.positionMs > 0 && !item.episode.trim().isEmpty()
            && normalized(item.title).equals(normalized(title)) && label(item.episode).equals(label(episode))
            && (durationMs <= 0 || (durationMs > item.positionMs &&
                (item.durationMs <= 0 || Math.abs(durationMs - item.durationMs) <= item.durationMs / 20)));
    }

    private static List<Item> parse(JSONArray raw) {
        if (raw.length() > 3 * MAX) throw new IllegalArgumentException();
        Map<String, Item> map = new LinkedHashMap<>();
        for (int i = 0; i < raw.length(); i++) {
            JSONObject row = raw.optJSONObject(i);
            if (row == null) continue;
            String title = row.optString("title", "").trim();
            String episode = row.optString("episode", "").trim();
            long at = row.optLong("updatedAt", -1);
            long position = row.optLong("positionMs", 0);
            long duration = row.optLong("durationMs", 0);
            boolean favorite = row.optBoolean("favorite", false);
            if (title.isEmpty() || title.length() > 200 || episode.length() > 100 ||
                PRIVATE.matcher(title).find() || PRIVATE.matcher(episode).find() ||
                at < 0 || at > System.currentTimeMillis() + 86400000L || position < 0 || position > MAX_MS ||
                duration < 0 || duration > MAX_MS || (duration > 0 && position > duration)) continue;
            String key = normalized(title) + '\0' + (favorite ? "fav" : label(episode));
            Item old = map.get(key);
            if (old == null || at > old.updatedAt)
                map.put(key, new Item(title, episode, position, duration, at, favorite));
        }
        List<Item> items = new ArrayList<>(map.values());
        Collections.sort(items, (a,b) -> Long.compare(b.updatedAt, a.updatedAt));
        return items.subList(0, Math.min(MAX, items.size()));
    }

    public static JSONArray clean(JSONArray raw) {
        JSONArray safe = new JSONArray();
        for (Item item : parse(raw)) safe.put(item.json());
        return safe;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("cattv.remote.watch.v1", Context.MODE_PRIVATE);
    }

    private static JSONArray stored(Context context) {
        try { return new JSONArray(prefs(context).getString("records", "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    public static List<Item> list(Context context) {
        return parse(stored(context));
    }

    public static synchronized void save(Context context, JSONArray incoming) {
        JSONArray result = stored(context);
        if(LanAuto.linked()){
            // A linked peer supplies a current favorite snapshot. Keep older watch history.
            for(int i=result.length()-1;i>=0;i--){
                JSONObject row=result.optJSONObject(i);
                if(row!=null&&row.optBoolean("favorite"))result.remove(i);
            }
        }
        JSONArray safe = clean(incoming);
        for (int i = 0; i < safe.length(); i++) result.put(safe.opt(i));
        if (!prefs(context).edit().putString("records", clean(result).toString()).commit()) throw new IllegalStateException();
    }

    public static Item parseItem(String json) {
        if (json == null || json.length() > 2048) return null;
        try {
            Item item = parse(new JSONArray().put(new JSONObject(json))).get(0);
            return item.favorite || item.positionMs == 0 ? null : item;
        } catch (Exception invalid) { return null; }
    }

    public static synchronized void clear(Context context) {
        prefs(context).edit().clear().apply();
    }
}
