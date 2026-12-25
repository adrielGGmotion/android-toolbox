# Android Toolbox listens to the volume buttons here, outside the app, so it still works when the app or a cover is stuck.
# It sleeps until a volume button is pressed. $1 is the app, $2 the other patterns it wants to know about, like ",DU,UD,". $3 is the app's file.
app=$1; want=$2; apk=$3; dir=/data/local/tmp
[ -n "$(getprop ro.product.cpu.abilist64)" ] && size=24 || size=16

read_keys() {
  exec 3<"$1" || return
  # One event at a time: dd waits until it has all that it asked for.
  while set -- $(dd bs=$size count=1 <&3 2>/dev/null | od -An -v -tu4 -w$size) && [ $# -gt 3 ]; do
    if [ $size = 24 ]; then us=$3 key=$5 down=$6; else us=$2 key=$3 down=$4; fi
    [ "$down" = 1 ] || continue
    case $key in 7536641) k=U;; 7471105) k=D;; *) continue;; esac
    echo "$k $(( ($1 % 100000) * 1000 + us / 1000 ))"
  done
}

buzz() { cmd vibrator_manager synced -f oneshot "$1" >/dev/null 2>&1 || cmd vibrator vibrate -f "$1" toolbox >/dev/null 2>&1; }

# If the app was removed, put the old values back and leave.
check() {
  [ -z "$apk" ] || [ -e "$apk" ] && return
  apk= # After an update the file has a new name. The app starts a new listener by itself.
  pm path "$app" >/dev/null 2>&1 && return
  [ -f $dir/android_toolbox.undo ] && sh $dir/android_toolbox.undo
  settings delete global android_toolbox_rescue >/dev/null 2>&1
  rm -f $dir/android_toolbox.*
  exit
}

rescue() {
  buzz 250
  # Into a file: a pipe would stay open inside Android for as long as the app hangs.
  timeout 5 cmd activity broadcast -f 0x10000020 -n "$app/.KeyReceiver" --es keys rescue >$dir/android_toolbox.said 2>/dev/null
  grep -q 'data="done' $dir/android_toolbox.said && return
  # The app didn't answer in time. Stop it, put the phone's own values back, and let it start clean.
  settings put global android_toolbox_rescue "$(date +%s)"
  am force-stop "$app"
  pkill -f "$app:shell"
  [ -f $dir/android_toolbox.undo ] && sh $dir/android_toolbox.undo
  am start -n "$app/.MainActivity" >/dev/null 2>&1
  buzz 600
}

for d in $(getevent -lp 2>/dev/null | awk '/^add device/ {n=$4} /KEY_VOLUME(UP|DOWN)/ {if (n != l) print n; l=n}'); do read_keys "$d" & done | {
  keys=; last=0; wait=
  while :; do
    if [ -n "$wait" ]; then
      # A pause after the last press ends a pattern. The rescue doesn't wait for one.
      if ! read -r -t 0.6 k t; then
        case $want in *",$keys,"*) cmd activity broadcast -f 0x10000020 -n "$app/.KeyReceiver" --es keys "$keys" >/dev/null 2>&1 & ;; esac
        wait=; check; continue
      fi
    else read -r k t || exit; fi
    # The kernel stamps every press, so a busy phone can be slow here and still count right.
    gap=$((t - last)); last=$t
    if [ $gap -lt 0 ] || [ $gap -gt 700 ]; then keys=; fi
    keys=$keys$k; wait=1
    [ ${#keys} -gt 8 ] && keys=${keys#?}
    case $keys in *UUDU) keys=; wait=; rescue;; esac
  done
}
