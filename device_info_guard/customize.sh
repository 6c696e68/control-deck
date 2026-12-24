#!/system/bin/sh

print_line() {
  if command -v ui_print >/dev/null 2>&1; then
    ui_print "$1"
  else
    printf '%s\n' "$1"
  fi
}

print_line "- DeviceInfoGuard: safe runtime device-info spoof"
print_line "- No partition writes. No IMEI/NV/EFS edits."
print_line "- Data and backup path: /data/adb/device_info_guard"
print_line "- Rescue: create /data/adb/device_info_guard/disable and reboot"
