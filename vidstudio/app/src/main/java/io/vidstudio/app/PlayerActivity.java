package io.vidstudio.app;

import android.app.Activity;
import android.database.Cursor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/** Small window: plays one audio file opened from a file manager, without starting the full app. */
public class PlayerActivity extends Activity {
    private MediaPlayer mp;
    private TextView time;
    private SeekBar bar;
    private Button play, speedBtn;
    private boolean ready = false, tracking = false;
    private final float[] SPEEDS = {1f, 1.25f, 1.5f, 2f, 0.75f};
    private int speedAt = 0;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (ready && !tracking) { bar.setProgress(mp.getCurrentPosition()); show(); }
            h.postDelayed(this, 400);
        }
    };

    private static String mmss(int ms) { int s = ms / 1000; return (s / 60) + ":" + String.format("%02d", s % 60); }
    private void show() { time.setText(mmss(mp.getCurrentPosition()) + " / " + mmss(mp.getDuration())); }
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        final Uri u = getIntent().getData();
        if (u == null) { finish(); return; }
        String name = u.getLastPathSegment();
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) name = c.getString(0);
        } catch (Exception ignored) {}

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(20), dp(20), dp(12));
        TextView title = new TextView(this);
        title.setText(name); title.setTextSize(16); title.setMaxLines(3); title.setGravity(Gravity.CENTER);
        title.setTextDirection(TextView.TEXT_DIRECTION_FIRST_STRONG);
        root.addView(title);
        bar = new SeekBar(this);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        time = new TextView(this); time.setText("0:00 / 0:00"); time.setGravity(Gravity.CENTER);
        root.addView(time);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        Button back = new Button(this); back.setText("-10");
        play = new Button(this); play.setText("\u2759\u2759");
        Button fwd = new Button(this); fwd.setText("+10");
        speedBtn = new Button(this); speedBtn.setText("1x");
        Button x = new Button(this); x.setText("\u2715");
        for (Button k : new Button[]{back, play, fwd, speedBtn, x}) row.addView(k, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(row);
        setContentView(root);
        getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);

        mp = new MediaPlayer();
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).setUsage(AudioAttributes.USAGE_MEDIA).build());
            mp.setWakeMode(this, android.os.PowerManager.PARTIAL_WAKE_LOCK);
            mp.setDataSource(this, u);
            mp.setOnPreparedListener(m -> { ready = true; bar.setMax(m.getDuration()); m.start(); show(); });
            mp.setOnCompletionListener(m -> play.setText("\u25B6"));
            mp.setOnErrorListener((m, w, e) -> { Toast.makeText(this, "Çalınamadı", Toast.LENGTH_LONG).show(); finish(); return true; });
            mp.prepareAsync();
        } catch (Exception e) { Toast.makeText(this, "Çalınamadı", Toast.LENGTH_LONG).show(); finish(); return; }

        play.setOnClickListener(v -> {
            if (!ready) return;
            if (mp.isPlaying()) { mp.pause(); play.setText("\u25B6"); }
            else { mp.start(); play.setText("\u2759\u2759"); }
        });
        back.setOnClickListener(v -> { if (ready) { mp.seekTo(Math.max(0, mp.getCurrentPosition() - 10000)); show(); } });
        fwd.setOnClickListener(v -> { if (ready) { mp.seekTo(Math.min(mp.getDuration(), mp.getCurrentPosition() + 10000)); show(); } });
        speedBtn.setOnClickListener(v -> {
            if (!ready || !mp.isPlaying()) return;
            speedAt = (speedAt + 1) % SPEEDS.length;
            try { mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(SPEEDS[speedAt])); speedBtn.setText(SPEEDS[speedAt] + "x"); }
            catch (Exception e) { speedAt = 0; speedBtn.setText("1x"); }
        });
        x.setOnClickListener(v -> finish());
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { if (user && ready) { time.setText(mmss(p) + " / " + mmss(mp.getDuration())); } }
            @Override public void onStartTrackingTouch(SeekBar s) { tracking = true; }
            @Override public void onStopTrackingTouch(SeekBar s) { if (ready) mp.seekTo(s.getProgress()); tracking = false; }
        });
        h.post(tick);
    }

    @Override protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        if (mp != null) { try { mp.release(); } catch (Exception ignored) {} mp = null; }
        super.onDestroy();
    }
}
