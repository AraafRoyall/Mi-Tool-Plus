# Mi Tool Plus 2.4.0 — Code audit and fix backlog

**Audit baseline** — `1a1aeb2`, package `com.maheshtechnicals.mitoolplus`, versionCode 6
**Audit date** — 16 December 2026
**Deliverable** — Findings, suggested fixes, and acceptance checks. Application and website source were not edited.

This was a repository-wide audit pass across the 81 production and 19 test Kotlin files, Android configuration, the release workflow, and the static website. Review depth was greatest for USB writes, plan generation, firmware parsing, and update/download integrity. Unexercised hardware or concurrency outcomes are identified below. Android paths in this report are relative to `app/src/main/java/com/maheshtechnicals/mitoolplus/` unless a full repository-relative path is given. Lines refer to the audit baseline.

## Priorities

| Priority | Count | Meaning |
| --- | ---: | --- |
| P0 | 4 | Fix before shipping a build that writes partitions. Incorrect device, partition, or firmware bytes are possible. |
| P1 | 12 | Functional failure, unsafe validation gap, or unreliable recovery. |
| P2 | 8 | Maintainability, test coverage, release evidence, website, and warnings. |

**Evidence labels** — **Reproduced** means observed in a synthetic JVM check in this audit. **Code-confirmed** means the implementation establishes the gap; it does not imply that its hardware or timing-dependent outcome was reproduced. **Verify on hardware** identifies device-dependent behavior. No physical device was flashed.

## P0 — Fix first

### F01 · An explicitly slot-B image can enter a slot-A plan · Reproduced

- **Location:** `universal/script/RomZipExtractor.kt:2233–2247, 2252–2284`; `universal/script/FlashExecutor.kt:974–1038`.
- **Evidence:** A built-in Slot A plan supplied only `boot_b.img` generated `boot_a ← boot_b.img`. The generator first looks for a slot match, then falls back to a normalized stem that drops the suffix. The executor also has cross-slot filename candidates when exact lookup fails. The resize builder refusing a mismatched pair does not remove the underlying flash step.
- **Fix:** Resolve each write to an immutable image reference before review. Permit a same-slot image or an explicitly unslotted shared image. Reject a mismatched suffix across generated, scripted and fallback paths. Block the operation before the first write when a required image cannot be resolved.
- **Acceptance:** Only `boot_b.img` with target A fails planning. The two explicit slot files go to their corresponding targets. Unsuffixed firmware remains usable where the plan deliberately shares it.

### F02 · Script conditions and variable reassignment change the meaning of the reviewed plan · Reproduced

- **Location:** `universal/script/FlashScriptParser.kt:218–230, 255–285, 345–356`; shared use by `core/TgzRomParser.kt:146–169`.
- **Evidence:** With a synthetic false conditional, the parser still emitted the inner boot flash. When a partition variable was assigned A, used, then reassigned B and used again, both operations targeted B. The first pass collects final assignments globally, and top-level conditional bodies can reach the command parser after their control lines are discarded. This can also remove the effect of a product guard on a vendor script.
- **Fix:** Evaluate only a documented, bounded static subset in source order. Reject or flag unsupported control flow and dynamic variables as blocking issues. Preserve source line references in the plan so missing or altered commands are identifiable.
- **Acceptance:** A false or unsupported branch never adds an unconditional write. Reassignment affects only later commands. A real Xiaomi guard either remains enforced or blocks the script with an explanation.

### F03 · A mode transition can reconnect to a different phone · Code-confirmed, verify on hardware

- **Location:** `universal/fastboot/FastbootUsbManager.kt:872–926, 956–1024`; `usb/UsbDeviceManager.kt:49–58`.
- **Evidence:** The previous USB device ID is used to wait for the old enumeration to disappear. The subsequent scan accepts a verified device in the expected mode without matching it to the original phone. Mi Flash also delegates to this reconnect flow.
- **Fix:** Carry a device identity through the entire USB operation. Match a stable transport or reliable serial where available. Stop on ambiguity or a different identity and require a new review.
- **Acceptance:** With two simulated candidates, only the original phone can continue after reboot. In a non-destructive real-device check, ambiguous or missing identity produces a stop before any flash command.

### F04 · Local OTA extraction can publish an incomplete image at its declared length · Code-confirmed

- **Location:** `universal/script/PayloadDumper.kt:343–359, 645–699, 723–761, 967–1001`.
- **Evidence:** Output files are extended to declared partition size up front. The raw REPLACE writer writes the smaller of the data length and extent length, with no exact-length assertion. The single-extent decompressor permits a short result within one block regardless of position. The local parser keeps the partition size and drops available hash fields. A file of the proper length can therefore contain unwritten data.
- **Fix:** Validate extent arithmetic, coverage and lengths before publishing files. Treat short or overlong output as an error except for a precisely validated final partial block. Validate operation and partition hashes where supplied. Stage outputs and publish them only after verification.
- **Acceptance:** Synthetic short REPLACE, truncated compressed output, overlapping and out-of-bounds extents, and mismatched hashes fail cleanly. A valid full OTA fixture extracts with matching bytes.

## P1 — Functional and safety fixes

### F05 · Local OTA partition names are passed directly into output paths · Code-confirmed

- **Location:** `universal/script/PayloadDumper.kt:343–356, 590–602, 907–932`.
- **Evidence:** The manifest parser accepts any nonempty partition name. Both writers interpolate it into a filesystem path and open the destination with `TRUNCATE_EXISTING`. Name validation and containment checks applied to archive entries are absent at this boundary.
- **Fix and acceptance:** Validate partition names and canonical destination containment before opening any output. Reject duplicate and case-equivalent destinations. Negative fixtures should leave all files outside the temporary extraction directory untouched.

### F06 · Mi Flash defaults invalid logical sizes to zero and ignores delete failures · Code-confirmed

- **Location:** `core/TgzRomParser.kt:203–209`; `viewmodel/MiToolViewModel.kt:1154–1189`.
- **Evidence:** A missing or malformed size becomes `0L` on create or resize. Delete execution discards the returned `Result` and advances step progress. This path is separate from the stricter Universal executor.
- **Fix and acceptance:** Reject missing, invalid or non-positive sizes before execution. Apply an explicit missing-partition policy for delete and propagate other failures. Tests should assert that invalid commands never reach USB and that a failed delete prevents the next step.

### F07 · Default ROM resize can make a valid folder image unflashable for some providers · Code-confirmed, verify with SAF

- **Location:** `universal/script/FlashExecutor.kt:900–919, 937–955`; `universal/vm/UniversalViewModel.kt:1090–1117, 1150–1159, 1190–1194`.
- **Evidence:** The exact resize sizing path only uses file length or descriptor `statSize`. The existing ordinary flash resolver also supports read providers with unavailable descriptor size via a document metadata query. With resize enabled by default, a readable provider stream with unknown descriptor size blocks the ROM plan.
- **Fix and acceptance:** Verify the size from a staged, bounded byte copy for non-seekable sources, or show a per-image unsupported resize state with an explicit safe flow. Test a streaming `DocumentsProvider` and an ordinary disk file. Keep the exact-byte and same-slot checks.

### F08 · Raw resize dimensions can disagree with the chunked wire image · Verify on hardware

- **Location:** `universal/fastboot/SparseChunkHelper.kt:86–96`; `universal/fastboot/FastbootProtocol.kt:395–410`.
- **Evidence:** Raw resize uses the exact file length. Above the device download limit, the flash engine wraps raw slices in sparse chunks and rounds the last slice to full 4 KiB blocks. A nonaligned file can therefore present a larger block span to the target than the reviewed resize requested. Device response depends on FastbootD and partition alignment requirements.
- **Fix and acceptance:** Preflight the transport and detect the mismatch before sending the resize. Honor the reviewed exact-byte policy and provide a clear block message if the transport cannot represent it. Cover aligned and unaligned oversized synthetic raw images with a fake download limit and verify a real target separately.

### F09 · Terminal ADB sideload reports success while its own lease blocks launch · Code-confirmed

- **Location:** `universal/vm/UniversalViewModel.kt:2218, 2268–2284, 1800–1819`.
- **Evidence:** The terminal acquires the USB lease, then calls `startAdbSideload()`. That method returns early when the lease is busy. The terminal still marks the request as started.
- **Fix and acceptance:** Hand off the lease before starting, or use a shared suspend operation under the existing lease. Report success only after the sidel­oad is accepted. A fake-device test should observe one transfer start and a consistent error if another owner holds the lease.

### F10 · Remote ZIP range responses are trusted by status alone · Code-confirmed

- **Location:** `core/RemoteZipExtractor.kt:228–236, 456–466, 498–509`.
- **Evidence:** The range helper accepts HTTP 206 without verifying the response `Content-Range` interval. It also accepts HTTP 200 for byte-zero requests. Metadata fetches then buffer to EOF with no requested-length ceiling. Misbehaving mirrors can return incorrect offsets or unexpectedly large bodies.
- **Fix and acceptance:** Validate start, end, total, and exact body length, and cap buffered metadata reads. Keep redirect support and enforce bounds after redirect. Mock responses returning a wrong interval, a short body, and an oversized full response should be rejected cleanly.

### F11 · Download jobs are serialized by item ID while storage is shared by filename · Code-confirmed

- **Location:** `core/RomDownloader.kt:102–110, 125–146, 229–249, 294–304, 333–339`.
- **Evidence:** Two entries may choose the same sanitized destination while having different IDs, so they can use the same partial file and resume map concurrently. Cancel and Delete also remove task ownership before their asynchronous cleanup finishes, allowing a replacement start to race with cleanup.
- **Fix and acceptance:** Reserve canonical paths or use item-scoped partial files. Keep ownership until the writer joins and cleanup finishes. Test duplicate names and cancel immediately followed by restart. No update may delete another job's temporary or completed file.

### F12 · Resume ranges are keyed to length and item ID instead of the server object · Code-confirmed

- **Location:** `core/RomDownloader.kt:209–223, 273–304, 320–338, 371–380`.
- **Evidence:** A resumed file reuses completed chunks using the item ID and length. The persisted state has no strong validator for the content version. Equal-length mirror revisions can mix old and new bytes. A supplied checksum catches the mix at the end; feeds without one can still leave a merged file with unverified status.
- **Fix and acceptance:** Persist a strong validator and final resolved source identity when available. Use conditional range requests or restart the partial if identity is uncertain. Verify with a mock mirror that changes content while keeping the same length.

### F13 · The updater can overlap a cancelled writer and a retry · Code-confirmed

- **Location:** `core/AppUpdater.kt:98–128, 132–136`.
- **Evidence:** Cancel changes the UI state back to Available before the job has joined. Download starts another coroutine which deletes the same cache directory. Rapid actions can race with file verification or cleanup.
- **Fix and acceptance:** Serialize check, download, cancel and retry by operation generation. Stage each attempt in its own directory and wait for the old writer before promoting a new result. Test cancelling during download and checksum validation, then retrying immediately.

### F14 · Foreground timeout stops the service while the USB write may continue · Code-confirmed, verify on device

- **Location:** `universal/service/FlashForegroundService.kt:78–88`; `universal/vm/UniversalViewModel.kt:1220–1228, 1509–1518`.
- **Evidence:** The timeout callback stops foreground status and the service. The actual transfer belongs to a ViewModel coroutine. There is no timeout event sent to that operation, so notification/wake-lock state can disappear before the transfer completes.
- **Fix and acceptance:** Define safe cancellation boundaries and route timeout to the same transfer owner. Make UI, lease, notification, and interruption status reflect the actual outcome. Test the event with a fake slow transfer; validate Android behavior without writing a physical partition first.

### F15 · A valid descriptor length is ignored after a provider returns an unknown queried size · Code-confirmed

- **Location:** `viewmodel/MiToolViewModel.kt:1572–1584`.
- **Evidence:** Mi Assistant falls back to the descriptor only if the query expression returns null. An empty cursor, missing SIZE column, or unknown size can yield `-1L` and bypass that fallback even when the descriptor has a usable length.
- **Fix and acceptance:** Treat a queried size as usable only when positive. Then try descriptor size or a validated stream path. Verify a provider with missing SIZE and a valid descriptor.

### F16 · Mi Apply's SNTP response is not bound to its request · Code-confirmed

- **Location:** `core/timing/NtpClock.kt:50–85`; `viewmodel/MiToolViewModel.kt:2049–2061`.
- **Evidence:** The response checks leap state, stratum and nonzero timestamps. It does not check minimum received packet length, response mode, source endpoint or matching originate timestamp. A mismatched response can produce an offset accepted by the scheduler.
- **Fix and acceptance:** Validate those fields, reject unreasonable deltas and preserve the current explicit device-clock fallback. Test truncated, mismatched and valid response fixtures with the existing clock transport seam.

## P2 — Warnings, quality, UX and release evidence

### F17 · ROM script selection depends on archive or folder ordering · Code-confirmed

- **Location:** `universal/script/RomZipExtractor.kt:347–352, 694–698, 948–964`; `universal/vm/UniversalViewModel.kt:977, 1015, 1045–1049`.
- **Evidence and fix:** First/last `flash` matches can pick different scripts, including wipe/relock variants, across entry points. Use one deterministic selector with clear labels for each variant and test a package containing both keep-data and lock scripts.

### F18 · Asynchronous resize planning can log the old partition count · Code-confirmed

- **Location:** `universal/vm/UniversalViewModel.kt:920–923, 1085–1122, 1172–1175`. Also documented in `TEST_REPORT_2.4.0.md`.
- **Evidence and fix:** Load logging reads the count immediately after launching planning, so it can report zero or the prior ROM's count. Log the count when the same revision's plan is published, or report image discovery separately. Test a delayed provider read and two consecutive loads.

### F19 · USB cooldown collections and connection lifetime have inconsistent ownership · Code-confirmed, concurrency outcome untested

- **Location:** `universal/fastboot/FastbootUsbManager.kt:124–127, 166–175, 425–439, 632–672, 878–883`.
- **Evidence and fix:** Plain mutable maps are accessed from broadcast, main-handler and IO reconnect paths under different or absent locks. A probe can also be cancelled after opening or claiming the interface before handing it to the managed device. Centralize lock ownership and use cleanup-on-cancellation for newly opened handles. Validate repeated attach/detach and cancellation during a handshake with a fake manager before hardware testing.

### F20 · Website's offline version still advertises 2.3.0 · Code-confirmed

- **Location:** `site/index.html:161,264,1047,1096`; `site/js/main.js:77–86, 141–167`; served bundle at `site/index.html:1263`.
- **Evidence and fix:** Offline, rate-limited, and no-JavaScript states display 2.3.0 while Android is 2.4.0. Derive fallback metadata from release inputs or use a neutral Latest release label. Rebuild the served minified bundle and test with the GitHub API blocked.

### F21 · Screenshot lightbox does not contain keyboard focus · Code-confirmed

- **Location:** `site/index.html:1245–1258`; `site/js/screenshots.js:56–79, 131–136`.
- **Evidence and fix:** The modal moves initial focus and restores it, but background UI remains focusable. The handler does not trap Tab. Use a native modal dialog or inert background and a proper focus loop. Verify Tab, Shift+Tab, Escape and focus restoration from each opener.

### F22 · Manual release is the only tracked quality-gate workflow · Code-confirmed

- **Location:** `.github/workflows/release.yml:13–32, 124–136`.
- **Evidence and fix:** Unit tests, release lint and release build run only during manually dispatched releases. Add an unsigned PR/push workflow that exercises ordinary compilation, tests and lint without production signing secrets.

### F23 · Historical test evidence is hard to verify from the checkout · Code-confirmed

- **Location:** `TEST_REPORT_2.4.0.md`, sections 1 and 4; tracked `logcat_full.txt`.
- **Evidence and fix:** The report references `test_evidence/` files that are absent from tracked files. The repository contains a roughly 15 MiB system-wide log dump with over 108,000 lines. Keep a small, redacted, app-filtered excerpt and publish complete diagnostics as restricted test artifacts. Record the exact tested build or commit. Audit log content before broader distribution.

### F24 · Two compiler warnings are reproducible · Code-confirmed by compiler

- **Location:** `universal/fastboot/FastbootUsbManager.kt:292`; `universal/util/StorageHelper.kt:134`.
- **Evidence and fix:** Kotlin reports an always-true null check in ADB liveness handling and deprecated `ContextCompat.getExternalFilesDirs`. Remove the redundant check and use the supported platform call for the app's minSdk. Exercise recovery reconnect and removable storage enumeration.

## Verification performed

- Offline Gradle was retried with a writable cache for `testDebugUnitTest assembleDebug lintDebug assembleRelease`. Gradle stopped during its file-lock networking initialization before any task could run.
- The 2.4.0-changed Kotlin sources and the tracked test sources compiled against cached Android and project dependencies. Direct JUnit reported **141 tests and one failure**. The existing HTTP Range integration fixture failed during local server socket creation with `Operation not permitted`. The optional real-ROM benchmark had no fixture. This run does not replace Android lint or a signed APK build.
- Safe synthetic JVM probes reproduced **F01** and both cases in **F02**. Site JavaScript passed `node --check`. The local HTML `src` and `href` scan found no missing referenced files. `git diff --check` passed.
- Historical emulator results in `TEST_REPORT_2.4.0.md` were read as prior evidence. This audit has no current on-device result for FastbootD, Xiaomi unlock/recovery, timed Mi Apply, or the R8 release APK.
- The SDK, third-party dependencies, and live catalog endpoints were not subject to a vulnerability or live availability scan. Dependency advisories, live OTA responses, and device-specific acceptance remain unverified.

## Suggested batch order

1. **Protect firmware writes first:** F01–F06. Extend unit tests for slot matching, conditional scripts, USB identity continuity, and complete OTA output before device testing.
2. **Restore reliable transfers and recovery:** F07–F16. Use fake transports, controlled provider fixtures and mocked HTTP responses before physical-device smoke tests.
3. **Close release and presentation gaps:** F17–F24. Generate fresh evidence for the final build and test it on an emulator plus a supported USB OTG device.
