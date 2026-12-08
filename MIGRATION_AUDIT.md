# MIGRATION AUDIT — DroidDeck Desktop Chroot Edition

Bản kiểm toán mã nguồn phục vụ quá trình chuyển đổi `droiddeck-linux` thành ứng dụng **Desktop Mode + Root/KernelSU Chroot** tối giản, hiệu năng cao, cấu hình 100% qua UI (Zero-CLI).

---

## 1. [KEEP] Thành phần giữ lại (Display, Audio, Core UI, Settings)

### Display Server & Compositor
- `app/src/main/java/com/droiddeck/launcher/wayland/WaylandCompositor.java` — Native Wayland/X11 compositor bridge.
- `app/src/main/java/com/droiddeck/launcher/wayland/CompositorHost.kt` — Quản lý vòng đời compositor & SurfaceView.
- `app/src/main/java/com/droiddeck/launcher/wayland/HdrSupport.kt` — Hỗ trợ hiển thị HDR.
- `app/src/main/cpp/waylandcomp/` — Native Wayland compositor (`CMakeLists.txt`).
- `app/src/main/cpp/termux/` & `app/src/main/cpp/sdnative/` — Native helpers cho terminal & storage.
- `app/src/main/assets/wayland/` — Keymap XKB (`keymap.xkb`).
- `app/src/main/jniLibs/arm64-v8a/libwayland-server.so`, `libffi.so`, `libltdl.so`.

### Audio Bridge
- `app/src/main/java/com/droiddeck/launcher/audio/PulseAudioComponent.java` — PulseAudio UNIX Domain Socket server.
- `app/src/main/java/com/droiddeck/launcher/audio/DirectAudioRelayComponent.java` & `DirectAudioTiming.kt` — Relay âm thanh độ trễ thấp.
- `app/src/main/assets/pulseaudio.tzst` & `app/src/main/jniLibs/arm64-v8a/libpulse*.so`, `libsndfile.so`, `libdirectaudiorelay.so`.

### Desktop Mode UI, Terminal & Settings UI
- `app/src/main/java/com/droiddeck/launcher/App.kt` — Application entry point (giữ tối giản).
- `app/src/main/java/com/droiddeck/launcher/ui/` (nhóm theme, dialog, desktop controls, settings):
  - Phong cách thiết kế Material 3 / DroidDeck dark theme, palette, typography, components.
  - `DesktopPage.kt` — Màn hình điều khiển Desktop Mode (nâng cấp thành màn hình chính).
  - Màn hình Settings UI (nâng cấp thành cấu hình Chroot, GPU Turnip+Zink, `/dev/shm`, MIT-SHM, Audio Socket, Phantom Process Killer).
- `app/src/main/java/com/droiddeck/launcher/session/SessionTerminal.kt` — Termux terminal view tích hợp.
- `app/src/main/java/com/droiddeck/launcher/files/` — FileManager / FilePicker (hỗ trợ chọn đường dẫn Rootfs / `.img` qua UI).
- `app/src/main/java/com/droiddeck/launcher/core/` — Các tiện ích cốt lõi (`FileUtils`, `AppLanguage`, v.v.).
- `app/src/main/java/com/droiddeck/launcher/input/` (nhóm desktop): `KeyboardHost.kt`, `SessionClipboard.kt`, `SessionTextInput.kt`, `UsbMouse.kt`, `TwoFingerGestures.kt`, `ScrollTouchGestures.kt`, `PointerSpace.kt`.

---

## 2. [REMOVE] Thành phần loại bỏ (Gaming, Handheld, Stores, XR, PRoot)

### Gaming Stores, Launchers & Wrappers
- `app/src/main/java/com/droiddeck/launcher/stores/` — Toàn bộ Steam, Epic, GOG, EA, Ubisoft, BattleNet, Rockstar, Xbox, Amazon, Itch, GameJolt, CloudSaves.
- `app/src/main/java/com/droiddeck/launcher/store/` — Flathub/Game store client.
- `app/src/main/java/com/droiddeck/launcher/frontend/` — Game library scanner, AddedGames, GameFileSync, AutoComponents.
- `app/src/main/rust/stores/` — Rust store downloaders (`libdroiddeckstores.so`) & task `buildRustStores`.
- `app/src/main/resources/{ea,rockstar}/`, `app/src/main/assets/{xcloud,steam-startup,desktop-removal,calibration}/`.
- `app/src/main/java/com/droiddeck/launcher/{HomeActivity,HomeApp,HomeFolders,HomeHidden,HomeIcons,HomePins,HomeWidgets,PinRequestActivity,DeviceCodeActivity,PairingGuideActivity,ComponentsMenu,DeckyMenu,ProtonMenu,UpdatesMenu,MaliAutoRoute}.kt`.
- `shortcuts/` module (hoặc giữ tách biệt nếu không cần thiết cho Desktop Mode).

### Gamepad / Controller / XR / Glasses / Framegen / Wine / Proton
- `app/src/main/java/com/droiddeck/launcher/glasses/` & `handtracking/` & `QuestXrActivity.kt` & `QuestSteamVrWatch.kt`.
- `app/src/main/java/com/droiddeck/launcher/playback/`, `sync/`, `wallpaper/`, `agent/`, `lab/`, `hud/`.
- `app/src/main/java/com/droiddeck/launcher/input/` (nhóm gaming): `PadBridge.java`, `SteamTouch*`, `JoyCon*`, `RedMagicAirTriggers.kt`, `OnScreenControls.kt`, `OnScreenLayout.kt`, `LegacyGamepadLayout.kt`, `VrControllers.kt`, `InputLibrary*`, `InputRouter.kt`, `TritonInputRouter.kt`, `ShortcutsRelay.kt`.
- `app/src/main/cpp/{fakeinput_steam.cpp,questxr,viture,framegen,thirdparty/dxbc,ddexec,gpuclock,venc}`.
- `external/MaliBridge/` & task `buildVkBridgeServer` (nếu không dùng Mali Vulkan bridge cho gaming).
- Dependencies nặng không dùng tới: `opencv`, `openxr_loader_for_android`, `mediapipe:tasks-vision`, `webrtc-sdk`, `kadb-android`, `camerax`, `media3-exoplayer`, `zxing`.

### PRoot / NativeGuest / Bwrap / FEX / Wine Runtime
- `app/src/main/jniLibs/arm64-v8a/libproot.so`, `libproot-loader.so`, `libsyncthingnative.so`.
- `app/src/main/java/com/droiddeck/launcher/runtime/`: `LinuxRuntime.java`, `LinuxRuntimeInstaller.java`, `NativeGuest.kt`, `ProotFastPath.kt`, `BwrapSpawner.kt`, `RootSpawner.kt`, `GuestWorkers.kt`, `GuestCommand.kt`, `DesktopCatalog.kt`, `DesktopPack.kt`, `DesktopRemoval.kt`, `AppImageManager.kt`, `DeckyManager.kt`, `BattleNet.kt`, v.v.
- `tools/packs/proot/`, `tools/proot_profile.py`, `tools/linuxfs/`, `tools/xbox/`, `tools/comet/`, `tools/epic-launcher/`.

---

## 3. [REFACTOR] Thành phần viết lại / nâng cấp

- **`RootShellExecutor`** (Mới): Thực thi lệnh root qua `su` (tương thích KernelSU / Magisk), kiểm tra trạng thái root, thực thi lệnh tối ưu Android (tắt Phantom Process Killer).
- **`ChrootContainerManager`** (Mới, thay thế PRoot/NativeGuest):
  - Hỗ trợ cả thư mục rootfs trực tiếp (mặc định `/data/local/linux-desktop`) và file ảnh `.img` qua loop device (`losetup` / `mount -o loop`).
  - Thực hiện `mount -o remount,dev,suid /data`, mount `/proc`, `/sys`, `/dev`, `/dev/pts`, `tmpfs` cho `/dev/shm` (theo dung lượng UI), bind `/tmp` chia sẻ socket X11/Wayland và PulseAudio UNIX Domain Socket.
  - Khởi chạy Desktop Environment (XFCE4 / LXQt / Custom) dưới quyền user thường bên trong chroot (`chroot $ROOTFS /bin/su - <user> -c ...`).
  - Dừng an toàn: gửi tín hiệu kết thúc tới các process có `/proc/*/root` trỏ vào `$ROOTFS`, sau đó `umount -lf` theo thứ tự ngược lại (`/tmp`, `/dev/shm`, `/dev/pts`, `/dev`, `/sys`, `/proc`, và loop device nếu có).
- **Foreground Service & Session Activity** (`ChrootService` / `SessionService` & `SessionActivity`):
  - Giữ lại SurfaceView / WaylandCompositor / PulseAudioComponent, bỏ toàn bộ logic Steam/Proton/Gamescope.
- **MainActivity & Navigation (`FrontEndActivity` / `MainActivity`)**:
  - Đặt màn hình điều khiển Desktop Mode (Start/Stop, trạng thái Root & Mount, truy cập nhanh màn hình X11/Wayland, mở Settings) làm màn hình chính.
- **Settings UI & DataStore/SharedPreferences**:
  - Cấu hình Rootfs (đường dẫn, user, DE), nút Kiểm tra Root & Mount, nút Force Unmount.
  - Tối ưu GPU Turnip + Zink (`MESA_LOADER_DRIVER_OVERRIDE=zink`, `GALLIUM_DRIVER=zink`, quyền `/dev/kgsl-3d0`), thanh trượt `/dev/shm` (512MB–4GB), công tắc MIT-SHM & Audio UNIX Socket.
  - Nút 1 chạm "Tắt Phantom Process Killer".
