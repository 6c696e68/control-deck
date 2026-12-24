# Control Deck

App Android native và module KernelSU để quản lý thiết bị root của chính bạn: ẩn app quản lý root, ẩn dấu vết ROM, tắt gỡ lỗi USB, bank mode và quản lý keybox.

- Giao diện Material You, sáng và tối, tiếng Việt. Không WebView, không thư viện ngoài, APK khoảng 130 KB.
- App chỉ hiển thị trạng thái do daemon root đọc lại từ máy.

## Yêu cầu

- Android 14 trở lên, KernelSU Next.
- Phần keybox cần module dùng `/data/adb/tricky_store`.
- Viết cho Xiaomi 15 (dada), HyperOS 3, Android 16. Máy hoặc ROM khác: sửa `FPS` và `ro.build.description` trong `app_source/module/service.sh` cho khớp ROM trước khi cài.

## Cài

1. Cài `modules/08_RootTools_app.zip` trong KernelSU Next Manager.
2. Khởi động lại máy. Module tự cài app Control Deck.
3. Cấp quyền root cho Control Deck trong KernelSU Next Manager.

Bấm "Chuẩn bị" hoặc bật bank mode sẽ tắt gỡ lỗi USB, nên ADB sẽ ngắt.

## Tự build

Cần JDK 17, Android SDK build-tools 36.0.0 và platform android-36. Khoá ký không nằm trong repo, hãy tạo khoá riêng một lần:

```sh
keytool -genkeypair -keystore app_source/debug.keystore -storepass android -keypass android \
  -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname CN=debug
sh app_source/build.sh
sh app_source/tests/run.sh
```

Bản tự build có chữ ký khác, nên phải gỡ app Control Deck cũ trước khi cài đè.

## Module đi kèm

### `device_info_guard`

Module KernelSU/Magisk tự viết, đổi profile `ro.*` lúc chạy bằng `resetprop`, có sao lưu giá trị gốc, khôi phục, và cơ chế cứu hộ. Không ghi partition, không sửa IMEI/serial/TEE/boot — xem `device_info_guard/README.md`.

## Tình trạng

Bản này đã thử các luồng chính trên máy ảo Android 16 (một số phần giả lập). Chưa thử xong trên máy thật. Dùng thì tự chịu rủi ro và nên có cách cứu máy khi bootloop.
