package mx.mimusica.app;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity implements Player.Listener {

    private WebView web;
    private Player player;
    private boolean asked;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);

        player = Player.get(this);
        player.listener = this;

        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        web.addJavascriptInterface(new Bridge(), "Native");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");

        if (!hasPerm()) askPerm();
    }

    private String perm() {
        return Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_AUDIO"
                : "android.permission.READ_EXTERNAL_STORAGE";
    }

    private boolean hasPerm() {
        return checkSelfPermission(perm()) == PackageManager.PERMISSION_GRANTED;
    }

    private void askPerm() {
        asked = true;
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{perm(), "android.permission.POST_NOTIFICATIONS"}, 1);
        } else {
            requestPermissions(new String[]{perm()}, 1);
        }
    }

    private void openSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) { }
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        js("window.onPermission&&onPermission()");
    }

    @Override protected void onResume() {
        super.onResume();
        js("window.onResumeNative&&onResumeNative()");
    }

    @Override public void onBackPressed() {
        moveTaskToBack(true);
    }

    @Override protected void onDestroy() {
        if (player.listener == this) player.listener = null;
        try { web.destroy(); } catch (Exception e) { }
        super.onDestroy();
    }

    @Override public void onPlayerChanged() {
        js("window.onNative&&onNative()");
    }

    private void js(final String code) {
        final WebView w = web;
        if (w == null) return;
        w.post(new Runnable() {
            @Override public void run() {
                try { w.evaluateJavascript(code, null); } catch (Exception e) { }
            }
        });
    }

    private void ui(Runnable r) { runOnUiThread(r); }

    class Bridge {
        @JavascriptInterface public boolean hasPermission() { return hasPerm(); }

        @JavascriptInterface public void requestPermission() {
            ui(new Runnable() { @Override public void run() {
                if (hasPerm()) { js("window.onPermission&&onPermission()"); return; }
                if (!asked || shouldShowRequestPermissionRationale(perm())) askPerm();
                else openSettings();
            }});
        }

        @JavascriptInterface public String getSongs() {
            JSONArray arr = new JSONArray();
            Cursor c = null;
            try {
                c = getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        new String[]{MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
                                MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION,
                                MediaStore.Audio.Media.DISPLAY_NAME},
                        null, null, MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC");
                if (c != null) {
                    while (c.moveToNext()) {
                        String t = c.getString(1), a = c.getString(2), n = c.getString(4);
                        if (t == null || t.length() == 0) t = n == null ? "Sin título" : n;
                        if (a == null || a.equals("<unknown>")) a = "";
                        JSONObject o = new JSONObject();
                        o.put("id", c.getLong(0));
                        o.put("title", t);
                        o.put("artist", a);
                        o.put("dur", c.getLong(3));
                        arr.put(o);
                    }
                }
            } catch (Exception e) {
            } finally {
                if (c != null) c.close();
            }
            return arr.toString();
        }

        @JavascriptInterface public void setQueue(String json, final int index) {
            final long[] q;
            try {
                JSONArray a = new JSONArray(json);
                q = new long[a.length()];
                for (int i = 0; i < q.length; i++) q[i] = a.getLong(i);
            } catch (Exception e) { return; }
            ui(new Runnable() { @Override public void run() { player.setQueue(q, index); }});
        }

        @JavascriptInterface public void toggle() {
            ui(new Runnable() { @Override public void run() { player.toggle(); }});
        }

        @JavascriptInterface public void next() {
            ui(new Runnable() { @Override public void run() { player.next(false); }});
        }

        @JavascriptInterface public void prev() {
            ui(new Runnable() { @Override public void run() { player.prev(); }});
        }

        @JavascriptInterface public void seek(final int ms) {
            ui(new Runnable() { @Override public void run() { player.seek(ms); }});
        }

        @JavascriptInterface public void setShuffle(boolean on) { player.shuffle = on; }

        @JavascriptInterface public void setRepeat(int mode) { player.repeat = mode; }

        @JavascriptInterface public String getState() {
            try {
                JSONObject o = new JSONObject();
                o.put("id", player.curId);
                o.put("pos", player.position());
                o.put("dur", player.dur);
                o.put("playing", player.playing);
                o.put("title", player.title);
                o.put("artist", player.artist);
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
        }
    }
}
