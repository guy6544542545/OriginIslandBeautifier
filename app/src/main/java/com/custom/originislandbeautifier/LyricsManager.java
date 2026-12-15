package com.custom.originislandbeautifier;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class LyricsManager {

    public static final class LyricLine {
        public final long timeMs;
        public final String text;
        public LyricLine(long timeMs, String text) { this.timeMs = timeMs; this.text = text; }
    }

    private static final class ParsedTrack {
        final List<LyricLine> lines;
        final float msPerSyllable;
        ParsedTrack(List<LyricLine> lines, float msPerSyllable) {
            this.lines = lines;
            this.msPerSyllable = msPerSyllable;
        }
    }

    private static final ConcurrentHashMap<String, ParsedTrack> CACHE = new ConcurrentHashMap<>();
    private static final Set<String> IN_FLIGHT = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Pattern LRC_LINE = Pattern.compile("\\[(\\d{1,2}):(\\d{2})(?:\\.(\\d{1,3}))?](.*)");
    private static final Pattern WORD_TAG = Pattern.compile("<(\\d{1,2}):(\\d{2})(?:\\.(\\d{1,3}))?>");
    private static final Pattern YRC_LINE = Pattern.compile("^\\[(\\d+),(\\d+)](.+)$");
    private static final Pattern YRC_WORD = Pattern.compile("\\((\\d+),(\\d+),\\d+\\)([^\\(]*)");

    private static final Set<String> SHORT_WORDS = new HashSet<>(Arrays.asList(
            "a","i","in","on","to","of","at","by","or","an","is","it","my","we","he","be","so","do","no","up","as","if","the","and","for","you","are","but","not",
            "в","и","к","с","у","о","а","я","не","на","по","за","из","от","до","но","да","ты","мы","он","во","со","ко","же","бы","ли","то","ни"
    ));

    private static volatile float vocalEnergy = 0f;
    private static volatile float vocalBaseline = 0.14f;
    private static volatile long lastVocalFeedMs = 0L;
    private static volatile long onsetLineStartMs = -1L;
    private static volatile boolean onsetDetected = false;
    private static volatile long onsetHoldMs = 0L;
    private static volatile long lastBtCheckMs = 0L;
    private static volatile boolean cachedBtOut = false;

    public static boolean isBluetoothOutput(Context ctx) {
        long now = SystemClock.uptimeMillis();
        if (now - lastBtCheckMs > 1000L && ctx != null) {
            lastBtCheckMs = now;
            boolean bt = false;
            try {
                AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    if (am.isBluetoothA2dpOn()) {
                        bt = true;
                    } else {
                        AudioDeviceInfo[] devs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
                        if (devs != null) {
                            for (AudioDeviceInfo dev : devs) {
                                int t = dev.getType();
                                if (t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                                        || t == AudioDeviceInfo.TYPE_BLE_HEADSET
                                        || t == AudioDeviceInfo.TYPE_BLE_SPEAKER
                                        || t == AudioDeviceInfo.TYPE_BLE_BROADCAST) {
                                    bt = true;
                                    break;
                                }
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {}
            cachedBtOut = bt;
        }
        return cachedBtOut;
    }

    public static void feedVocalEnergy(float energy) {
        float e = Math.max(0f, Math.min(1f, energy));
        vocalEnergy = vocalEnergy * 0.50f + e * 0.50f;
        vocalBaseline = vocalBaseline * 0.96f + vocalEnergy * 0.04f;
        if (vocalBaseline < 0.05f) vocalBaseline = 0.05f;
        if (vocalBaseline > 0.42f) vocalBaseline = 0.42f;
        lastVocalFeedMs = SystemClock.uptimeMillis();
    }

    public static final class LyricState {
        public final String text;
        public final float progress;
        public final String chunkText;
        public final String chunkKey;
        public final String[] words;
        public final int activeWordIdx;
        public final float wordProgress;

        public LyricState(String text, float progress) {
            this(text, progress, text, text, text != null && !text.isEmpty() ? text.trim().split("\\s+") : new String[0], 0, progress);
        }

        public LyricState(String text, float progress, String chunkText, String chunkKey,
                          String[] words, int activeWordIdx, float wordProgress) {
            this.text = text;
            this.progress = progress;
            this.chunkText = chunkText;
            this.chunkKey = chunkKey;
            this.words = words;
            this.activeWordIdx = activeWordIdx;
            this.wordProgress = wordProgress;
        }
    }

    private static int countSyllables(String rawWord) {
        if (rawWord == null || rawWord.isEmpty()) return 1;
        String w = rawWord.toLowerCase(Locale.ROOT);
        int count = 0;
        boolean prevV = false;
        for (int i = 0; i < w.length(); i++) {
            boolean v = "aeiouyаеёиоуыэюя".indexOf(w.charAt(i)) >= 0;
            if (v && !prevV) count++;
            prevV = v;
        }
        if (w.endsWith("e") && w.length() > 3 && count > 1 && w.charAt(w.length() - 2) != 'l') count--;
        return Math.max(1, count);
    }

    private static int countLineSyllables(String rawLine) {
        if (rawLine == null || rawLine.isEmpty()) return 1;
        String clean = WORD_TAG.matcher(rawLine).replaceAll("").trim();
        if (clean.isEmpty()) return 1;
        int sum = 0;
        for (String w : clean.split("\\s+")) {
            String st = w.replaceAll("[^\\p{L}\\p{N}]", "");
            if (!st.isEmpty()) sum += countSyllables(st);
        }
        return Math.max(1, sum);
    }

    // Measure this specific song's vocal tempo (35th percentile ms/syllable across non-gap lines)
    private static float estimateSongMsPerSyllable(List<LyricLine> lines) {
        if (lines == null || lines.size() < 3) return 310f;
        ArrayList<Float> samples = new ArrayList<>();
        for (int i = 0; i < lines.size() - 1; i++) {
            long dur = lines.get(i + 1).timeMs - lines.get(i).timeMs;
            if (dur < 650L || dur > 7200L) continue;
            int syl = countLineSyllables(lines.get(i).text);
            if (syl < 3) continue;
            float rate = (float) dur / (float) syl;
            if (rate >= 110f && rate <= 720f) samples.add(rate);
        }
        if (samples.isEmpty()) return 310f;
        Collections.sort(samples);
        int idx = Math.max(0, Math.min(samples.size() - 1, (int) Math.floor(samples.size() * 0.35f)));
        return Math.max(155f, Math.min(540f, samples.get(idx)));
    }

    public static LyricState buildWordState(String rawLine, long startMs, long rawDurMs, long nowMs, boolean focusMode) {
        return buildWordState(rawLine, startMs, rawDurMs, nowMs, focusMode, 310f);
    }

    public static LyricState buildWordState(String rawLine, long startMs, long rawDurMs, long nowMs, boolean focusMode, float songMsPerSyl) {
        if (rawLine == null) return null;
        String clean = WORD_TAG.matcher(rawLine).replaceAll("").trim().replaceAll("\\s+", " ");
        if (clean.isEmpty()) return null;

        String[] allWords = clean.split(" ");
        int n = allWords.length;
        long[] wStart = new long[n];
        long[] wEnd = new long[n];

        boolean hasEnhanced = rawLine.contains("<") && WORD_TAG.matcher(rawLine).find();
        long effectiveLineDur = rawDurMs > 0 ? rawDurMs : 3400L;

        if (hasEnhanced) {
            Matcher m = WORD_TAG.matcher(rawLine);
            ArrayList<Long> ts = new ArrayList<>();
            while (m.find()) {
                long mm = Long.parseLong(m.group(1));
                long ss = Long.parseLong(m.group(2));
                String msS = m.group(3);
                long ms = 0L;
                if (msS != null) {
                    if (msS.length() == 1) ms = Long.parseLong(msS) * 100L;
                    else if (msS.length() == 2) ms = Long.parseLong(msS) * 10L;
                    else ms = Long.parseLong(msS);
                }
                ts.add(mm * 60000L + ss * 1000L + ms);
            }
            if (ts.size() >= n) {
                for (int i = 0; i < n; i++) {
                    wStart[i] = ts.get(i);
                    long nextT = (i + 1 < n) ? ts.get(i + 1) : (startMs + Math.min(effectiveLineDur, Math.max(800L, (ts.get(n - 1) - startMs) + 750L)));
                    wEnd[i] = Math.max(wStart[i] + 95L, nextT);
                }
                effectiveLineDur = Math.max(550L, wEnd[n - 1] - startMs);
            } else {
                hasEnhanced = false;
            }
        }

        if (!hasEnhanced) {
            float[] weights = new float[n];
            float totalW = 0f;
            int totalSyllables = 0;
            float punctMs = 0f;
            for (int i = 0; i < n; i++) {
                String w = allWords[i];
                String stripped = w.replaceAll("[^\\p{L}\\p{N}]", "").toLowerCase(Locale.ROOT);
                int syl = countSyllables(stripped);
                totalSyllables += syl;
                float wt = syl * 1.0f + stripped.length() * 0.12f;
                if (SHORT_WORDS.contains(stripped)) wt *= 0.65f;
                if (wt < 0.55f) wt = 0.55f;
                if (w.endsWith(",") || w.endsWith(";") || w.endsWith("—") || w.endsWith("–")) { wt += 0.55f; punctMs += 140f; }
                else if (w.endsWith(".") || w.endsWith("!") || w.endsWith("?") || w.endsWith("…")) { wt += 0.85f; punctMs += 220f; }
                weights[i] = wt;
                totalW += wt;
            }
            // Adaptive song-specific vocal duration (prevents both racing & stretching into pauses)
            long expectedVocal = Math.max(750L, Math.round(totalSyllables * songMsPerSyl + punctMs + 340f));
            long safeDur;
            if (rawDurMs > 0L) {
                long usable = Math.round(rawDurMs * 0.94f);
                if (usable <= Math.round(expectedVocal * 1.28f)) {
                    safeDur = Math.max(650L, usable);
                } else {
                    // Blend song tempo with actual gap so held final notes still breathe naturally
                    long cappedGap = Math.min(usable, Math.round(expectedVocal * 2.15f));
                    safeDur = Math.round(expectedVocal * 0.65f + cappedGap * 0.35f);
                }
            } else {
                safeDur = expectedVocal;
            }
            effectiveLineDur = Math.max(650L, Math.min(safeDur, 9800L));

            long cursor = startMs;
            for (int i = 0; i < n; i++) {
                long wd = Math.max(105L, Math.round(effectiveLineDur * (weights[i] / totalW)));
                wStart[i] = cursor;
                wEnd[i] = (i == n - 1) ? Math.max(cursor + 120L, startMs + effectiveLineDur) : (cursor + wd);
                cursor = wEnd[i];
            }
        }

        // Light onset-only alignment: if a line starts slightly before voice enters, wait up to 110ms for vocal onset, never accumulate mid-line lag
        long evalNowMs = nowMs;
        if (!hasEnhanced) {
            long upNow = SystemClock.uptimeMillis();
            if (startMs != onsetLineStartMs) {
                onsetLineStartMs = startMs;
                onsetDetected = false;
                onsetHoldMs = 0L;
            }
            if (!onsetDetected && upNow - lastVocalFeedMs < 400L) {
                long sinceStart = nowMs - startMs;
                if (sinceStart >= 0L && sinceStart <= 110L && vocalEnergy < vocalBaseline * 0.88f) {
                    onsetHoldMs = sinceStart;
                } else {
                    onsetDetected = true;
                }
            }
            if (onsetHoldMs > 0L) {
                long elapsed = Math.max(0L, nowMs - startMs);
                float decay = Math.max(0f, 1f - elapsed / 600f);
                evalNowMs = Math.max(startMs, nowMs - Math.round(onsetHoldMs * decay));
            }
        }

        float lineProg = Math.max(0f, Math.min(1f, (float) (evalNowMs - startMs) / (float) Math.max(500L, effectiveLineDur)));

        int curWord = 0;
        for (int i = 0; i < n; i++) {
            if (evalNowMs >= wStart[i]) curWord = i;
            else break;
        }
        long wd = Math.max(100L, wEnd[curWord] - wStart[curWord]);
        float wProg = Math.max(0f, Math.min(1f, (float) (evalNowMs - wStart[curWord]) / (float) wd));

        int maxChars = focusMode ? 13 : 24;
        int maxWords = focusMode ? 2 : 4;
        ArrayList<int[]> chunks = new ArrayList<>();
        int cs = 0;
        while (cs < n) {
            int ce = cs;
            int len = allWords[cs].length();
            while (ce + 1 < n && (ce - cs + 1) < maxWords && (len + 1 + allWords[ce + 1].length()) <= maxChars) {
                ce++;
                len += 1 + allWords[ce].length();
            }
            chunks.add(new int[]{cs, ce});
            cs = ce + 1;
        }
        int cIdx = 0;
        for (int i = 0; i < chunks.size(); i++) {
            int[] rng = chunks.get(i);
            if (curWord >= rng[0] && curWord <= rng[1]) { cIdx = i; break; }
        }
        int[] rng = chunks.get(cIdx);
        int cnt = rng[1] - rng[0] + 1;
        String[] cWords = new String[cnt];
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cnt; i++) {
            cWords[i] = allWords[rng[0] + i];
            if (i > 0) sb.append(' ');
            sb.append(cWords[i]);
        }
        String chunkText = sb.toString();
        String chunkKey = startMs + "#" + cIdx + "#" + chunkText;
        return new LyricState(clean, lineProg, chunkText, chunkKey, cWords, curWord - rng[0], wProg);
    }

    public static String stripWordTags(String raw) {
        if (raw == null) return "";
        return WORD_TAG.matcher(raw).replaceAll("").trim().replaceAll("\\s+", " ");
    }

    public static List<LyricLine> fetchParsedLinesSync(Context ctx, String artist, String title, long durationMs) {
        if (title == null || title.trim().isEmpty()) return Collections.emptyList();
        String art = artist != null ? artist.trim() : "";
        String ttl = title.trim();
        String key = (art + "|" + ttl + "|" + (durationMs > 0 ? (durationMs / 5000L) : 0)).toLowerCase(Locale.ROOT);
        ParsedTrack cached = CACHE.get(key);
        if (cached != null) return cached.lines;
        String lrc = ctx != null ? fetchViaProvider(ctx, art, ttl, durationMs) : null;
        if (lrc == null || lrc.isEmpty()) {
            lrc = fetchLrcDirect(art, ttl, durationMs);
        }
        List<LyricLine> parsed = parseLrc(lrc);
        CACHE.put(key, new ParsedTrack(parsed, estimateSongMsPerSyllable(parsed)));
        return parsed;
    }

    public static String getCurrentLine(final Context ctx) {
        LyricState st = getCurrentState(ctx);
        return st != null ? st.text : null;
    }

    public static LyricState getCurrentState(final Context ctx) {
        if (ctx == null) return null;
        final String title = MediaTracker.getTitle(ctx);
        final String artist = MediaTracker.getArtist(ctx);
        if (title.isEmpty()) return null;

        final long trackDurMs = MediaTracker.getDurationMs(ctx);
        final String key = (artist + "|" + title + "|" + (trackDurMs > 0 ? (trackDurMs / 5000L) : 0)).toLowerCase(Locale.ROOT);
        ParsedTrack track = CACHE.get(key);
        if (track == null) {
            if (IN_FLIGHT.add(key)) {
                final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
                EXEC.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            String lrc = fetchViaProvider(appCtx, artist, title, trackDurMs);
                            if (lrc == null || lrc.isEmpty()) {
                                lrc = fetchLrcDirect(artist, title, trackDurMs);
                            }
                            List<LyricLine> parsed = parseLrc(lrc);
                            CACHE.put(key, new ParsedTrack(parsed, estimateSongMsPerSyllable(parsed)));
                        } catch (Throwable ignored) {
                            CACHE.put(key, new ParsedTrack(Collections.<LyricLine>emptyList(), 310f));
                        } finally {
                            IN_FLIGHT.remove(key);
                        }
                    }
                });
            }
            return null;
        }
        List<LyricLine> lines = track.lines;
        if (lines.isEmpty()) return null;

        long pos = MediaTracker.getPositionMs(ctx);
        if (pos < 0L) return null;
        int activeOff = isBluetoothOutput(ctx) ? HookPrefs.lyricsBtOffsetMs : HookPrefs.lyricsOffsetMs;
        long target = Math.max(0L, pos + 45L + activeOff);

        int activeIdx = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).timeMs <= target) activeIdx = i;
            else break;
        }
        if (activeIdx < 0) return null;
        LyricLine cur = lines.get(activeIdx);
        if (cur.text == null || cur.text.isEmpty()) return null;

        long startMs = cur.timeMs;
        long rawDur = (activeIdx + 1 < lines.size()) ? (lines.get(activeIdx + 1).timeMs - startMs) : 0L;
        return buildWordState(cur.text, startMs, rawDur, target, HookPrefs.karaokeStyle == 4, track.msPerSyllable);
    }

    private static String fetchViaProvider(Context ctx, String artist, String title, long durationMs) {
        try {
            Uri uri = Uri.parse("content://" + PrefsConfig.AUTHORITY);
            Bundle extras = new Bundle();
            extras.putString("artist", artist);
            extras.putString("title", title);
            extras.putLong("durationMs", durationMs);
            Bundle res = ctx.getContentResolver().call(uri, "lyrics", null, extras);
            if (res != null) return res.getString("lrc", "");
        } catch (Throwable ignored) {}
        return null;
    }

    public static String fetchLrcDirect(String artist, String title) {
        return fetchLrcDirect(artist, title, -1L);
    }

    public static String fetchLrcDirect(String artist, String title, long durationMs) {
        if (title == null || title.trim().isEmpty()) return "";
        String cleanTitle = cleanQuery(title);
        String cleanArtist = cleanQuery(artist != null ? artist : "");

        try {
            String yrc = fetchNeteaseYrc(cleanArtist, cleanTitle, durationMs);
            if (yrc != null && !yrc.isEmpty()) return yrc;
        } catch (Throwable ignored) {}

        try {
            long durSec = durationMs > 1000L ? Math.round(durationMs / 1000.0) : -1L;
            if (!cleanArtist.isEmpty()) {
                String urlStr = "https://lrclib.net/api/get?artist_name="
                        + URLEncoder.encode(cleanArtist, "UTF-8")
                        + "&track_name=" + URLEncoder.encode(cleanTitle, "UTF-8")
                        + (durSec > 0 ? ("&duration=" + durSec) : "");
                String body = httpGet(urlStr, null);
                if (body != null && !body.isEmpty()) {
                    JSONObject obj = new JSONObject(body);
                    String synced = obj.optString("syncedLyrics", "");
                    if (synced != null && !synced.isEmpty() && !"null".equals(synced)) return synced;
                }
            }

            String q = (cleanArtist.isEmpty() ? cleanTitle : (cleanArtist + " " + cleanTitle));
            String searchUrl = "https://lrclib.net/api/search?q=" + URLEncoder.encode(q, "UTF-8");
            String body = httpGet(searchUrl, null);
            if (body != null && body.startsWith("[")) {
                JSONArray arr = new JSONArray(body);
                String bestSynced = null;
                long bestDiff = Long.MAX_VALUE;
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.optJSONObject(i);
                    if (obj == null) continue;
                    String synced = obj.optString("syncedLyrics", "");
                    if (synced == null || synced.isEmpty() || "null".equals(synced)) continue;
                    if (durSec <= 0) return synced;
                    long itemDur = Math.round(obj.optDouble("duration", -1.0));
                    long diff = itemDur > 0 ? Math.abs(itemDur - durSec) : 999L;
                    if (diff < bestDiff) {
                        bestDiff = diff;
                        bestSynced = synced;
                    }
                }
                if (bestSynced != null) return bestSynced;
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static String fetchNeteaseYrc(String artist, String title, long durationMs) {
        try {
            String q = artist.isEmpty() ? title : (title + " " + artist);
            String searchUrl = "https://music.163.com/api/search/get/web?s="
                    + URLEncoder.encode(q, "UTF-8") + "&type=1&limit=6";
            String sBody = httpGet(searchUrl, "https://music.163.com/");
            if (sBody == null || !sBody.startsWith("{")) return null;
            JSONObject res = new JSONObject(sBody).optJSONObject("result");
            if (res == null) return null;
            JSONArray songs = res.optJSONArray("songs");
            if (songs == null || songs.length() == 0) return null;

            String normTitle = normMatch(title);
            String normArtist = normMatch(artist);
            long bestId = -1L;
            int bestScore = -1;
            for (int i = 0; i < songs.length(); i++) {
                JSONObject song = songs.optJSONObject(i);
                if (song == null) continue;
                String sName = normMatch(song.optString("name", ""));
                if (sName.isEmpty()) continue;
                int score = 0;
                if (sName.equals(normTitle)) score += 6;
                else if (sName.contains(normTitle) || normTitle.contains(sName)) score += 3;
                else continue;

                if (!normArtist.isEmpty()) {
                    JSONArray arts = song.optJSONArray("artists");
                    boolean artHit = false;
                    if (arts != null) {
                        for (int j = 0; j < arts.length(); j++) {
                            JSONObject ao = arts.optJSONObject(j);
                            String an = ao != null ? normMatch(ao.optString("name", "")) : "";
                            if (!an.isEmpty() && (an.equals(normArtist) || an.contains(normArtist) || normArtist.contains(an))) {
                                artHit = true; break;
                            }
                        }
                    }
                    if (artHit) score += 5; else continue;
                }
                if (durationMs > 10000L) {
                    long sDur = song.optLong("duration", -1L);
                    if (sDur > 0L) {
                        long diff = Math.abs(sDur - durationMs);
                        if (diff <= 3000L) score += 4;
                        else if (diff <= 6000L) score += 1;
                        else continue;
                    }
                }
                if (score > bestScore) { bestScore = score; bestId = song.optLong("id", -1L); }
            }
            if (bestId <= 0L) return null;

            String lBody = httpGet("https://music.163.com/api/song/lyric?id=" + bestId + "&lv=1&yv=1&tv=0", "https://music.163.com/");
            if (lBody == null || !lBody.startsWith("{")) return null;
            JSONObject yrcObj = new JSONObject(lBody).optJSONObject("yrc");
            if (yrcObj == null) return null;
            String yrcRaw = yrcObj.optString("lyric", "");
            return (yrcRaw == null || yrcRaw.isEmpty()) ? null : convertYrcToEnhancedLrc(yrcRaw);
        } catch (Throwable ignored) {}
        return null;
    }

    private static String convertYrcToEnhancedLrc(String yrcRaw) {
        StringBuilder out = new StringBuilder();
        int validLines = 0;
        for (String row : yrcRaw.split("\\r?\\n")) {
            String trimmed = row.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("{")) continue;
            Matcher lm = YRC_LINE.matcher(trimmed);
            if (!lm.matches()) continue;
            try {
                long lineStart = Long.parseLong(lm.group(1));
                Matcher wm = YRC_WORD.matcher(lm.group(3));
                StringBuilder lineSb = new StringBuilder();
                StringBuilder curWord = new StringBuilder();
                long curWordStart = -1L;
                int wordCount = 0;
                while (wm.find()) {
                    long ws = Long.parseLong(wm.group(1));
                    String tok = wm.group(3);
                    if (tok == null || tok.isEmpty()) continue;
                    boolean endsSp = tok.endsWith(" ") || tok.endsWith("\t");
                    boolean startsSp = tok.startsWith(" ") || tok.startsWith("\t");
                    String piece = tok.trim();
                    if (startsSp && curWord.length() > 0) {
                        if (wordCount > 0) lineSb.append(' ');
                        lineSb.append('<').append(fmtTs(curWordStart)).append('>').append(curWord);
                        curWord.setLength(0); curWordStart = -1L; wordCount++;
                    }
                    if (!piece.isEmpty()) {
                        if (curWordStart < 0L) curWordStart = ws;
                        curWord.append(piece);
                    }
                    if (endsSp && curWord.length() > 0) {
                        if (wordCount > 0) lineSb.append(' ');
                        lineSb.append('<').append(fmtTs(curWordStart)).append('>').append(curWord);
                        curWord.setLength(0); curWordStart = -1L; wordCount++;
                    }
                }
                if (curWord.length() > 0) {
                    if (wordCount > 0) lineSb.append(' ');
                    lineSb.append('<').append(fmtTs(curWordStart)).append('>').append(curWord);
                    wordCount++;
                }
                if (wordCount > 0) {
                    out.append('[').append(fmtTs(lineStart)).append(']').append(lineSb).append('\n');
                    validLines++;
                }
            } catch (Throwable ignored) {}
        }
        return validLines >= 4 ? out.toString() : null;
    }

    private static String fmtTs(long ms) {
        if (ms < 0L) ms = 0L;
        return String.format(Locale.US, "%02d:%02d.%03d", ms / 60000L, (ms % 60000L) / 1000L, ms % 1000L);
    }

    private static String normMatch(String s) {
        return s == null ? "" : cleanQuery(s).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static String cleanQuery(String s) {
        return s == null ? "" : s.replaceAll("\\s*[\\(\\[][^\\)\\]]*(?:feat|ft\\.|remaster|official|video|audio|version|mix|deluxe)[^\\)\\]]*[\\)\\]]", "").trim();
    }

    private static String httpGet(String urlStr, String referer) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(3500);
            conn.setReadTimeout(4000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android 15) OriginIslandBeautifier/2.2");
            if (referer != null) conn.setRequestProperty("Referer", referer);
            if (conn.getResponseCode() != 200) return null;
            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            br.close();
            return sb.toString().trim();
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) {}
        }
    }

    private static List<LyricLine> parseLrc(String lrc) {
        List<LyricLine> list = new ArrayList<>();
        if (lrc == null || lrc.isEmpty()) return list;
        for (String row : lrc.split("\\r?\\n")) {
            Matcher m = LRC_LINE.matcher(row.trim());
            if (m.find()) {
                try {
                    long min = Long.parseLong(m.group(1));
                    long sec = Long.parseLong(m.group(2));
                    String frac = m.group(3);
                    long ms = 0L;
                    if (frac != null && !frac.isEmpty()) {
                        if (frac.length() == 1) ms = Long.parseLong(frac) * 100L;
                        else if (frac.length() == 2) ms = Long.parseLong(frac) * 10L;
                        else ms = Long.parseLong(frac.substring(0, 3));
                    }
                    String text = m.group(4) != null ? m.group(4).trim() : "";
                    if (!text.isEmpty()) list.add(new LyricLine(min * 60000L + sec * 1000L + ms, text));
                } catch (Throwable ignored) {}
            }
        }
        Collections.sort(list, new Comparator<LyricLine>() {
            @Override public int compare(LyricLine a, LyricLine b) { return Long.compare(a.timeMs, b.timeMs); }
        });
        return list;
    }
}
