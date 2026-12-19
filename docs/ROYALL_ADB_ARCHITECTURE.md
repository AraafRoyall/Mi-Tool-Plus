# Royall ADB & Fastboot Tools — architecture and continuation notes

This document is the persistent implementation record for the Royall Tools bundle inside Mi Tool Plus. New functionality belongs under:

`app/src/main/java/com/maheshtechnicals/mitoolplus/royall/`

Do not place new Royall feature code in the original Mi Tool Plus packages. Existing core screens, USB managers, Xiaomi authentication, flashing and theme code should remain unchanged except for the smallest entry-point integration required to expose the new Activity.

## Current first bundle

Branch: `feature/royall-adb-wifi`

The first integration adds one Dashboard card named **Royall ADB & Fastboot Tools** and opens a separate Compose Activity. It reuses the app's existing `MiToolTheme` and stored theme preference.

The initial network connection module provides:

- Android Wireless Debugging pairing using the ADB TLS/PAKE pairing protocol.
- Wireless Debugging connection using the separate connect port after pairing.
- mDNS discovery of `_adb-tls-pairing._tcp` and `_adb-tls-connect._tcp` services for this phone and other devices on the same LAN.
- Manual IP/port entry for devices that do not appear in discovery.
- Legacy ADB over TCP/IP, commonly port 5555, for a device that has already enabled its TCP listener.
- Disconnect and connection-state checks.
- Three read-only smoke tests: product model, Android release, and battery status.

The user must enable Developer options and Wireless debugging on the target phone. Pairing requires the six-digit code shown by Android and the pairing port; connecting uses the distinct connect port. The app does not silently enable Wireless debugging on the target.

Legacy TCP/IP is not automatically enabled by the app. On common workflows the target first needs `adb tcpip 5555` over an existing trusted USB ADB connection or another supported method. Do not expose this connection to untrusted networks.

## Connection ownership

`RoyallAdbConnectionManager` is a process-wide singleton backed by the ADB network library. It owns a persistent software RSA host identity encrypted at rest with an AES-GCM key protected by Android Keystore. Keep this identity stable so devices can remember the host authorization.

The network transport is intentionally separate from `UsbHub`. It must not initialize, stop, disconnect, or acquire the USB manager's operation lock. USB and network sessions are separate transports and should be brought together only through a future higher-level device/session model.

The manager is intended to become the shared connection substrate for later modules:

- device overview and properties;
- package manager (list, install, uninstall, enable/disable, inspect);
- ADB Sync file push/pull;
- logcat and process information;
- battery, storage and system diagnostics;
- saved device records and reconnection.

Do not make app-management screens open their own TCP sockets. They should request a session from this manager or a later transport-neutral `RoyallAdbSession` interface.

## Network permission

The app targets SDK 37. Android 17 local-network protection requires runtime local network permission for local TCP connections and service discovery. The manifest therefore declares `android.permission.ACCESS_LOCAL_NETWORK`; before a local-network operation, the UI requests it on API 37+. Older releases continue without that permission.

The discovery helper acquires a Wi-Fi multicast lock on older Android releases while scanning and releases it when discovery stops.

## Main package layout

```
royall/
  adb/
    RoyallAdbConnectionManager.kt
    RoyallAdbMdnsDiscovery.kt
  ui/
    RoyallAdbActivity.kt
    RoyallAdbScreen.kt
```

Later feature groups should be isolated below the same root, for example `royall/apps/`, `royall/files/`, `royall/logcat/`, `royall/processes/`, `royall/fastboot/`, `royall/history/` and `royall/common/`.

## Release shrinking rules

The app enables R8 for release builds. `app/royall-proguard-rules.pro` keeps the two Conscrypt entry points that libadb resolves reflectively for TLS 1.3 provider setup and TLS exporter access. Keep future Royall-only shrinker rules in this separate file rather than editing the original ProGuard rules.

## Third-party implementation and licensing notes

- `libadb-android` is used as a dependency for ADB network transport, authentication, TLS pairing and stream handling. Its upstream README states that the library has not undergone a security audit; treat the integration as experimental until independently reviewed and tested. Its upstream repository is https://github.com/MuntashirAkon/libadb-android and its README documents the JitPack coordinate `com.github.MuntashirAkon:libadb-android:3.1.1`. Its source carries GPL-3.0-or-later OR Apache-2.0 licensing notices, with some separately marked BSD-3-Clause components. The upstream README also notes an LGPL dependency. Review the published artifact, that transitive component and all notices before redistributing a release.
- `Conscrypt` is included for TLS 1.3 compatibility on older Android platform versions, as recommended by the ADB library documentation.
- aShellYou (https://github.com/DP-Hridayan/aShellYou) was consulted as an architectural reference for Wireless Debugging own-device discovery and pairing flow. Its GPL-3.0 application code is not copied into this project.

## Safety and implementation rules

1. Do not execute shell commands implicitly. The initial screen exposes only three fixed, read-only diagnostic commands.
2. Keep pairing code in memory only; do not save it in preferences, logs or history.
3. Treat the network as untrusted. Prefer Wireless Debugging pairing; show a warning for legacy TCP/IP and let users disconnect explicitly.
4. Keep the ADB identity persistent and private. Do not export the private key or write it to external storage.
5. Keep connection logic in `royall/adb`; put future app-management and file operations in separate service packages using the same connection manager.
6. Never call `UsbHub.stop()` from the Royall Activity.
7. Real-device testing is required for Android Wireless Debugging pairing, mDNS discovery and legacy TCP listeners. Compilation alone does not establish protocol interoperability.


## Signed arm64 release workflow

`.github/workflows/artifact-release.yml` is a separate manual-only GitHub Actions workflow named **Artifact Release**. It reads the `KEY_BASE64` and `KEY_PASSWORD` Actions secrets, writes the PKCS12 keystore temporarily to `app/release.p12`, detects the certificate alias, and invokes `clean assembleRelease` with the Gradle signing properties. The build step removes the temporary keystore on exit.

The release build packages only `arm64-v8a` native libraries and produces the single `app-release.apk` output. The workflow uploads it as `OwnerRoyall#<run number>.apk` with 10-day retention. It is started manually from the branch containing the workflow and does not run on every push.
