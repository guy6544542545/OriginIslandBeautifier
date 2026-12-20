package com.custom.originislandbeautifier;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

public class PrefsProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Context ctx = getContext();
        if (ctx == null) return new Bundle();
        String caller = getCallingPackage();
        if (caller != null
                && !caller.equals("com.android.systemui")
                && !caller.equals("com.vivo.systemuiplugin")
                && !caller.equals("com.vivo.musicwidgetmix")
                && !caller.equals("com.custom.originislandbeautifier")
                && !caller.equals("android")) {
            return new Bundle();
        }
        if ("get".equals(method)) {
            SharedPreferences sp = ctx.getSharedPreferences(PrefsConfig.PREFS_NAME, Context.MODE_PRIVATE);
            return PrefsConfig.toBundle(sp);
        }
        if ("lyrics".equals(method) && extras != null) {
            String artist = extras.getString("artist", "");
            String title = extras.getString("title", "");
            long durationMs = extras.getLong("durationMs", -1L);
            String lrc = LyricsManager.fetchLrcDirect(artist, title, durationMs);
            Bundle out = new Bundle();
            out.putString("lrc", lrc != null ? lrc : "");
            return out;
        }
        return new Bundle();
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] sa, String so) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] sa) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] sa) { return 0; }
}
