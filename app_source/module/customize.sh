#!/system/bin/sh
mkdir -p /data/adb/service.d
cp -f "$MODPATH/99ctrldeck.sh" /data/adb/service.d/99ctrldeck.sh
chmod 755 /data/adb/service.d/99ctrldeck.sh
