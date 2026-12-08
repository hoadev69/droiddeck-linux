# DroidDeck Desktop Chroot Edition

Phiên bản DroidDeck tối giản, hiệu năng cao, chuyên biệt cho **Linux Desktop Mode** chạy qua **Chroot (Root / KernelSU)** và cấu hình 100% qua giao diện (Zero-CLI).

---

## 1. Thành phần đã giữ lại
- **Display Server & Compositor**: `WaylandCompositor`, `CompositorHost`, `SurfaceView`, hỗ trợ nhập liệu chuột/bàn phím/cảm ứng & clipboard hai chiều.
- **Audio Bridge**: `PulseAudioComponent` & `DirectAudioRelayComponent` qua UNIX Domain Socket (`/tmp/droiddeck-runtime/PS0`).
- **Desktop Mode & Terminal**: Màn hình điều khiển chính (`MainActivity`), màn hình hiển thị X11/Wayland (`SessionActivity`), Termux Terminal tích hợp (`SessionTerminal`) và trình quản lý/chọn tệp (`FileManagerActivity`, `FilePickerActivity`).
- **Settings UI**: Giao diện `DroidDeckTheme` trực quan, lưu cấu hình qua `SharedPreferences`.

## 2. Thành phần đã loại bỏ
- Toàn bộ **Gaming Mode**, Big Picture UI, thư viện game, Gamepad/Controller overlay & mapper, Quest/VR/Glasses, FrameGen.
- Toàn bộ **Store wrappers** (Steam, Epic, GOG, EA, Ubisoft, BattleNet, Rockstar, Xbox, Amazon, Itch, GameJolt) và Rust store downloaders.
- Toàn bộ **PRoot / NativeGuest / Bwrap / Wine / Proton / FEX / Box64** binaries và scripts.

---

## 3. Hướng dẫn sử dụng nhanh qua UI

1. **Cấp quyền Root / KernelSU**: Đảm bảo thiết bị đã root (KernelSU / Magisk) và cấp quyền `su` cho ứng dụng khi được hỏi.
2. **Cấu hình Rootfs & Môi trường**:
   - Mở **Cài đặt** từ màn hình chính.
   - Nhập hoặc dùng nút **Chọn thư mục** / **Chọn file `.img`** để trỏ tới Rootfs (mặc định `/data/local/linux-desktop`).
   - Đặt **User Linux** (mặc định `user`, không chạy DE bằng `root`) và chọn **Desktop Environment** (`XFCE4`, `LXQt`, hoặc `Custom Command`).
   - Bấm **Kiểm tra Root & Mount** để xác nhận quyền Root và trạng thái Rootfs.
3. **Tối ưu Phần cứng & Android**:
   - Bật **Turnip + Zink** nếu dùng GPU Adreno để tăng tốc đồ họa.
   - Kéo thanh trượt `/dev/shm` (`512MB` – `4GB`), bật/tắt **MIT-SHM** và **Audio UNIX Socket**.
   - Bấm nút **Tắt Phantom Process Killer (1 chạm)** (khuyên dùng trên Android 12+ để tránh bị hệ thống kill tiến trình con).
4. **Khởi chạy & Dừng an toàn**:
   - Bấm **Khởi chạy Desktop** để mount chroot và mở màn hình X11/Wayland.
   - Khi xong, bấm **Dừng** (hoặc **Force Unmount** trong Cài đặt) để kết thúc tiến trình trong rootfs và `umount -lf` theo thứ tự ngược lại, tránh treo phân vùng `/data`.
