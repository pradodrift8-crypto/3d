package mx.mimusica.app;

import android.content.BroadcastReceiver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.PowerManager;
import android.provider.MediaStore;

import java.util.Random;

/** Reproductor único de la app. Todos los métodos que cambian estado se llaman en el hilo principal. */
public class Player implements MediaPlayer.OnCompletionListener, MediaPlayer.OnPreparedListener,
        MediaPlayer.OnErrorListener, AudioManager.OnAudioFocusChangeListener {

    public interface Listener { void onPlayerChanged(); }

    private static Player instance;

    public static synchronized Player get(Context c) {
        if (instance == null) instance = new Player(c.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private final AudioManager am;
    private final Random rnd = new Random();
    private MediaPlayer mp;
    private boolean noisyRegistered;
    private boolean resumeOnGain;
    private int errors;

    volatile long[] queue = new long[0];
    volatile int idx = -1;
    volatile boolean prepared;
    volatile boolean playing;
    volatile boolean shuffle;
    volatile int repeat; // 0 apagado, 1 todas, 2 una
    volatile long curId = -1;
    volatile String title = "";
    volatile String artist = "";
    volatile int dur;
    volatile Listener listener;

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { pause(); }
    };

    private Player(Context c) {
        ctx = c;
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
    }

    int position() {
        MediaPlayer m = mp;
        if (m != null && prepared) {
            try { return m.getCurrentPosition(); } catch (Exception e) { }
        }
        return 0;
    }

    void setQueue(long[] q, int i) {
        queue = q;
        errors = 0;
        playIndex(i);
    }

    private void releaseMp() {
        prepared = false;
        if (mp != null) {
            try { mp.setOnCompletionListener(null); mp.setOnErrorListener(null); mp.setOnPreparedListener(null); } catch (Exception e) { }
            try { mp.release(); } catch (Exception e) { }
            mp = null;
        }
    }

    private void loadMeta(long id) {
        title = ""; artist = ""; dur = 0;
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(
                    ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id),
                    new String[]{MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION},
                    null, null, null);
            if (c != null && c.moveToFirst()) {
                String t = c.getString(0), a = c.getString(1);
                title = t == null ? "" : t;
                artist = (a == null || a.equals("<unknown>")) ? "" : a;
                dur = c.getInt(2);
            }
        } catch (Exception e) {
        } finally {
            if (c != null) c.close();
        }
    }

    void playIndex(int i) {
        long[] q = queue;
        if (i < 0 || i >= q.length) return;
        idx = i;
        curId = q[i];
        releaseMp();
        loadMeta(curId);
        try {
            MediaPlayer m = new MediaPlayer();
            mp = m;
            m.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            m.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK);
            m.setOnPreparedListener(this);
            m.setOnCompletionListener(this);
            m.setOnErrorListener(this);
            m.setDataSource(ctx, ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, curId));
            playing = true;
            m.prepareAsync();
        } catch (Exception e) {
            failed();
            return;
        }
        focus();
        changed();
    }

    private void failed() {
        releaseMp();
        errors++;
        if (errors <= 3 && queue.length > 1) {
            next(false);
        } else {
            playing = false;
            changed();
        }
    }

    @Override public void onPrepared(MediaPlayer m) {
        if (m != mp) return;
        prepared = true;
        errors = 0;
        try {
            int d = m.getDuration();
            if (d > 0) dur = d;
            if (playing) m.start();
        } catch (Exception e) { }
        changed();
    }

    @Override public void onCompletion(MediaPlayer m) {
        if (m != mp || !prepared) return;
        if (repeat == 2) {
            try { m.seekTo(0); m.start(); } catch (Exception e) { }
            changed();
        } else {
            next(true);
        }
    }

    @Override public boolean onError(MediaPlayer m, int what, int extra) {
        if (m == mp) failed();
        return true;
    }

    void next(boolean auto) {
        int len = queue.length;
        if (len == 0) return;
        int n;
        if (shuffle && len > 1) {
            do { n = rnd.nextInt(len); } while (n == idx);
        } else {
            n = idx + 1;
            if (n >= len) {
                if (auto && repeat == 0) {
                    playing = false;
                    changed();
                    return;
                }
                n = 0;
            }
        }
        playIndex(n);
    }

    void prev() {
        int len = queue.length;
        if (len == 0) return;
        if (position() > 3000) { seek(0); return; }
        playIndex((idx - 1 + len) % len);
    }

    void pause() {
        resumeOnGain = false;
        pauseInternal();
    }

    private void pauseInternal() {
        playing = false;
        if (mp != null && prepared) {
            try { if (mp.isPlaying()) mp.pause(); } catch (Exception e) { }
        }
        changed();
    }

    void resume() {
        if (mp == null) {
            if (queue.length == 0) return;
            playIndex(idx >= 0 ? idx : 0);
            return;
        }
        playing = true;
        if (prepared) {
            try { mp.start(); } catch (Exception e) { }
        }
        focus();
        changed();
    }

    void toggle() {
        if (playing) pause(); else resume();
    }

    void seek(int ms) {
        if (mp != null && prepared) {
            try { mp.seekTo(Math.max(0, ms)); } catch (Exception e) { }
            changed();
        }
    }

    private void focus() {
        try { am.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN); } catch (Exception e) { }
        if (!noisyRegistered) {
            try {
                ctx.registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
                noisyRegistered = true;
            } catch (Exception e) { }
        }
    }

    @Override public void onAudioFocusChange(int f) {
        if (f == AudioManager.AUDIOFOCUS_LOSS) {
            pause();
        } else if (f == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            if (playing) { resumeOnGain = true; pauseInternal(); }
        } else if (f == AudioManager.AUDIOFOCUS_GAIN) {
            if (resumeOnGain) { resumeOnGain = false; resume(); }
        }
    }

    private void changed() {
        Listener l = listener;
        if (l != null) {
            try { l.onPlayerChanged(); } catch (Exception e) { }
        }
        PlayerService.sync(ctx, playing);
    }
}
