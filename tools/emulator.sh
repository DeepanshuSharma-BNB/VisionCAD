#!/usr/bin/env bash
# Intended only for a disposable GitHub-hosted Linux runner.
set -euo pipefail
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$PATH"
export ANDROID_USER_HOME="$HOME/.android"
export ANDROID_EMULATOR_HOME="$HOME/.android"
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p inspection "$ANDROID_AVD_HOME"
package="system-images;android-35;google_apis;x86_64"
sdkmanager "emulator" "$package" > "$RUNNER_TEMP/emulator-install.log"
if ! test -w /dev/kvm; then
    sudo chgrp "$(id -gn)" /dev/kvm
    sudo chmod g+rw /dev/kvm
fi
root="$ANDROID_AVD_HOME/Scanner.avd"
avdmanager create avd --name Scanner --package "$package" --device pixel_6 --path "$root" <<< no
if ! test -s "$ANDROID_AVD_HOME/Scanner.ini"; then
    printf 'avd.ini.encoding=UTF-8\npath=%s\ntarget=android-35\n' "$root" > "$ANDROID_AVD_HOME/Scanner.ini"
fi
sed -i -E '/^(disk.dataPartition.size|hw.lcd.width|hw.lcd.height|hw.lcd.density) *=/d' "$root/config.ini"
cat >> "$root/config.ini" <<'DEVICE'
disk.dataPartition.size=3072M
hw.lcd.width=720
hw.lcd.height=1600
hw.lcd.density=300
DEVICE
adb start-server
emulator @Scanner -gpu swiftshader -memory 2304 -no-boot-anim -no-audio -no-snapshot -no-window \
    -partition-size 3072 -camera-back none -camera-front none > "$RUNNER_TEMP/emulator.log" 2>&1 &
pid=$!
finish() {
    tail -25 "$RUNNER_TEMP/emulator.log"
    timeout 6 adb logcat -d -s VisionTest AndroidRuntime TestRunner | tail -420 || true
    timeout 5 adb emu kill || true
}
trap finish EXIT
for n in {1..95}; do
    sleep 2
    kill -0 "$pid"
    if [[ "$(timeout 4 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; then break; fi
    if [[ "$n" == 95 ]]; then exit 1; fi
done
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
for key in animator_duration_scale window_animation_scale transition_animation_scale; do
    adb shell settings put global "$key" 0
done
app=dev.visioncad.scanner
adb install -r dist/smoke.apk
adb shell am start -W -n "$app/dev.visioncad.MainActivity"
sleep 6
adb shell pidof "$app"
adb exec-out screencap -p > inspection/home.png
# Exercise the release build with the procedural example before installing mock SDKs.
python3 - <<'PY'
import re, subprocess as sp, time, xml.etree.ElementTree as ET
def find(names):
    for attempt in range(18):
        try:
            sp.run(['adb','shell','uiautomator','dump','/sdcard/display.xml'],timeout=10,check=True)
            data=sp.check_output(['adb','exec-out','cat','/sdcard/display.xml'])
            nodes=list(ET.fromstring(data).iter('node'))
            print([n.get('text') for n in nodes if n.get('text')])
            for n in nodes:
                if n.get('text') in names:
                    x,y,r,b=map(int,re.findall('[0-9]+',n.get('bounds')))
                    return str((x+r)//2),str((y+b)//2)
        except (ValueError, ET.ParseError, sp.SubprocessError):
            pass
        time.sleep(2)
    raise RuntimeError(names)
sp.check_call(['adb','shell','input','tap',*find(['Try example'])])
find(['Multi-view scan','AI depth estimate'])
time.sleep(2)
PY
adb exec-out screencap -p > inspection/view.png
adb shell am force-stop "$app"
adb uninstall "$app"
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
timeout 360 adb shell am instrument -w "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee inspection/test.txt
if adb shell run-as "$app" test -s cache/scan.png; then
    adb exec-out run-as "$app" cat cache/scan.png > inspection/scan.png
fi
grep -E '^OK \([1-9][0-9]* tests?\)' inspection/test.txt
