package mx.mimusica.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.IBinder;

/** Mantiene la música sonando con la pantalla apagada y muestra los controles en la notificación. */
public class PlayerService extends Service {

    private static PlayerService instance;
    private MediaSession session;
    private NotificationManager nm;

    static void sync(Context c, boolean playing) {
        PlayerService s = instance;
        if (s != null) {
            s.refresh();
        } else if (playing) {
            try { c.startForegroundService(new Intent(c, PlayerService.class)); } catch (Exception e) { }
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel("play", "Reproducción", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);

        session = new MediaSession(this, "MiMusica");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { Player.get(PlayerService.this).resume(); }
            @Override public void onPause() { Player.get(PlayerService.this).pause(); }
            @Override public void onStop() { Player.get(PlayerService.this).pause(); }
            @Override public void onSkipToNext() { Player.get(PlayerService.this).next(false); }
            @Override public void onSkipToPrevious() { Player.get(PlayerService.this).prev(); }
            @Override public void onSeekTo(long pos) { Player.get(PlayerService.this).seek((int) pos); }
        });
        try { session.setActive(true); } catch (Exception e) { }
        instance = this;
    }

    @Override public int onStartCommand(Intent in, int flags, int startId) {
        String a = in == null ? null : in.getAction();
        Player p = Player.get(this);
        if ("prev".equals(a)) p.prev();
        else if ("next".equals(a)) p.next(false);
        else if ("toggle".equals(a)) p.toggle();
        refresh();
        return START_NOT_STICKY;
    }

    private Notification.Action action(int icon, String label, String act, int req) {
        PendingIntent pi = PendingIntent.getForegroundService(this, req,
                new Intent(this, PlayerService.class).setAction(act), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), label, pi).build();
    }

    void refresh() {
        Player p = Player.get(this);
        boolean playing = p.playing;
        try {
            session.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, p.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, p.artist)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, p.dur)
                    .build());
            session.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                            | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO)
                    .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                            p.position(), playing && p.prepared ? 1f : 0f)
                    .build());
        } catch (Exception e) { }

        Notification n;
        try {
            String t = p.title.length() == 0 ? "Mi Música" : p.title;
            n = new Notification.Builder(this, "play")
                    .setSmallIcon(R.drawable.ic_note)
                    .setContentTitle(t)
                    .setContentText(p.artist)
                    .setContentIntent(PendingIntent.getActivity(this, 0,
                            new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setOngoing(playing)
                    .setShowWhen(false)
                    .addAction(action(android.R.drawable.ic_media_previous, "Anterior", "prev", 1))
                    .addAction(playing
                            ? action(android.R.drawable.ic_media_pause, "Pausar", "toggle", 2)
                            : action(android.R.drawable.ic_media_play, "Reproducir", "toggle", 2))
                    .addAction(action(android.R.drawable.ic_media_next, "Siguiente", "next", 3))
                    .setStyle(new Notification.MediaStyle()
                            .setMediaSession(session.getSessionToken())
                            .setShowActionsInCompactView(0, 1, 2))
                    .build();
        } catch (Exception e) {
            n = new Notification.Builder(this, "play")
                    .setSmallIcon(R.drawable.ic_note)
                    .setContentTitle("Mi Música")
                    .build();
        }
        try {
            startForeground(1, n);
        } catch (Exception e) {
            try { nm.notify(1, n); } catch (Exception e2) { }
        }
        if (!playing) {
            try { stopForeground(false); } catch (Exception e) { }
        }
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        if (!Player.get(this).playing) stopSelf();
    }

    @Override public void onDestroy() {
        instance = null;
        try { session.release(); } catch (Exception e) { }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
