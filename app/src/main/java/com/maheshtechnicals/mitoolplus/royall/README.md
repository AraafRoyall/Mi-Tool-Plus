# Royall feature modules

All independent Royall feature code belongs under this package root. Keep the original Mi Tool Plus implementation and shared transport owners outside this area unchanged unless a narrowly scoped integration is required.

## Directory layout

```text
royall/
├── adb/
│   ├── engine/       # ADB command, USB, wireless session and discovery layer
│   ├── discovery/    # Legacy TCP/IP LAN port discovery
│   ├── apps/         # Installed-app manager and APK actions
│   ├── files/        # Remote file browser and ADB Sync transfers
│   └── diagnostics/  # ADB health checks and activity history UI
├── fastboot/         # Royall Fastboot UI and operations
├── edl/              # Isolated Qualcomm EDL feature area
└── ui/               # Activity entry point and top-level navigation shell
```

## Ownership rules

1. Every Royall ADB command and transfer must pass through `adb/engine/RoyallAdbCommandEngine`.
2. The engine owns USB bridging, Wireless ADB identity/session management, mDNS discovery and command serialization.
3. App Manager and File Manager live under `adb/apps` and `adb/files`; they must not create their own ADB transports.
4. Diagnostics UI lives under `adb/diagnostics` and consumes the shared ADB engine.
5. Fastboot remains independent under `fastboot/` and uses the existing `UsbHub.runExclusive` lock and shared `FastbootDevice`; do not create a second USB transport.
6. EDL work must remain isolated under `edl/`. No EDL transport or flashing implementation is present until that module is deliberately implemented and reviewed.
7. `ui/RoyallAdbScreen` remains the navigation/connection shell, not the owner of feature implementations.
8. `RoyallAdbSessionService` is stored with the engine files, but retains its existing `com.maheshtechnicals.mitoolplus.royall.adb` class namespace because the Android manifest registers that exact class name. This avoids changing files outside the Royall folder.
9. Keep feature changes in two or three commits at most after implementation is complete.
