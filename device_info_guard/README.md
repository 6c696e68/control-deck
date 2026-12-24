# Device Info Guard

Safe deep runtime device-info spoof module for KernelSU Next/Magisk-style module managers.

## What it changes

- Applies a runtime `ro.*` profile with `resetprop`.
- Deletes configured runtime prop prefixes, defaulting to `ro.xiaomi.eu.`.
- Backs up original values before the first apply.
- Restores missing props by deleting them again.
- Applies late after `sys.boot_completed=1` to reduce boot risk.

## What it does not change

- No partition writes.
- No `/system`, `/vendor`, `/odm`, `vbmeta`, boot image, NV/EFS, modem, or TEE edits.
- No real IMEI, serial, Widevine, KeyMint, StrongBox, or bootloader state changes.
- Runtime `ro.boot.*` spoof is only what normal Android property readers may see; hardware-backed attestation can still report the real boot state.

## Files on device

- Module: `/data/adb/modules/device_info_guard`
- Data: `/data/adb/device_info_guard`
- Backup: `/data/adb/device_info_guard/backup/original.props`
- Disable rescue: `/data/adb/device_info_guard/disable`
- Optional custom profile: `/data/adb/device_info_guard/profile.props`
- Optional custom delete prefixes: `/data/adb/device_info_guard/delete-prefixes.txt`
- Optional settings override: `/data/adb/device_info_guard/settings.conf`

## Commands

Run from a root shell:

```sh
sh /data/adb/modules/device_info_guard/action.sh status
sh /data/adb/modules/device_info_guard/action.sh backup
sh /data/adb/modules/device_info_guard/action.sh apply
sh /data/adb/modules/device_info_guard/action.sh restore
sh /data/adb/modules/device_info_guard/action.sh disable
sh /data/adb/modules/device_info_guard/action.sh enable
sh /data/adb/modules/device_info_guard/action.sh reset-backup
```

## Rescue

If anything behaves badly:

```sh
su -c 'mkdir -p /data/adb/device_info_guard; touch /data/adb/device_info_guard/disable'
adb reboot
```

On next boot the service skips apply. Run `restore` after the phone is up if needed.

## ROM updates

After changing ROM version, update `profile.props`, run `restore`, then `reset-backup`, then `apply`. Keeping an old backup after a ROM update can restore stale props.
