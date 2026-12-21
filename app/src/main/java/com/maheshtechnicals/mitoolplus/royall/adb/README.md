# ADB module

- `engine/`: command execution, transport selection, USB bridge, wireless ADB session identity, mDNS discovery and lifecycle service.
- `discovery/`: bounded scan of the current private Wi-Fi/Ethernet subnet for hosts accepting the selected legacy ADB TCP port.
- `apps/`: installed package inventory, app inspection, APK install/export and package actions.
- `files/`: remote filesystem navigation, preview, upload/download and file operations.
- `diagnostics/`: read-only health checks and ADB operation history.

All app/file/diagnostic operations consume the shared engine. Do not add a second ADB socket, USB bridge or connection owner here.

Note: `engine/RoyallAdbSessionService.kt` intentionally retains its registered Android component package name for manifest compatibility; keep its source inside this engine folder.
