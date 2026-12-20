# Royall feature modules

All independent Royall feature code belongs under this package root. Keep the original Mi Tool Plus implementation and shared transport owners outside this area unchanged unless a narrowly scoped integration is required.

## Package layout

- `adb/`: ADB identity, pairing, mDNS discovery, USB adapter, shared command/transfer engine, connection diagnostics and session service.
- `apps/`: Installed-package inventory, app inspection, APK installation/export and package actions.
- `files/`: Remote filesystem navigation, preview and ADB Sync transfers.
- `fastboot/`: Royall Fastboot UI and command actions. This package is an adapter over the existing `UsbHub` / `FastbootDevice`; it must not create a parallel USB transport.
- `ui/`: Activity entry point and the top-level Royall navigation/connection surface.

## Shared execution rules

1. App, File and future ADB feature modules must use `RoyallAdbCommandEngine` for shell commands and file transfers. Do not create feature-specific ADB sockets or session owners.
2. USB ADB continues to use the existing app `UsbHub` through `RoyallAdbUsbBridge`.
3. Wireless ADB continues to use the process-wide `RoyallAdbConnectionManager` and its persistent host identity.
4. Fastboot commands must use the existing `UsbHub.runExclusive` operation lock and shared `FastbootDevice`.
5. Do not run ADB commands when USB and Wireless transports are simultaneously active; resolve the target explicitly first.
6. Place new feature classes in their matching package. Avoid growing `RoyallAdbScreen` with App, File or Fastboot implementation details.
7. Keep commits feature-scoped and squash related work into two or three commits after a feature is complete.
