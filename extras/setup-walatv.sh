#!/usr/bin/env bash
# Apply the TV-side WalaTV setup: ad-free activation, promo channel hidden, no auto-play on open,
# and the Netflix button (key 585) mapped to WalaTV in Free My TV's Remote Buttons.
# Run from this repo's root on the phone (Termux/proot Ubuntu) with adb installed.
set -euo pipefail
TV="${TV:-192.168.0.233}"
DIR="$(cd "$(dirname "$0")" && pwd)"

adb connect "$TV:5555" >/dev/null 2>&1 || true
adb -s "$TV:5555" root >/dev/null 2>&1 || true
adb connect "$TV:5555" >/dev/null 2>&1 || true

uid_of() {
  adb -s "$TV:5555" shell "dumpsys package $1 | grep -m1 -oE 'userId=[0-9]+' | cut -d= -f2" | tr -d '\r'
}

WUID=$(uid_of com.walatv.app)
FUID=$(uid_of io.freemytv)
[ -n "$WUID" ] || { echo "WalaTV is not installed"; exit 1; }
[ -n "$FUID" ] || { echo "Free My TV is not installed"; exit 1; }

echo "WalaTV uid=$WUID  Free My TV uid=$FUID"

# 1. Premium activation (ads off). This is read by Activation.plan() -> isConfirmedPaid().
adb -s "$TV:5555" shell "am force-stop com.walatv.app"
adb -s "$TV:5555" push "$DIR/walatv-activation.xml" /data/data/com.walatv.app/shared_prefs/walatv_activation.xml >/dev/null
adb -s "$TV:5555" shell "chown $WUID:$WUID /data/data/com.walatv.app/shared_prefs/walatv_activation.xml; chmod 660 /data/data/com.walatv.app/shared_prefs/walatv_activation.xml"

# 2. Hide the promo channel, stop auto-play on open, and disable auto-fastest link switching.
cd "$DIR"
adb -s "$TV:5555" pull /data/data/com.walatv.app/shared_prefs/walatv.xml walatv.xml.tmp >/dev/null
python3 - <<'PY'
import xml.etree.ElementTree as ET
p = 'walatv.xml.tmp'
tree = ET.parse(p); root = tree.getroot()
for e in list(root.findall('string')):
    n = e.get('name', '')
    if n == 'last_channel_id' or n.startswith(('dead_', 'spd_', 'link_idx_')):
        root.remove(e)
for e in root.findall('boolean'):
    if e.get('name') == 'auto_fastest':
        e.set('value', 'false')
for s in list(root.findall('set')):
    if s.get('name') == 'spd_channels':
        root.remove(s)
for s in root.findall('set'):
    if s.get('name') == 'hidden_channels':
        if not any(x.text == 'WalaTV Promo' for x in s.findall('string')):
            ET.SubElement(s, 'string').text = 'WalaTV Promo'
        break
else:
    s = ET.SubElement(root, 'set'); s.set('name', 'hidden_channels')
    ET.SubElement(s, 'string').text = 'WalaTV Promo'
tree.write(p, encoding='utf-8', xml_declaration=True)
PY
adb -s "$TV:5555" push walatv.xml.tmp /data/data/com.walatv.app/shared_prefs/walatv.xml >/dev/null
adb -s "$TV:5555" shell "chown $WUID:$WUID /data/data/com.walatv.app/shared_prefs/walatv.xml; chmod 660 /data/data/com.walatv.app/shared_prefs/walatv.xml"
rm -f walatv.xml.tmp

# 3. Netflix button -> WalaTV (Free My TV's Remote Buttons, key 585).
adb -s "$TV:5555" push "$DIR/remote-keys.txt" /data/data/io.freemytv/files/remote-keys.txt >/dev/null
adb -s "$TV:5555" shell "chown $FUID:$FUID /data/data/io.freemytv/files/remote-keys.txt; chmod 600 /data/data/io.freemytv/files/remote-keys.txt"

# 4. Make the launcher bind its key-accessibility service.
adb -s "$TV:5555" shell "am force-stop io.freemytv; am start -n io.freemytv/.HomeActivity" >/dev/null 2>&1 || true
adb -s "$TV:5555" shell "am broadcast -a android.intent.action.MY_PACKAGE_REPLACED -n io.freemytv/.HomeReceiver" >/dev/null 2>&1 || true

echo "Done. Press Netflix (or Home then Netflix) on the TV to open WalaTV."
