# Making OmniCall receive background calls on this TV

The stock OmniCall APK crashes on the TV because it asks to become the default dialer (`CHANGE_DEFAULT_DIALER`); this TV has **no Android Telecom service**. The patched APK in `extras/` skips that request, so the UI opens, but incoming calls still need changes.

## Why incoming calls do not show

1. `TelecomCallManager.telecomManager` is null on this TV, so a Telecom `ConnectionService` never receives anything.
2. LAN/SIP invites are handled by `LanCallEngine` / `SipClientEngine` in `OmniCallApplication.onCreate()`. They only listen while the app process is alive. Android can kill the process after you leave the app.
3. `CallNotificationManager` launches `IncomingCallActivity` through a full-screen notification intent. An Android TV has no notification shade/heads-up area, so even a valid full-screen intent is easy to miss.
4. `SipBackgroundService.startOrUpdate()` is called only when `prefs.isLanRegistered` is true — otherwise nothing keeps the listener alive.

## Changes to make in the OmniCall source

- **Add a TV mode** (detect `PackageManager.hasSystemFeature(FEATURE_TELEPHONY)` / no Telecom service, or a build flavour). In TV mode, skip every `TelecomManager`/`RoleManager`/default-dialer call, including `registerSelfManagedSipAccount()` and `placeCall()`. Drive outgoing calls directly through `SipClientEngine` / `LanCallEngine` and `ActiveCallCoordinator`.
- **Always-on foreground service**: start `SipBackgroundService` from `OmniCallApplication` and from a `BOOT_COMPLETED` + `MY_PACKAGE_REPLACED` receiver regardless of `isLanRegistered`. Return `START_STICKY`; re-register the LAN/SIP listener in `onStartCommand`, and acquire a `PowerManager.WakeLock` for the ring.
- **Direct UI launch**: in `handleIncomingLanInvite()` and `handleIncomingSipInvite()`, always `startActivity(Intent(context, IncomingCallActivity::class.java).addFlags(FLAG_ACTIVITY_NEW_TASK or FLAG_ACTIVITY_NO_USER_ACTION))` in TV mode — do not gate it on `shouldLaunchFullScreenIncomingUi()`. Keep the notification too, but the activity is what the user sees on a TV.
- **Make `IncomingCallActivity` reachable**: keep `showWhenLocked`/`turnScreenOn`; use `setContent` with a TV-friendly layout (large focusable Answer/Decline buttons, D-pad focus). `enableEdgeToEdge()` is unnecessary on Android 9.
- **Audio route**: do not use `AudioManager.MODE_IN_CALL` on a TV (no earpiece). Route RTP to the speaker/STREAM_MUSIC or Bluetooth audio, and keep microphone input optional (`RECORD_AUDIO` granted, no USB mic plugged in yet).
- **Battery/optimisations**: declare `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, and ask the user to disable Doze for the app. On a TV you can also set it from a computer: `adb shell dumpsys deviceidle whitelist +com.aistudio.omnicall.voxsip`.
- **Keep-alive**: re-register SIP/LAN on `CONNECTIVITY_ACTION` / `NetworkCallback.onAvailable()` and after `TIME_SET`, since the TV may drop Wi‑Fi during standby.
- **Manifest**: add an exported receiver with `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `ACTION_LOCKED_BOOT_COMPLETED` if you want calls after a cold boot. The current `ScheduledBootReceiver` only re-arms scheduled reminders.

Until these are built, OmniCall's UI works on the TV, but receiving a call requires the app to be open in the foreground.
