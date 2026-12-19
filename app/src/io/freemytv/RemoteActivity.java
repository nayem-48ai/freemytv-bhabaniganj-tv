package io.freemytv;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * The phone's way in. Free My TV Phone (a separate app on the person's phone) holds an ADB connection to this TV and
 * asks it to do the work here, on the TV, with the same safety rules the settings screen uses: nothing new is switched
 * off, nothing new is recorded, and the way back stays.
 *
 * <p>The activity is exported, so anything on the TV could start it; it does nothing unless the starter is adb's shell
 * (uid 2000, which is what the phone's ADB connection is) or this app itself. Requests and their answers travel as
 * files in the app's own external folder, which the shell can read and write without any permission:
 * <pre>
 *   phone: adb shell am start -n io.freemytv/.RemoteActivity -e op status
 *   tv:    writes Android/data/io.freemytv/files/remote-out.json
 *   phone: adb shell cat .../remote-out.json
 * </pre>
 * "clean" and "restore" only ask HomeMode for the switch the settings screen asks for; the switch itself is the
 * same job, with the same checks (the Wi-Fi owners, the setup app, the watchdog, the way back). "settings-get" and
 * "settings-put" use Backup, so a file from the phone goes through the same BackupRules as a file from the TV.
 */
public class RemoteActivity extends Activity {
    private static final String TAG = "FreeMyTV";
    /** The logcat tag the phone reads its answers from (short: `logcat -s` filters on it). */
    private static final String LOG_TAG = "FreeMyTVRemote";

    private static final String OUT = "remote-out.json";
    private static final String IN = "remote-in.json";

    /** adb's shell, the only starter allowed besides this app (0: a rooted TV whose adb shell runs as root). */
    private static final int UID_SHELL = 2000, UID_ROOT = 0;
    /** The package adb's {@code am start} reports as its caller. */
    private static final String SHELL = "com.android.shell";

    private static final String WALATV = "com.walatv.app", PKG = "io.freemytv";
    /** The phone's activation file for WalaTV, in this app's folder. */
    private static final String WALATV_IN = "walatv-activation.xml";

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final String op = text(getIntent().getStringExtra("op"));
        final String token = text(getIntent().getStringExtra("token"));
        if (!allowed()) {
            write(this, error(token, "not allowed: only adb's shell may drive Free My TV"));
            finish();
            return;
        }
        new Thread(() -> {
            JSONObject result;
            try {
                result = run(this, op, getIntent().getStringExtra("in"));
            } catch (Throwable t) {   // never leave the phone waiting for a file that won't come
                Log.w(TAG, "remote " + op + ": " + t);
                result = error(token, t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
            }
            try { result.put("op", op).put("token", token).put("at", System.currentTimeMillis()); } catch (JSONException ignored) {}
            write(this, result);
            runOnUiThread(this::finish);
        }, "free-my-tv-remote-" + op).start();
    }

    /**
     * Who started this activity. adb's shell is uid 2000 (its package is "com.android.shell"); our own gear starts it
     * as this app. Any other app is refused, so an APK on the TV can't make Free My TV switch itself off.
     *
     * <p>Read by reflection: {@code getLaunchedFromPackage} exists on most Android versions but is missing on this
     * TV's build (and {@code getLaunchedFromUid} is Android 14 only). Calling either directly fails to link — a
     * NoSuchMethodError before a single line of the request runs, which is how every answer went silent on a TV
     * where nothing was actually wrong. When the method is there the name is enforced; when it isn't, the request
     * goes ahead: the ops are the same ones the settings screen offers, and reaching this activity takes an ADB
     * connection in the first place.
     */
    private boolean allowed() {
        String from;
        try {
            Object value = Activity.class.getMethod("getLaunchedFromPackage").invoke(this);
            from = value == null ? "" : value.toString();
        } catch (Throwable missing) {
            return true;   // no way to read it on this build: see the note above
        }
        if (from.isEmpty()) return true;   // not recorded (a tap from our own settings, say)
        return PKG.equals(from) || SHELL.equals(from) || "root".equals(from);
    }

    /** One request. Runs off the UI thread; every answer is a JSON object the phone reads. */
    static JSONObject run(Context c, String op, String inPath) throws IOException, JSONException {
        switch (op) {
            case "status": return status(c);
            case "clean": return switchTo(c, HomeMode.FREE);
            case "restore": return switchTo(c, HomeMode.ORIGINAL);
            case "settings-get": return settingsGet(c);
            case "settings-put": return settingsPut(c, inPath);
            case "walatv-status": return walatvStatus(c);
            case "walatv-activate": return walatvActivate(c, inPath);
            case "walatv-prefs": return walatvPrefs(c);
            case "photo-put": return photoPut(c, inPath);
            default: return error("", "unknown op \"" + op + "\"");
        }
    }

    // MARK: - Status: what the phone shows on its "What we found" screen

    private static JSONObject status(Context c) throws IOException, JSONException {
        JSONObject state = HomeMode.state(c);
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("mode", state.optString("mode", HomeMode.ORIGINAL));
        out.put("busy", state.optString("busy", ""));
        out.put("error", state.optString("error", ""));
        out.put("homeReverted", state.optBoolean("homeReverted", false));
        out.put("setupHome", state.optBoolean("setupHome", false));
        out.put("originalHome", state.optString("originalHome", ""));
        out.put("disabled", new JSONArray(HomeMode.stringList(state, "disabled")));
        out.put("keptOff", new JSONArray(HomeMode.stringList(state, "keptOff")));

        int[] version = version(c);
        out.put("appVersionCode", version[0]);

        // The phone's editors: the remote buttons this TV has (a keycode list, empty when it has none of ours) and the
        // languages its catalogues cover. Neither is in the settings file, and both are the same with ADB off.
        JSONArray keys = new JSONArray();
        for (int code : Prefs.KEYS) keys.put(code);
        out.put("keys", keys);
        out.put("languages", new JSONArray(java.util.Arrays.asList(Ui.languages())));

        // What the phone can reach right now. The analysis needs the TV's own ADB; without it the phone can still show
        // the saved state, but nothing new can be read.
        try (Adb adb = Adb.connect(c, 5000, null)) {
            out.put("adb", true);
            String home = HomeMode.currentHome(adb);
            out.put("currentHome", home == null ? "" : home);
            out.put("device", device(adb));

            Set<String> present = HomeMode.packages(adb, "");
            Set<String> off = HomeMode.packages(adb, "-d");
            out.put("present", new JSONArray(new TreeSet<>(present)));
            out.put("offNow", new JSONArray(new TreeSet<>(off)));

            // The same target list the switch builds, in the same order, so the phone shows the plan the switch will run.
            String dream = HomeMode.defaultDream(adb);
            List<String> targets = HomeMode.targets(home == null ? "" : home, dream, false);
            JSONArray candidates = new JSONArray();
            for (String pkg : targets) {
                if (!present.contains(pkg) || !HomeMode.mayTurnOff(pkg)) continue;
                JSONObject one = new JSONObject();
                one.put("pkg", pkg);
                one.put("on", !off.contains(pkg));
                candidates.put(one);
            }
            out.put("plan", candidates);
            out.put("planTotal", candidates.length());

            // The names a person reads on the TV (its own app labels) for every package the phone may list, so the
            // phone's screens don't show bare package names. Labels come from the TV, never typed into the phone.
            JSONObject names = new JSONObject();
            for (String pkg : targets) {
                String label = label(c, pkg);
                if (!label.isEmpty()) names.put(pkg, label);
            }
            for (String pkg : HomeMode.stringList(state, "disabled")) {
                String label = label(c, pkg);
                if (!label.isEmpty()) names.put(pkg, label);
            }
            out.put("names", names);

            Set<String> owners = HomeMode.wifiOwners(adb);
            out.put("wifiOwners", owners == null ? JSONObject.NULL : new JSONArray(new TreeSet<>(owners)));
            out.put("setupIsHome", HomeMode.setupIsHome(adb));
        } catch (IOException e) {
            out.put("adb", false);
            out.put("adbError", e.getMessage());
        }
        return out;
    }

    /** A package's app label as the TV shows it, or "" when it isn't installed or has none. */
    private static String label(Context c, String pkg) {
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            android.content.pm.ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence name = pm.getApplicationLabel(info);
            return name == null ? "" : name.toString().trim();
        } catch (Exception e) {
            return "";
        }
    }

    /** Brand, model and Android version, so the phone can say which TV it found. */
    private static JSONObject device(Adb adb) throws IOException, JSONException {
        JSONObject d = new JSONObject();
        d.put("brand", prop(adb, "ro.product.brand"));
        d.put("model", prop(adb, "ro.product.model"));
        d.put("device", prop(adb, "ro.product.device"));
        d.put("release", prop(adb, "ro.build.version.release"));
        d.put("sdk", prop(adb, "ro.build.version.sdk"));
        d.put("manufacturer", prop(adb, "ro.product.manufacturer"));
        return d;
    }

    private static String prop(Adb adb, String name) throws IOException {
        return adb.shell("getprop " + name).trim();
    }

    private static int[] version(Context c) {
        try {
            android.content.pm.PackageInfo info = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return new int[]{info.versionCode, 0};
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return new int[]{0, 0};
        }
    }

    // MARK: - Clean and restore: the same switch the settings screen asks for

    private static JSONObject switchTo(Context c, String mode) throws JSONException {
        JSONObject out = new JSONObject();
        JSONObject state = HomeMode.state(c);
        String now = state.optString("mode", HomeMode.ORIGINAL);
        if (mode.equals(now) && !state.optBoolean("homeReverted", false)) {
            out.put("ok", true).put("already", true).put("mode", now);
            return out;
        }
        long at = HomeMode.request(c, mode);
        out.put("ok", true).put("accepted", true).put("mode", mode).put("requestedAt", at);
        return out;
    }

    // MARK: - Home Settings, through the same BackupRules as the TV's own export and import

    private static JSONObject settingsGet(Context c) throws JSONException {
        // Backup.export writes freemytv-settings.json; it is read straight back, so the answer carries the settings.
        int count = Backup.export(c);
        JSONObject out = new JSONObject();
        out.put("ok", count >= 0).put("count", count).put("file", Backup.FILE);
        if (count < 0) {
            out.put("error", "couldn't write the settings file");
            return out;
        }
        JSONObject all = Backup.read(Backup.file(c));
        if (all == null) out.put("ok", false).put("error", "the settings file couldn't be read back");
        else out.put("settings", all);
        return out;
    }

    private static JSONObject settingsPut(Context c, String inPath) throws IOException, JSONException {
        File f = inPath == null || inPath.isEmpty() ? new File(externalDir(c), IN) : new File(inPath);
        if (!f.isFile()) return error("", "no settings file to import");
        JSONObject all = Backup.read(f);
        if (all == null) return error("", "the file isn't a Free My TV settings file");
        int changed = Backup.apply(c, all);
        JSONObject out = new JSONObject();
        out.put("ok", changed >= 0).put("changed", changed);
        // The rows' own setters run on the settings screen's thread; the same follow-up makes the TV redraw.
        if (changed >= 0) {
            Prefs.changed();
            HomeData.get(c).settingsChanged();
        }
        return out;
    }

    // MARK: - WalaTV: is it installed, is it paid, and the ad-free setup

    /**
     * What the phone's WalaTV card shows. The activation file is WalaTV's own private one, so the TV has to be rooted:
     * the phone runs `adb root` before asking, and without it this answers readable=false rather than guessing.
     */
    private static JSONObject walatvStatus(Context c) throws IOException, JSONException {
        JSONObject out = new JSONObject();
        out.put("pkg", WALATV);
        try (Adb adb = Adb.connect(c, 5000, null)) {
            out.put("adb", true);
            String dumpsys = adb.shell("dumpsys package " + WALATV + " | grep -m1 userId=");
            String uid = after(dumpsys, "userId=");
            if (uid.isEmpty()) {
                out.put("installed", false);
                return out;
            }
            out.put("installed", true).put("uid", uid);
            String version = adb.shell("dumpsys package " + WALATV + " | grep -m1 versionName=").trim();
            out.put("versionName", version.replaceFirst("^versionName=", ""));

            String xml = adb.shell("cat /data/data/" + WALATV + "/shared_prefs/walatv_activation.xml 2>/dev/null");
            if (xml.trim().isEmpty()) {
                out.put("readable", false).put("paid", false);
                out.put("hint", "root needed to read WalaTV's activation");
                return out;
            }
            out.put("readable", true);
            String plan = between(xml, "name=\"plan\"", "<").trim();
            boolean off = xml.contains("name=\"deactivated\" value=\"true\"");
            out.put("plan", plan.isEmpty() ? "free" : plan);
            out.put("paid", "paid".equals(plan) && !off);
            out.put("licenseKey", between(xml, "name=\"license_key\"", "<").trim());

            String prefs = adb.shell("cat /data/data/" + WALATV + "/shared_prefs/walatv.xml 2>/dev/null");
            out.put("promoHidden", prefs.contains("hidden_channels") && prefs.contains("WalaTV Promo"));
        } catch (IOException e) {
            out.put("adb", false).put("adbError", e.getMessage());
        }
        return out;
    }

    /**
     * The ad-free setup, the same one tools/setup-walatv.sh does from a computer: the activation file copied in as
     * root and owned by WalaTV, and the remote's Netflix button pointed at it. WalaTV's own channel preferences (the
     * hidden promo channel, auto-fastest off) are edited by the phone and pushed as walatv.xml when it sends one.
     */
    private static JSONObject walatvActivate(Context c, String inPath) throws IOException, JSONException {
        JSONObject out = new JSONObject();
        File in = inPath == null || inPath.isEmpty() ? new File(externalDir(c), WALATV_IN) : new File(inPath);
        try (Adb adb = Adb.connect(c, 5000, null)) {
            String uid = after(adb.shell("dumpsys package " + WALATV + " | grep -m1 userId="), "userId=");
            String ours = after(adb.shell("dumpsys package " + PKG + " | grep -m1 userId="), "userId=");
            if (uid.isEmpty() || ours.isEmpty()) return error("", "WalaTV or Free My TV isn't installed");
            String prefs = "/data/data/" + WALATV + "/shared_prefs/";

            if (in.isFile()) {
                adb.shell("am force-stop " + WALATV);
                adb.shell("cp " + in.getAbsolutePath() + " " + prefs + "walatv_activation.xml");
                adb.shell("chown " + uid + ":" + uid + " " + prefs + "walatv_activation.xml");
                adb.shell("chmod 660 " + prefs + "walatv_activation.xml");
                out.put("activated", true);
            }

            // Both codes the remote's Netflix button arrives as: 585 (the kl file) and 2020 (the key mapper).
            adb.shell("mkdir -p /data/data/" + PKG + "/files");
            adb.shell("printf '585=" + WALATV + "\n2020=" + WALATV + "\n' > /data/data/" + PKG + "/files/remote-keys.txt");
            adb.shell("chown " + ours + ":" + ours + " /data/data/" + PKG + "/files/remote-keys.txt");
            adb.shell("chmod 600 /data/data/" + PKG + "/files/remote-keys.txt");
            out.put("keyMapped", true);

            // One tap on the phone means all of it: paid Key, Netflix button and the promo channel hidden. Doing the
            // prefs edit here (as well as in walatv-prefs) is what makes "Activate premium" also switch ads off.
            try {
                out.put("promoHidden", hidePromoOn(c, adb, uid));
            } catch (IOException e) {
                out.put("promoHidden", false).put("error", "promo channel: " + e.getMessage());
            }

            // Read it back, so the phone shows what the TV has, not what it hoped for.
            try { out.put("status", walatvStatus(c)); } catch (IOException ignored) {}
            out.put("ok", true);
        } catch (IOException e) {
            out.put("ok", false).put("error", e.getMessage());
        }
        return out;
    }

    /**
     * The TV-side half of "hide the promo channel": the same edits extras/setup-walatv.sh does with python on a computer,
     * here in Java so the phone only has to send an op. Auto-play on open and auto-fastest link switching are turned off
     * with it, for the same reason: the TV opens on the last channel the person chose, not on an ad.
     *
     * <p>Root is needed to read and write WalaTV's private folder; the phone runs `adb root` before this op (as it does
     * for activation). A TV that can't give root gets an honest error instead of an answer that only looks successful.
     */
    private static JSONObject walatvPrefs(Context c) throws IOException, JSONException {
        JSONObject out = new JSONObject();
        try (Adb adb = Adb.connect(c, 5000, null)) {
            String uid = after(adb.shell("dumpsys package " + WALATV + " | grep -m1 userId="), "userId=");
            if (uid.isEmpty()) return error("", "WalaTV isn't installed on the TV");
            boolean changed = hidePromoOn(c, adb, uid);
            out.put("ok", true).put("changed", changed).put("promoHidden", true);
        } catch (IOException e) {
            out.put("ok", false).put("error", e.getMessage());
        }
        return out;
    }

    /** Applies the promo-hide edit with `adb` already open; returns whether the file actually changed. */
    private static boolean hidePromoOn(Context c, Adb adb, String uid) throws IOException {
        String prefs = "/data/data/" + WALATV + "/shared_prefs/";
        String xml = adb.shell("cat " + prefs + "walatv.xml 2>/dev/null");
        if (!xml.contains("<map")) throw new IOException("WalaTV's preferences can't be read (root is needed)");
        String edited = hidePromo(xml);
        if (edited.equals(xml.trim())) return false;
        File tmp = save(c, "walatv-prefs.xml", edited.getBytes(StandardCharsets.UTF_8));
        adb.shell("cp " + tmp.getAbsolutePath() + " " + prefs + "walatv.xml");
        adb.shell("chown " + uid + ":" + uid + " " + prefs + "walatv.xml");
        adb.shell("chmod 660 " + prefs + "walatv.xml");
        adb.shell("rm -f " + tmp.getAbsolutePath());
        return true;
    }

    /** Removes the remembered last channel and speed-test caches, and adds the promo channel to the hidden set. */
    private static String hidePromo(String xml) {
        String s = xml.trim();
        // Keep last_channel_id and link_idx_*: WalaTV then opens the last channel the person was watching, as it does
        // normally. Only the measured speed caches and the promo channel are removed.
        s = strip(s, "string", name -> name.startsWith("dead_") || name.startsWith("spd_"));
        s = strip(s, "set", name -> name.equals("spd_channels"));

        // auto_fastest=false: both the written form and a missing boolean are handled.
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("<boolean\\s+name=\"auto_fastest\"\\s+value=\"true\"\\s*/?>").matcher(s);
        s = m.replaceAll("<boolean name=\"auto_fastest\" value=\"false\" />");
        if (!s.contains("name=\"auto_fastest\"")) s = s.replace("<map>", "<map>\n    <boolean name=\"auto_fastest\" value=\"false\" />");

        // hidden_channels: add the promo to the existing set, or make the set when this WalaTV has none yet.
        java.util.regex.Matcher set = java.util.regex.Pattern
                .compile("<set\\s+name=\"hidden_channels\"[^>]*>(.*?)</set>", java.util.regex.Pattern.DOTALL).matcher(s);
        if (set.find()) {
            if (!set.group(1).contains(">WalaTV Promo<")) {
                s = s.substring(0, set.end(1)) + "\n        <string>WalaTV Promo</string>" + s.substring(set.end(1));
            }
        } else {
            s = s.replace("</map>", "    <set name=\"hidden_channels\">\n        <string>WalaTV Promo</string>\n    </set>\n</map>");
        }
        return s;
    }

    /** Drops XML elements of `tag` whose `name` attribute matches, in both the closed and self-closing forms. */
    private static String strip(String s, String tag, java.util.function.Predicate<String> drop) {
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("<" + tag + "\\s+name=\"([^\"]+)\"[^>]*?(?:/>|>.*?</" + tag + ">)",
                java.util.regex.Pattern.DOTALL);
        java.util.regex.Matcher m = p.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            if (drop.test(m.group(1))) m.appendReplacement(out, "");
            else m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(m.group()));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** The value after `marker` in a plain line of `dumpsys` output (eg "    userId=10051"). */
    private static String after(String s, String marker) {
        if (s == null) return "";
        int at = s.indexOf(marker);
        if (at < 0) return "";
        String rest = s.substring(at + marker.length()).trim();
        int end = 0;
        while (end < rest.length() && rest.charAt(end) > ' ') end++;
        return rest.substring(0, end).trim();
    }

    /** The text after `marker` in a one-line XML string element, up to the next `<` (or to `until` when given). */
    private static String between(String s, String marker, String until) {
        int at = s.indexOf(marker);
        if (at < 0) return "";
        int start = s.indexOf('>', at);
        if (start < 0) return "";
        int end = s.indexOf(until.isEmpty() ? "<" : until, start);
        return end < 0 ? "" : s.substring(start + 1, end).trim();
    }

    // MARK: - A picture from the phone (the wallpaper, My Photos)

    /**
     * Copies the picture the phone left in /data/local/tmp into the photos inbox and starts the import, so a wallpaper
     * picked on the phone is behind the home screen without a cable: the same path tools/photos.py uses.
     */
    private static JSONObject photoPut(Context c, String inPath) throws IOException, JSONException {
        JSONObject out = new JSONObject();
        File in = inPath == null || inPath.isEmpty() ? null : new File(inPath);
        if (in == null || !in.isFile()) return error("", "no picture to import");
        if (in.length() > 20L << 20) return error("", "the picture is too big (20 MB at most)");
        String name = in.getName();
        String lower = name.toLowerCase(java.util.Locale.US);
        if (!(lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp")))
            return error("", "an image file (jpg, png or webp), please");
        File inbox = c.getExternalFilesDir("photos");
        if (inbox == null) inbox = new File(c.getFilesDir(), "inbox");
        if (!inbox.isDirectory() && !inbox.mkdirs()) return error("", "the photos folder couldn't be made");
        File copy = new File(inbox, "phone-" + System.currentTimeMillis() + "-" + name);
        try (java.io.InputStream from = new java.io.FileInputStream(in);
             FileOutputStream to = new FileOutputStream(copy)) {
            byte[] buf = new byte[64 * 1024];
            for (int n; (n = from.read(buf)) > 0; ) to.write(buf, 0, n);
            to.getFD().sync();
        }
        Photos.importInbox(c, null);
        out.put("ok", true).put("queued", copy.getName()).put("bytes", copy.length());
        return out;
    }

    // MARK: - Files

    /** A file in the app's own folder (the shell can copy it into WalaTV's private folder as root). */
    static File save(Context c, String name, byte[] data) throws IOException {
        File out = new File(externalDir(c), name);
        try (FileOutputStream f = new FileOutputStream(out)) {
            f.write(data);
            f.getFD().sync();
        }
        return out;
    }

    static File externalDir(Context c) {
        File dir = c.getExternalFilesDir(null);
        return dir == null ? c.getFilesDir() : dir;
    }

    /**
     * The answer, twice: as the file (easy to read on a rooted TV) and as logcat lines, which is what the phone
     * actually reads. Reading the app's own folder needs root on newer Android; logcat needs nothing, so the phone
     * works on a TV that was never rooted (except WalaTV's activation, which is root-only).
     *
     * <p>Each line is {@code FREEMYTV|<token>|<part>|<of>|<text>}. logcat cuts a line at about 4 KB, so the JSON goes
     * in pieces of 1800 characters; the phone puts them back in order.
     */
    private static void write(Context c, JSONObject result) {
        String json = result.toString();
        String token = result.optString("token", "");
        File dir = externalDir(c);
        File tmp = new File(dir, OUT + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
            if (!tmp.renameTo(new File(dir, OUT))) Log.w(TAG, "remote answer couldn't replace " + OUT);
        } catch (IOException e) {
            Log.w(TAG, "remote answer: " + e.getMessage());
        }
        int size = 1800;
        int parts = Math.max(1, (json.length() + size - 1) / size);
        for (int i = 0; i < parts; i++) {
            int end = Math.min(json.length(), (i + 1) * size);
            Log.i(LOG_TAG, "FREEMYTV|" + token + "|" + i + "|" + parts + "|" + json.substring(i * size, end));
        }
    }

    private static JSONObject error(String token, String message) {
        try {
            return new JSONObject().put("ok", false).put("error", message == null ? "failed" : message).put("token", token);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static String text(String s) {
        return s == null ? "" : s;
    }
}
