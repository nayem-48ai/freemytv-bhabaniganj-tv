# Free My TV — custom build for the Bhabaniganj TV

This is a modified copy of [simbasjungles/free-my-tv](https://github.com/simbasjungles/free-my-tv), built for a HiSilicon `hi352l` Android 9 TV at `192.168.0.233`. It keeps the launcher ad-free and adds the changes below.

## Installed on the TV

- Package: `io.freemytv`, version 2.0 (**Free My TV**), still the default home screen.
- `FreeMyTV.apk` in this repo is the exact installed build, signed with `freemytv.keystore` here. Installing with `adb install -r` keeps your settings.
- `freemytv-settings.json` is the last export from Home Settings → Export settings (25 choices). Import it on the TV with:

```
python3 tools/settings.py 192.168.0.233 push freemytv-settings.json
```

## Changes from upstream

| File | What changed |
| --- | --- |
| `config.properties` | Location `24.64173, 88.77792`, city `Bhabaniganj`, region `BD`, language `en`, temperature `C`. No API keys are stored. |
| `app/assets/wallpaper.png`, `HomeView.java` | Static crescent-moon Islamic wallpaper drawn behind the home screen. No video decoder: the TV's decoder used a full CPU core for any video, so the live-video wallpaper was removed. This image costs no extra CPU. |
| `HomeView.java` | Light theme: the **main clock is bright orange** (`#FF9500`); date, weather, quotes, coin values and the small clock use a **deeper orange** (`#C56A00`). Dark theme is unchanged. |
| `HomeApps.java`, `SettingsActivity.java` | Three extra **top buttons**: **Network** (opens the TV's Wi‑Fi/Ethernet/tether screen), **Source** (`com.vstv.input/.MainActivity`) and **Media Center** (`com.vstv.mediacenterhis/.FileBrowser`). They can be enabled/reordered in Home Settings → Top Buttons. |
| `HomeData.java`, `Prefs.java`, `BackupRules.java`, `SettingsActivity.java` | **Local currency rate**: `1$= 124.7 BDT` appears in the quotes row. Fetched from `https://open.er-api.com/v6/latest/USD`, cached, refreshed every minute while the home screen is visible. Home Settings → **Local rate (USD/BDT)** turns it on/off; the choice is exported with the settings. |

The earlier live-video wallpaper experiment was fully reverted — no `VideoWallpaper` class and no video file remain.

## Building

Needs JDK 17 and Android SDK build-tools 34 + platform android-34. On this ARM phone the Google SDK binaries are x86-64, so `build-tv.sh` points the build at ARM-native `aapt2`/`zipalign` while using the Java-based `d8`/`apksigner`:

```
./build-tv.sh
```

The build uses `freemytv.keystore` (password `freemytv`) — keep it so future installs keep the same signature and your settings.

```
adb connect 192.168.0.233:5555
adb install -r FreeMyTV.apk
```

Going back to the factory home screen: Free My TV → Home Screen → Original.

## WalaTV on this TV

`extras/WalaTV.apk` is the unmodified app from `https://walatv.top/` (v1.40.0, `com.walatv.app`), installed on the TV. Keeping the original APK means the app's own update check and channel refresh keep working.

Applied on the TV (re-apply any time with `bash extras/setup-walatv.sh`):

- **No ads:** `walatv_activation.xml` sets `plan=paid` / `activated=true`. The app's `isConfirmedPaid()` then turns ads off. This is a local activation only — no payment was made and nothing was modified in the APK.
- **Promo channel hidden:** `WalaTV Promo` is added to the app's `hidden_channels`, so the list starts at Somoy TV and the count drops from 600 to 599/589 depending on the server's channel list.
- **Opens to the channel list:** `last_channel_id` is cleared, so opening the app no longer auto-plays a channel.
- **Fewer black/audio-only streams:** `auto_fastest` is off and stale link-speed/dead-link data is cleared, so the app uses the selected link instead of switching to a fast but broken one.
- The app's channel data is on the TV only; refreshing channels from the server still works.

## Netflix button → WalaTV

Patched Free My TV to support this TV's remote vendor key (`VS_APP_NETFLIX`, keycode **585**, from `Vendor_0001_Product_0001.kl`):

- `RemoteKeys.java`: `HIDPT` detection and `KEY_HIDPT_NETFLIX = 585`, added to `supported()`.
- `Prefs.java`: key 585 is a configurable Remote Button whose default app is `com.walatv.app`.
- `SettingsActivity.java`: the row is labelled "Netflix button (WalaTV)" under Home Settings → Remote Buttons.
- `HomeMode.java`: keeps the key-accessibility service on in Free My TV mode so the button can work outside the launcher too.

The mapping itself lives on the TV in `/data/data/io.freemytv/files/remote-keys.txt` (`585=com.walatv.app`) and is included as `extras/remote-keys.txt`. After installing the launcher, the accessibility service is enabled by the package-replaced broadcast; a TV reboot may be needed once for the system to bind it. On the Free My TV home screen the button works immediately. On this firmware, injected keys are not delivered to the accessibility key filter inside other apps, so the behaviour of a physical remote press there should be checked on the TV.

`extras/FreeMyTV.apk` is the exact installed launcher build, signed with `freemytv.keystore` (not committed — keep it safe so future installs keep the same signature and your settings).

## Extras

`extras/OmniCall-TV-fixed.apk` is the patched OmniCall build that opens on this TV. See `docs/OMNICALL-TV-NOTES.md` for what to change in the OmniCall source to receive background calls on a TV.
