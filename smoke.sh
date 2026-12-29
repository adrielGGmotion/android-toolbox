# Opens every tool page of the installed app and looks for crashes.
P=io.github.adrielggmotion.toolbox
timeout 60 adb root; sleep 5; timeout 60 adb wait-for-device; sleep 5
adb install -r "$1"; adb shell dumpsys package $P | grep -E "versionName|versionCode"
adb logcat -c; adb shell am start -W -n $P/.MainActivity | grep -E "Status|TotalTime"; sleep 6
adb shell uiautomator dump /sdcard/w.xml >/dev/null; echo "home shows: $(adb shell cat /sdcard/w.xml | grep -oE 'text="[^"]+"' | head -12 | tr '\n' ' ')"
n=0; k=0; bad=
while read -r id <&3; do
  timeout 20 adb shell am start -W -n $P/.ToolActivity -f 0x10008000 -e tool "$id" >/dev/null; sleep .5; k=$((k+1)); [ $((k%20)) = 0 ] && echo "$k done"
  adb shell dumpsys activity activities | grep -m1 topResumedActivity | grep -q ToolActivity && n=$((n+1)) || bad="$bad $id"
done 3< ids.txt
echo "opened $n of $(wc -l < ids.txt), not opened:${bad:- none}"
adb shell am start -W -n $P/.MainActivity >/dev/null; sleep 2; echo "running: $(adb shell pidof $P)"
c=$(adb logcat -d | grep -c "FATAL EXCEPTION" || true); echo "crashes: $c"; adb logcat -d | grep -A12 "FATAL EXCEPTION" | head -60
[ "$c" = 0 ] && [ -z "$bad" ]
