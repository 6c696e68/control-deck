#!/system/bin/sh
# Restart Control Deck daemon if it dies. Does not block Magisk/KSU service.d.
# ponytail: wait on real cmdline; 5s lag if PID reused
(
SVC=/data/adb/modules/roottoggle/service.sh
PIDF=/data/adb/ctrldeck.pid
until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 5; done
while true; do
  pid=$(cat "$PIDF" 2>/dev/null)
  cmd=$(tr '\0' ' ' < /proc/$pid/cmdline 2>/dev/null)
  case $cmd in
    *modules/roottoggle/service.sh*)
      sleep 5
      ;;
    *)
      rm -f "$PIDF"
      [ -f "$SVC" ] || { sleep 5; continue; }
      /data/adb/ksu/bin/busybox sh "$SVC"
      sleep 2
      ;;
  esac
done
) >/dev/null 2>&1 &
exit 0
