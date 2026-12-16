# Mi Tool Plus 2.4.0 Test Report

**Device under test:** Android Emulator (`emulator-5554`, `x86_64`, Android 17)
**Package:** `com.maheshtechnicals.mitoolplus` (v2.4.0, `versionCode = 6`)
**APK tested:** `app/build/outputs/apk/release/app-universal-release.apk` (R8 minified + resource shrunk, signed with `~/.android/debug.keystore`)
**Commit tested:** `ef05834` (fix on top of 2.4.0 working tree from `e537e21`)

---

## 1. Test Results Matrix

| Test ID | Result | Evidence File | Notes |
| --- | --- | --- | --- |
| P1.1 `testDebugUnitTest` | PASS | `app/build/test-results/testDebugUnitTest/` | 141 tests, 0 failures, 0 errors, 0 skipped (including HTTP Range fixture; +1 regression test added in `ef05834`). |
| P1.2 `assembleRelease` | PASS | `app/build/outputs/apk/release/app-universal-release.apk` | R8 minify + resource shrink succeeded (`app-arm64-v8a`, `app-armeabi-v7a`, `app-x86`, `app-x86_64`, `app-universal` APKs); signed using `~/.android/debug.keystore`. Debug build also built (`./gradlew assembleDebug`). |
| P1.3 `adb install -r` | PASS | — | Installed `app-universal-release.apk` cleanly on `emulator-5554`. |
| P1.4 `logcat_full.txt` | PASS | `logcat_full.txt` | Captured live; initial run caught real `PatternSyntaxException` crash on `fake_fastboot_rom.tgz`, fixed in `ef05834`; post-fix run had zero crashes/R8 errors. |
| P2.a `fake_fastboot_rom.tgz` | PASS | `/sdcard/Download/MTP_TEST/fake_fastboot_rom.tgz` | `tar.gz` with 7 images (`boot`, `vendor_boot`, `dtbo`, `vbmeta`, `super_empty`, sparse `system`, raw `product`) + `flash_all.bat` (`set "FB=fastboot"`, `for %%P in (boot,vendor_boot,dtbo) do (...)`, `erase userdata`, `--set-active=a`). |
| P2.b `fake_rom.7z` | PASS | `/sdcard/Download/MTP_TEST/fake_rom.7z` | Built with `7z` (`p7zip`); identical contents. |
| P2.c `fake_rom.zip` | PASS | `/sdcard/Download/MTP_TEST/fake_rom.zip` | Standard ZIP; identical contents. |
| P2.d `fake_rom_nested.zip` | PASS | `/sdcard/Download/MTP_TEST/fake_rom_nested.zip` | ZIP containing `fake_rom.tar.gz` (depth 1). |
| P2.e `bad_names.zip` | PASS | `/sdcard/Download/MTP_TEST/bad_names.zip` | ZIP with `../../evil.img` plus `a/boot.img` and `b/boot.img` with different contents. |
| P2.f `port_rom_script.zip` | PASS | `/sdcard/Download/MTP_TEST/port_rom_script.zip` | `my_product.img`, `mi_ext.img`, sparse `system.img`, `flash_all.sh` (`delete-logical-partition my_stock_a`, `for i in a b; do ... done`, `erase userdata`, `for /f` block). |
| P2.g `payload.bin` zip | NOT TESTED (real file) | `app/src/test/.../PayloadSafetyTest.kt` | No `payload.bin` fixture exists in `app/src/test`; tiny synthetic operation-type safety covered by `PayloadSafetyTest`. |
| UI-1 Cold start, rotate, dark/light | PASS | `test_evidence/01_home_cold_start.png`, `01_home_rotated.png`, `01_home_dark.png`, `01_home_light.png`, `12e_settings.png`, `12e_app_updates_checked.png` | Cold start (`TotalTime: 3676ms` on fixed release APK), splash + Home rendered, landscape rotation and Dark/Light/System theme switching worked without crash. |
| UI-2a `fake_fastboot_rom.tgz` load | PASS (after `ef05834`) | `test_evidence/02a_fake_fastboot_rom_tgz.png`, `02a_fake_fastboot_rom_tgz.xml` | Initial run hit ICU regex crash in `FlashScriptParser`; after `ef05834`, archive opened, 7 images listed in `Inspect (14)`, 14-step plan built. |
| UI-2b `fake_rom.7z` load | PASS | `test_evidence/02b_fake_rom_7z.png`, `02b_fake_rom_7z.xml` | R8-minified `commons-compress` 7z + `org.tukaani.xz` extracted archive cleanly; 14 steps built. |
| UI-2c `fake_rom.zip` load | PASS | `test_evidence/02c_fake_rom_zip.png`, `02c_fake_rom_zip.xml` | Opened, images listed, 14-step plan built. |
| UI-2d `fake_rom_nested.zip` load | PASS | `test_evidence/02d_fake_rom_nested_zip.png`, `02d_fake_rom_nested_zip.xml` | Depth-1 nested `fake_rom.tar.gz` extracted cleanly; 14-step plan built. |
| UI-2e `bad_names.zip` rejection | PASS | `test_evidence/02e_bad_names_zip.png`, `02e_bad_names_zip.xml` | Rejected with banner + log `Invalid zip entry path: ../../evil.img`; verified via `adb shell` no `evil.img` or files written outside `uni_extracted_rom`. |
| UI-2f `port_rom_script.zip` load | PASS | `test_evidence/02f_port_rom_script.png`, `02f_port_rom_script.xml` | Opened cleanly, 13-step plan built (`7 destructive`). |
| UI-3 View Steps & sparse size | PASS | `test_evidence/03_view_steps_a_top.png`, `03_view_steps_a_bottom.png`, `03_view_steps_a_end.png` | Shows step numbers, names, phases (`Logical partitions`, `Bootloader firmware`, `FastbootD transition`, `Finalization`); `Destructive` badges on `snapshot-update cancel`, `wipe-super`, both `resize-logical-partition`, and `erase userdata`. Sparse `system.img` resize shows expanded `4194304` bytes (file length `4148` bytes / `4.05 KB`). |
| UI-4 Resize switch | PASS | `test_evidence/04_resize_off.png`, `04_resize_off_steps.png`, `04_resize_on.png` | ON by default (`14 steps • 5 destructive`); switching OFF removes both resize steps (`12 steps • 3 destructive`); switching ON restores `14 steps • 5 destructive`. |
| UI-5 Confirmation & no-device gate | PARTIAL / NOT TESTABLE (dialog interactive) | `test_evidence/02b_fake_rom_7z.png`, `08_four_way_wizard.xml` | Without a connected device, `Start Flashing` (`enabled=false`) and `Connect Fastboot Device` (`enabled=false`) cannot start flashing (verified). Triggering the ROM `DestructiveConfirmDialog` (`I reviewed these steps` checkbox vs `Confirm & Flash`) via `Start Flashing` is **NOT TESTABLE on emulator** without a USB device; checkbox logic is covered by `ReviewedImageResizeTest` and `FlashTask.requiresRomAcknowledgement()`. |
| UI-6 Per-partition Skip | PASS | `test_evidence/06_inspect_a.png`, `06_skip_boot_warning.png`, `06_skip_vbmeta_warning.png`, `06_steps_after_skip_system.png` | Skipping `system.img` reduced plan from `14 steps • 5 destructive` to `12 steps • 4 destructive` (removed flash + resize). Skipping `boot` and `vbmeta` showed `Skip <stem>?` warning dialog (`Skipping this can leave the phone unbootable.`). `super_empty` had no Skip switch. Loading `fake_rom.7z` reset skips back to 14 steps. |
| UI-7 Unknown `.img` prompt | PASS | `test_evidence/07_unknown_img_prompt.png`, `07_after_cancel.png` | Attaching `weirdpart.img` opened `Choose partition for weirdpart.img`; `Cancel` left custom overrides empty. |
| UI-8 After-flash reboot chips | PASS | `test_evidence/08_reboot_recovery.png`, `08_reboot_fastboot.png`, `08_reboot_stay_here.png`, `08_reboot_reboot_system.png` | `Recovery` -> `14. Reboot to Recovery`; `Fastboot` -> `14. Reboot to Bootloader`; `Stay Here` -> ends at `13. Set Active Slot: a` (no reboot step); `Reboot System` -> `14. Reboot to System`. |
| UI-9 Script card & parser rules | PASS | `test_evidence/02a_fake_fastboot_rom_tgz.png`, `09_port_steps_1.png`, `09_port_steps_2.png`, `09_port_steps_3.png` | `Flashing Script Detected` (`Use Provided Script` / `Built-in 4-Way`) appeared for (a) and (f). (a) expanded `boot`/`vendor_boot`/`dtbo` loop into steps 2–4; (f) placed `my_product`/`mi_ext` in `Logical partitions`, tagged `delete-logical-partition my_stock_a` as `Destructive`, and omitted the `for /f` (`erase metadata`) block. |
| UI-10 Partition tab | PASS | `test_evidence/10_zip_selective_extract.png`, `10_zip_extracted_result.png`, `10_single_resize_flash.png` | `Browse ZIP / payload.bin` extracted `boot.img` from `fake_rom.zip` to `Downloads/MiToolPlus/fake_rom/boot.img` (`4096` bytes). Selecting `system` + `weirdpart.img` rendered `View Steps for Resize & Flash` (disabled without device). |
| UI-11 Tools tab | PASS | `test_evidence/11_tools_tab.png`, `11_tools_tab_bottom.png` | `Grab Device Logs` button rendered cleanly with no crash. Note: `Try root (su) for extra logs` (`tryRootForLogs = false` by default in `ToolsTab.kt:59`) is conditionally rendered only when `fastbootMode.isAdbConnected` (`ToolsTab.kt:331`), so it is hidden when no ADB device is connected. |
| UI-12 Regression smoke | PASS | `test_evidence/12a_mi_flash.png`, `12b_mi_assistant.png`, `12c_mi_apply.png`, `12d_download_hub.png`, `12d_recovery_loaded.png`, `12d_root_managers.png`, `12d_modules.png`, `12e_settings.png`, `12e_app_updates_checked.png` | Mi Flash, Mi Assistant, Mi Apply, Download Hub (1583 Fastboot ROMs, 1595 Recovery ROMs, 963/101 Recovery devices, 6 Root Managers, 117 Modules), and Settings > App updates (`Installed: v2.4.0`, `You're on the latest version.`) all rendered cleanly with zero crashes or layout breaks. |
| UI-13 Logcat audit | PASS (post-fix) | `logcat_full.txt` | Zero `FATAL EXCEPTION`, `ANR`, `ClassNotFoundException`, `NoSuchMethodError`, `StrictMode`, or R8 errors in `logcat_full.txt` after `ef05834`. |
| HW-1..5 Fastboot / FastbootD / ADB Sideload flashing | NOT TESTABLE on emulator | — | Emulator cannot connect to a physical phone over USB OTG. |

---

## 2. Bugs Found and Fixed

1. **Android ICU `PatternSyntaxException` crash when parsing scripts (`FlashScriptParser.kt`)**
   - **Symptom:** Loading `fake_fastboot_rom.tgz` on the emulator immediately crashed `DefaultDispatcher-worker-1` with:
     `java.util.regex.PatternSyntaxException: Syntax error in regexp pattern near index 19: \$\{([a-zA-Z_]\w*)}|\$([a-zA-Z_]\w*)|%([a-zA-Z_]\w*)%|!([a-zA-Z_]\w*)!`
   - **Cause:** `FlashScriptParser.kt:209` had an unescaped `}` in `\$\{([a-zA-Z_]\w*)}`. Desktop JVM `Pattern` accepts literal `}`, whereas Android's ICU regex engine rejects an unescaped `}`.
   - **Fix commit:** `ef05834` — `fix(script): escape closing brace in FlashScriptParser regex for Android ICU` (changed to `\$\{([a-zA-Z_]\w*)\}` and added `batchWrapperAndBraceVariableSubstitutionParseCleanly` in `FlashScriptParserTest.kt`).
   - **Re-verification:** Rebuilt R8 release APK, reinstalled, and re-ran UI-2a..f and UI-9; all archives and scripts parsed with zero crashes.

### Non-blocking observations (no code changes made)
- **Execution log partition count (`UniversalViewModel.kt:922, 1082`):** `flashExecutor.addLog("✓ Loaded $fileName (${_uniquePartitionCount.value} partitions)")` executes immediately after `rebuildActiveTasks()`, before the asynchronous `resizePlanJob` updates `_uniquePartitionCount.value`, so the log line prints `(0 partitions)` while `Inspect (14)` and `14 steps • 5 destructive` show the full counts once `resizePlanJob` completes.
- **Tools root (`su`) switch visibility (`ToolsTab.kt:331`):** `Try root (su) for extra logs` defaults to `false` (`ToolsTab.kt:59`) and is only composed when `fastbootMode.isAdbConnected` is `true`, so without a connected ADB device only `Grab Device Logs` is visible on the card.

---

## 3. Sparse `system.img` Expanded Size vs File Length

- **File length on disk (`images/system.img`):** `4148` bytes (displayed as `4.05 KB` in ROM Inspection)
- **Android sparse header:** `blk_sz = 4096`, `total_blks = 1024`, `total_chunks = 2` (1 RAW block + 1023 DONT_CARE blocks)
- **Expanded size in `View Steps`:** `resize-logical-partition:system_a:4194304` (`4,194,304` bytes = `4 MiB`)

---

## 4. Not Testable on Emulator (Manual Real-Phone Checklist)

- [ ] **Bootloader -> FastbootD transition:** Single USB permission prompt with **Always open** checked reconnects cleanly into FastbootD without dropping or double-prompting.
- [ ] **Full ROM flash with resize steps:** Flash a real Xiaomi Fastboot `.tgz` and a HyperOS/Port `.zip` (`payload.bin` or script-based) including `resize-logical-partition` steps (`Resize logical partitions to image size` ON and OFF) and verify `DestructiveConfirmDialog` (`I reviewed these steps` checkbox vs `Confirm & Flash` only).
- [ ] **Post-flash Recovery reboot:** Select **Recovery** chip in Built-in 4-Way, complete flash, and confirm physical device boots into Recovery.
- [ ] **ADB Sideload:** Test `Sideload` tab and `Mi Assistant` sideload over USB OTG against a physical device in Recovery/Mi-Assistant mode.
- [ ] **Signed release APK end-to-end flash:** Install the signed R8 `app-universal-release.apk` (or ABI split APK) on the host phone and complete a full USB OTG flash.

---

## 5. Final Command Results

- `./gradlew testDebugUnitTest`: **PASSED** (`141` tests, `0` failures, `0` errors, `0` skipped; HTTP Range fixture passed).
- `ANDROID_KEYSTORE_PATH=/home/ubuntu/.android/debug.keystore ... ./gradlew assembleRelease`: **PASSED** (R8 minify + resource shrink enabled; signed release APKs generated under `app/build/outputs/apk/release/`).
