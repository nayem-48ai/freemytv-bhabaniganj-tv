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

## Extras

`extras/OmniCall-TV-fixed.apk` is the patched OmniCall build that opens on this TV. See `docs/OMNICALL-TV-NOTES.md` for what to change in the OmniCall source to receive background calls on a TV.
