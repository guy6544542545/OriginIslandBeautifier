package com.custom.originislandbeautifier;

import android.content.Context;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.view.KeyEvent;

import java.util.List;

public final class MediaTracker {
    private static volatile int pendingFlipDir = 1;
    private static volatile long pendingFlipTs = 0L;
    private static volatile MediaController cachedController = null;
    private static volatile long cachedControllerMs = 0L;

    public static void setFlipDirection(int dir) {
        pendingFlipDir = dir >= 0 ? 1 : -1;
        pendingFlipTs = SystemClock.uptimeMillis();
    }

    public static int consumeFlipDirection() {
        long now = SystemClock.uptimeMillis();
        if (now - pendingFlipTs <= 2500L) {
            return pendingFlipDir;
        }
        return 1;
    }

    public static int peekFlipDirection() {
        long now = SystemClock.uptimeMillis();
        if (now - pendingFlipTs <= 3000L) {
            return pendingFlipDir;
        }
        return 1;
    }

    public static boolean seekTo(Context ctx, long posMs) {
        try {
            MediaController mc = getActiveController(ctx);
            if (mc != null) {
                mc.getTransportControls().seekTo(Math.max(0L, posMs));
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    
    public static List<android.media.session.MediaSession.QueueItem> getQueue(Context ctx) {
        try {
            MediaController mc = getActiveController(ctx);
            if (mc != null) {
                List<android.media.session.MediaSession.QueueItem> q = mc.getQueue();
                if (q != null) return q;
            }
        } catch (Throwable ignored) {}
        return java.util.Collections.emptyList();
    }

    public static long getActiveQueueItemId(Context ctx) {
        try {
            MediaController mc = getActiveController(ctx);
            if (mc != null && mc.getPlaybackState() != null) {
                return mc.getPlaybackState().getActiveQueueItemId();
            }
        } catch (Throwable ignored) {}
        return -1L;
    }

    public static boolean skipToQueueItem(Context ctx, long queueId) {
        try {
            MediaController mc = getActiveController(ctx);
            if (mc != null) {
                mc.getTransportControls().skipToQueueItem(queueId);
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static PlaybackState.CustomAction findCustomAction(PlaybackState ps, String[] positive, String[] negative) {
        if (ps == null) return null;
        List<PlaybackState.CustomAction> acts = ps.getCustomActions();
        if (acts == null) return null;
        for (PlaybackState.CustomAction a : acts) {
            if (a == null) continue;
            String combined = ((a.getName() != null ? a.getName().toString() : "") + " " + (a.getAction() != null ? a.getAction() : "")).toLowerCase(java.util.Locale.ROOT);
            boolean neg = false;
            if (negative != null) {
                for (String n : negative) {
                    if (combined.contains(n)) { neg = true; break; }
                }
            }
            if (neg) continue;
            for (String p : positive) {
                if (combined.contains(p)) return a;
            }
        }
        return null;
    }

    public static boolean isCurrentTrackLiked(Context ctx) {
        try {
            MediaController mc = getActiveController(ctx);
            if (mc == null) return false;
            PlaybackState ps = mc.getPlaybackState();
            PlaybackState.CustomAction likeAct = findCustomAction(ps,
                    new String[]{"нравится", "like", "heart", "favorite", "fav", "love", "thumb_up"},
                    new String[]{"не нравится", "dislike", "thumb_down"});
            if (likeAct != null) {
                String nm = likeAct.getName() != null ? likeAct.getName().toString().toLowerCase(java.util.Locale.ROOT) : "";
                if (nm.contains("не выбрано") || nm.contains("not selected") || nm.contains("add")) return false;
                if (nm.contains("выбрано") || nm.contains("selected") || nm.contains("unlike") || nm.contains("remove")) return true;
            }
            MediaMetadata md = mc.getMetadata();
            if (md != null) {
                android.media.Rating r = md.getRating(MediaMetadata.METADATA_KEY_USER_RATING);
                if (r != null && r.isRated()) return r.hasHeart() || r.isThumbUp();
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public static boolean toggleLike(Context ctx) {
        try {
            MediaController mc = getActiveController(ctx);
            if (mc == null) return false;
            boolean currentlyLiked = isCurrentTrackLiked(ctx);
            PlaybackState.CustomAction likeAct = findCustomAction(mc.getPlaybackState(),
                    new String[]{"нравится", "like", "heart", "favorite", "fav", "love", "thumb_up"},
                    new String[]{"не нравится", "dislike", "thumb_down"});
            if (likeAct != null) {
                mc.getTransportControls().sendCustomAction(likeAct, likeAct.getExtras());
                return !currentlyLiked;
            }
            mc.getTransportControls().setRating(android.media.Rating.newHeartRating(!currentlyLiked));
            return !currentlyLiked;
        } catch (Throwable ignored) {}
        return false;
    }

    public static boolean triggerLoopOrShuffle(Context ctx) {
        try {
            MediaController mc = getActiveController(ctx);
            if (mc == null) return false;
            PlaybackState.CustomAction act = findCustomAction(mc.getPlaybackState(),
                    new String[]{"repeat", "loop", "повтор", "shuffle", "перемеш"},
                    null);
            if (act != null) {
                mc.getTransportControls().sendCustomAction(act, act.getExtras());
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public static String getTitle(Context ctx) {
        try {
            MediaController mc = getActiveController(ctx);
            if (mc == null || mc.getMetadata() == null) return "";
            String t = mc.getMetadata().getString(MediaMetadata.METADATA_KEY_TITLE);
            return t != null ? t.trim() : "";
        } catch (Throwable t) {
            return "";
        }
    }

    public static String getArtist(Context ctx) {
        try {
            MediaController mc = getActiveController(ctx);
            if (mc == null || mc.getMetadata() == null) return "";
            String a = mc.getMetadata().getString(MediaMetadata.METADATA_KEY_ARTIST);
            if (a == null || a.trim().isEmpty()) {
                a = mc.getMetadata().getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
            }
            return a != null ? a.trim() : "";
        } catch (Throwable t) {
            return "";
        }
    }

    public static String getTrackKey(Context ctx) {
        try {
            MediaController mc = getActiveController(ctx);
            if (mc == null) return "";
            MediaMetadata md = mc.getMetadata();
            if (md == null) return mc.getPackageName();
            String title = md.getString(MediaMetadata.METADATA_KEY_TITLE);
            String artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
            return (mc.getPackageName() + "|" + (title != null ? title : "") + "|" + (artist != null ? artist : ""));
        } catch (Throwable t) {
            return "";
        }
    }

    public static boolean isPlaying(Context ctx) {
        MediaController mc = getActiveController(ctx);
        if (mc == null || mc.getPlaybackState() == null) return false;
        return mc.getPlaybackState().getState() == PlaybackState.STATE_PLAYING;
    }

    public static long getPositionMs(Context ctx) {
        try {
            MediaController mc = getActiveController(ctx);
            if (mc == null) return -1L;
            PlaybackState ps = mc.getPlaybackState();
            if (ps == null) return -1L;
            long pos = ps.getPosition();
            if (ps.getState() == PlaybackState.STATE_PLAYING && ps.getLastPositionUpdateTime() > 0L) {
                long elapsed = SystemClock.elapsedRealtime() - ps.getLastPositionUpdateTime();
                float spd = ps.getPlaybackSpeed() > 0f ? ps.getPlaybackSpeed() : 1f;
                pos += (long) (elapsed * spd);
            }
            return Math.max(0L, pos);
        } catch (Throwable t) {
            return -1L;
        }
    }

    public static long getDurationMs(Context ctx) {
        try {
            MediaController mc = getActiveController(ctx);
            if (mc == null || mc.getMetadata() == null) return -1L;
            return mc.getMetadata().getLong(MediaMetadata.METADATA_KEY_DURATION);
        } catch (Throwable t) {
            return -1L;
        }
    }

    public static float getProgress(Context ctx) {
        try {
            MediaController mc = getActiveController(ctx);
            if (mc == null || mc.getMetadata() == null || mc.getPlaybackState() == null) return -1f;
            long dur = mc.getMetadata().getLong(MediaMetadata.METADATA_KEY_DURATION);
            if (dur <= 0L) return -1f;
            PlaybackState ps = mc.getPlaybackState();
            long pos = ps.getPosition();
            if (ps.getState() == PlaybackState.STATE_PLAYING && ps.getLastPositionUpdateTime() > 0L) {
                long elapsed = SystemClock.elapsedRealtime() - ps.getLastPositionUpdateTime();
                float spd = ps.getPlaybackSpeed() > 0f ? ps.getPlaybackSpeed() : 1f;
                pos += (long) (elapsed * spd);
            }
            if (pos < 0L) return -1f;
            float frac = (float) pos / (float) dur;
            return Math.max(0f, Math.min(1f, frac));
        } catch (Throwable t) {
            return -1f;
        }
    }

    public static boolean skipTrack(Context ctx, boolean next) {
        try {
            setFlipDirection(next ? 1 : -1);
            MediaController mc = getActiveController(ctx);
            if (mc != null) {
                if (next) mc.getTransportControls().skipToNext();
                else mc.getTransportControls().skipToPrevious();
                return true;
            }
            android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int key = next ? KeyEvent.KEYCODE_MEDIA_NEXT : KeyEvent.KEYCODE_MEDIA_PREVIOUS;
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public static boolean togglePlayPause(Context ctx) {
        try {
            MediaController mc = getActiveController(ctx);
            if (mc != null) {
                PlaybackState ps = mc.getPlaybackState();
                if (ps != null && ps.getState() == PlaybackState.STATE_PLAYING) {
                    mc.getTransportControls().pause();
                } else {
                    mc.getTransportControls().play();
                }
                return true;
            }
            android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public static boolean launchPlayerApp(Context ctx) {
        if (ctx == null) return false;
        try {
            MediaController mc = getActiveController(ctx);
            if (mc != null && mc.getPackageName() != null) {
                Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(mc.getPackageName());
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(launch);
                    return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public static MediaController getActiveController(Context ctx) {
        if (ctx == null) return null;
        long now = SystemClock.uptimeMillis();
        MediaController cached = cachedController;
        if (cached != null && (now - cachedControllerMs) < 350L) {
            return cached;
        }
        try {
            MediaSessionManager msm = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) return null;
            List<MediaController> list = msm.getActiveSessions(null);
            if (list == null || list.isEmpty()) {
                cachedController = null;
                cachedControllerMs = now;
                return null;
            }
            MediaController picked = list.get(0);
            for (MediaController mc : list) {
                PlaybackState ps = mc.getPlaybackState();
                if (ps != null && ps.getState() == PlaybackState.STATE_PLAYING) {
                    picked = mc;
                    break;
                }
            }
            cachedController = picked;
            cachedControllerMs = now;
            return picked;
        } catch (Throwable t) {
            return cached;
        }
    }
}
