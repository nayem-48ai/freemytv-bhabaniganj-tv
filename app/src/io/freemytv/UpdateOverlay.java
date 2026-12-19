package io.freemytv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * An update's progress over whatever is on screen: "Checking…", "Downloading… 45%" with a bar filling, then the same
 * words Home Settings' Updates row shows (such as "Install 2.6"). The settings screen is usually not open when the
 * weekly check runs, so this is where a download is seen happening.
 *
 * <p>A foreground service in a process of its own (:update), like the sleep timer's pill: it reads Updates' state file,
 * so the process that downloads and this one need nothing in common. It is not focusable or touchable and takes no
 * room (a thin card at the top right), and it leaves by itself a moment after it finishes. Where the TV refuses to
 * draw over other apps nothing starts, and the Updates row does the reporting instead. Its words are Updates.summary's:
 * the translations are the ones the row already has.
 */
public class UpdateOverlay extends Service {
    private static final long AFTER_DONE = 6000, FRAME = 250;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private View pill;
    private TextView text;
    private Bar bar;
    private long doneAt;
    private String shown = "";

    /**
     * Starts it while an update is under way, and leaves it off otherwise (or if it can't draw over apps). The weekly
     * check runs with no screen in front, and Android then refuses a foreground service (a throw, on 12 and later):
     * the pill is a nicety, so that is let go and the Updates row reports instead.
     */
    static void watch(Context c) {
        try {
            if (Updates.busy(Updates.state(c)) && Settings.canDrawOverlays(c)) {
                c.startForegroundService(new Intent(c, UpdateOverlay.class));
            } else {
                c.stopService(new Intent(c, UpdateOverlay.class));
            }
        } catch (RuntimeException refused) {
            AppLog.w("update pill: not allowed in the background: " + refused);
        }
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            org.json.JSONObject o = Updates.state(UpdateOverlay.this);
            String state = o.optString("state"), version = o.optString("version");
            String words;
            int percent = Updates.percent(o);
            if (Updates.busy(o)) {
                doneAt = 0;
                words = Updates.summary(o, "");
                if (Updates.CHECKING.equals(state)) percent = -1;
            } else if (Updates.READY.equals(state)) {
                words = Ui.trf("Install {version}", "version", version);
                percent = 100;
                if (doneAt == 0) doneAt = System.currentTimeMillis();
            } else if (Updates.FAILED.equals(state)) {
                words = Updates.summary(o, "");
                percent = -1;
                if (doneAt == 0) doneAt = System.currentTimeMillis();
            } else {
                stopSelf();   // nothing to say (a check that found nothing, or it was dismissed)
                return;
            }
            String now = words + "|" + percent;
            if (!now.equals(shown)) {
                shown = now;
                text.setText(words);
                bar.setPercent(percent);
                bar.invalidate();
            }
            if (doneAt != 0 && System.currentTimeMillis() - doneAt > AFTER_DONE) {
                stopSelf();
                return;
            }
            handler.postDelayed(this, FRAME);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("update", "Updates", NotificationManager.IMPORTANCE_MIN));
        startForeground(1, new Notification.Builder(this, "update").setSmallIcon(R.drawable.icon)
                .setContentTitle("Free My TV").build());
        Ui.init(this);   // its own process: the font and translations aren't loaded here yet

        float k = getResources().getDisplayMetrics().widthPixels / 1920f;
        float m = 40 * k;
        GradientDrawable glass = new GradientDrawable();
        glass.setColor(0xE61C1C1E);
        glass.setCornerRadius(28 * k);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(Math.round(32 * k), Math.round(20 * k), Math.round(32 * k), Math.round(22 * k));
        column.setBackground(glass);
        text = new TextView(this);
        text.setTypeface(Ui.regular);
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, 25 * k);
        text.setTextColor(0xF2FFFFFF);
        bar = new Bar(this);
        bar.setTrack(0x33FFFFFF, 0xFFFFFFFF);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(Math.round(460 * k), Math.round(8 * k));
        barLp.topMargin = Math.round(14 * k);
        column.addView(text);
        column.addView(bar, barLp);

        WindowManager.LayoutParams layout = new WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
        layout.gravity = Gravity.TOP | Gravity.RIGHT;
        layout.x = Math.round(m);
        layout.y = Math.round(m);
        pill = column;
        getSystemService(WindowManager.class).addView(pill, layout);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        handler.removeCallbacks(tick);
        tick.run();
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(tick);
        if (pill != null) getSystemService(WindowManager.class).removeView(pill);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    /** The pill's bar: a faint track, and the download's part of it. */
    static final class Bar extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private int percent = -1;

        Bar(Context c) {
            super(c);
        }

        void setTrack(int trackColor, int fillColor) {
            track.setColor(trackColor);
            fill.setColor(fillColor);
        }

        void setPercent(int percent) {
            this.percent = percent;
        }

        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), r = h / 2f, w = getWidth();
            box.set(0, 0, w, h);
            c.drawRoundRect(box, r, r, track);
            if (percent < 0) return;   // no size known yet: the words say why
            box.right = Math.max(h, w * Math.min(100, percent) / 100f);
            c.drawRoundRect(box, r, r, fill);
        }
    }
}
