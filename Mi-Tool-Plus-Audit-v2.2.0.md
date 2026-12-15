# Mi Tool Plus 2.2.0 · Source audit and repair plan

**12 December 2026  |  Android  |  Version code 4  |  com.maheshtechnicals.mitoolplus**

**Release recommendation — hold the current write-capable build.** The highest-risk paths can select an unintended target, erase data outside the selected mode, or treat incomplete bytes as ready for use. Keep affected operations disabled in any interim public build until the checks below pass. No real device was written to during this review.

**66 findings grouped by repair, including 18 proposed release blockers.** These counts describe risks found in this snapshot. They do not measure incident frequency or establish that any phone has already suffered damage.

| Priority | Count | Decision |
|---|---:|---|
| P0 | 18 | Block the affected write, install or sideload path until the guard and its negative tests pass. |
| P1 | 39 | Resolve before shipping the affected workflow. Covers incorrect results, hangs, crashes, secrets and release reliability. |
| P2 | 9 | Schedule reliability, recovery, clarity and documentation improvements. |

**Evidence limits** — This is a source review with targeted offline checks. The Gradle wrapper could not download its distribution, so Android compilation, unit tests, lint, emulator and USB hardware behavior remain unverified. The archive and extracted source were left unchanged. Read the [verification record](#verification-record) before treating any finding as a reproduced device failure.

## Give this instruction to Claude Code

```text
Read this report and inspect the current checkout before editing. Start by recording the
version and baseline test results. Preserve local changes and unrelated behavior. Confirm
each issue against current code. If the checkout differs, cite the new location and
explain any finding that no longer applies.

Start with F01, F02, F03, F04, F14 and A01. Implement a shared operation policy checked
both before review and immediately before dispatch. Next follow the repair order below.
Write a failing regression test for each unsafe path, fix it, then run the scoped and
full suites. Keep changes small and reviewable. Preserve positive scenarios and do not
weaken existing device, signature, package, transport or account protections.

Use fake transports, local fixtures, fake accounts and a virtual clock. Do not flash,
unlock, wipe, relock, send live account requests, sign or publish releases, delete remote
artifacts, or increase request rates. These actions are outside this repair exercise.
Report any required physical validation separately. Never print credentials or real
device identifiers in results.

Maintain an issue ledger using the IDs below. For each ID return status, root cause,
changed files, regression test, actual result and remaining risk. Use Fixed, Partial,
Blocked, or Not applicable with evidence. Keep unexecuted checks visibly pending.
A change to warning text alone cannot close a write-safety finding.
```

## What to fix first

| Order | Issues | Stop condition to implement |
|---|---|---|
| 1. Respect the chosen operation | F01, F02, F03, F04, F14, A01 | No implicit erase, resize, deletion or relock. Require a matching mode, exact review and any required post-validation consent. |
| 2. Bind sources, destination and phone | F05, F06, F07, F12, U01, U04 | Reject unresolved device checks, wrong modes, slot conflicts, stale files and competing USB sessions. |
| 3. Prove the bytes are complete | D01, D02, E01, E02, U02, U03 | A partial download, failed check, unsupported payload or short read cannot enter a device write or installation. |
| 4. Finish or stop predictably | Remaining F, U and A issues | One owner handles cancellation, service lifetime, protocol results and cleanup. Every terminal state reflects observed outcomes. |
| 5. Protect each account and release | S01–S05, T01–T05, R02–R05 | Keep identity, consent and logs scoped to one session. Prevent unintended release cleanup and incompatible downloads. |
| 6. Complete recovery and UI work | Remaining D, E and R issues | Preserve previous output, recover interrupted work, handle invalid inputs, and verify every supported entry point. |

**Three combinations deserve end-to-end tests with fakes**

1. **D01 → D02 → F05.** Terminate a download just after allocation, relaunch, open its card, and attempt the ROM handoff. The file must remain incomplete. Calling the handoff directly must also fail.
2. **F07 → F12 → U01.** Give a script different source bytes for A and B, select B, then simulate a different device returning from a mode change. Assert the recorded mutations remain empty after the disconnect and the original plan cannot resume on the new phone.
3. **E01 → E02 → F16.** Import a ZIP containing an unsupported payload, then one with a valid all-zero tail. The first must leave no actionable plan. For the second compare length and digest with a trusted fixture before enabling review.

## Suggested design for the fixes

- **One reviewed operation.** A plan captures a unique import ID, file identities and digests, device identity and connection generation, required mode and layout, exact ordered actions, affected slots, expected final slot, effective verification policy and every destructive effect. The preview and executor use the same plan. Reject changes after confirmation. Recheck identity and readiness under the USB lease.
- **One file lifecycle.** Keep partial, checking, verified, unavailable-checksum, failed and cancelled states separate. Save durable metadata before starting work. Move only complete checked bytes into the final location. For items lacking an authoritative digest, show the limitation and require an independent trusted validation path before automatic use.
- **One owner for each long operation.** The owner acquires the resource, handles timeouts and cancellation at safe boundaries, records the last acknowledged step, joins its worker and then releases files, services and locks. Any unknown write outcome needs reconciliation before repeat.
- **One account generation.** Replacing an account or token invalidates earlier jobs and their results. Save the new session atomically only after successful protection. Keep old credentials, logs and pending schedules out of the new session.

## Finding index

| Area | IDs | P0 | P1 | P2 |
|---|---|---:|---:|---:|
| [Flash plans and consent](#flash-plans-and-consent) | F01–F17 | 9 | 8 | 0 |
| [USB transfers and lifecycle](#usb-transfers-and-lifecycle) | U01–U10 | 4 | 5 | 1 |
| [Mi Assistant and sideload](#mi-assistant-and-sideload) | A01–A06 | 1 | 5 | 0 |
| [Downloads and updates](#downloads-and-updates) | D01–D10 | 2 | 7 | 1 |
| [Firmware extraction and exports](#firmware-extraction-and-exports) | E01–E06 | 2 | 4 | 0 |
| [Account and privacy](#account-and-privacy) | S01–S05 | 0 | 4 | 1 |
| [Mi Apply and timing](#mi-apply-and-timing) | T01–T05 | 0 | 2 | 3 |
| [UI, website and release automation](#ui-website-and-release-automation) | R01–R07 | 0 | 4 | 3 |
| **Total** | **66** | **18** | **39** | **9** |

Each finding has source evidence, a suggested fix and an acceptance test. **Source trace** means the behavior follows from inspecting code and still needs execution against the app. **Conditional** highlights a dependency on platform state, input, timing, hardware or service behavior. **Offline probe** identifies the limited part actually exercised.

Paths beginning with `core/`, `ui/`, `data/`, `viewmodel/`, `usb/`, `universal/` or a bare Kotlin filename are relative to `app/src/main/java/com/maheshtechnicals/mitoolplus/`. The `tests/` prefix means `app/src/test/java/com/maheshtechnicals/mitoolplus/`. All other paths start at the repository root. Line numbers are inclusive and refer to the supplied ZIP.

## Flash plans and consent

### F01 · P0 · Save User Data can select a destructive script

**Source trace**  
`core/TgzRomParser.kt:71-122,181-185` · `core/MiFlashRomManager.kt:281-288` · `ui/screens/FlashScreen.kt:97-100,510-520,577-588` · `data/model/DeviceModels.kt:94-110`

With no preserve-data script, the selector accepts `flash_all.sh`, then any shell script or the first script. A script with one valid flash and a userdata erase is accepted. A generic warning can appear for that erase while the selected mode still promises preservation. A userdata image write and a metadata-only erase escape that specific check. Lock and clean modes also fall back to incompatible plans.

**Fix**  
Require a mode-compatible script and validate the final actions independently of its filename. Reject erase, format, overwrite of user data or metadata, and relock in preserve mode. Never infer a full-device plan from a directory of images under a named wipe or lock mode. Disable unavailable modes and explain why.

**Acceptance test**  
Test a package with only a clean script, one with only a lock script, a misleading preserve script and an image-only package. Incompatible combinations must give a blocking reason and zero device writes. A valid preserve script must still pass.

### F02 · P0 · Universal Keep Data can still schedule userdata or metadata image writes

**Source trace**  
`universal/vm/UniversalViewModel.kt:561-586,753-759` · `universal/script/RomZipExtractor.kt:2198-2218,2291-2305` · `universal/ui/FlasherTab.kt:439-476`

The option removes WIPE and a few ERASE tasks. A parsed FLASH targeting userdata or metadata survives. The generated plan also adds unrecognized stems before the optional wipe. The review can still display “Keep Userdata”.

**Fix**  
Enforce a shared predicate on the final resolved targets after overrides and slot resolution. Reject contradictory tasks before presenting a safe summary. Treat protected destinations as destructive regardless of command type or suffix.

**Acceptance test**  
For script, auto-generated and overridden inputs, assert no protected writes in keep mode. Include a metadata-only fixture and an explicit user-approved clean plan.

### F03 · P0 · A single-image action can trigger a wipe of the super partition

**Conditional**  
`universal/ui/PartitionTab.kt:29-31,79-82,302-308,383-390` · `universal/vm/UniversalViewModel.kt:1058-1071,1281-1315` · `universal/script/FlashScriptParser.kt:37-40`

The critical list includes `super` but omits `super_empty`. Execution chooses a wipe if the filename contains `super_empty`, even if the user changes the destination to another partition. The critical confirmation checks the selected partition name. A related filename heuristic affects script classification.

**Fix**  
Represent this as an explicit destructive operation. Never change operation type from a filename substring. Require compatible metadata and a dedicated confirmation of the actual target. Reject a file/target conflict before starting the service.

**Acceptance test**  
Using a fake device, pick a super-empty image, then change the target. Cancel and dismiss paths must produce no traffic. No filename alone may schedule a wipe.

### F04 · P0 · Logical flashing can request deletion outside the reviewed plan

**Source trace**  
`universal/script/FlashExecutor.kt:426-456,488-520,614-639` · `universal/vm/UniversalViewModel.kt:1377-1396` · `universal/ui/FlasherTab.kt:439-474`

When fastbootd is supported, the first logical flash requests deletion of known opposite-slot partitions and requests zero sizes for active-slot targets. Space-error recovery can repeat deletions or remove the target itself. Even the single-partition path can request multiple unrelated deletions after a space error. These changes are absent from the review and several responses are ignored.

**Fix**  
Remove implicit deletion and resize-to-zero recovery. Stop on insufficient space or unresolved layout and show a diagnostic. Any supported repartition operation must have its own complete validated plan, confirmed scope and checked responses. Never broaden the scope as a retry.

**Acceptance test**  
Record all fake-device calls for a one-partition update, a two-slot phone and a no-space response. Assert no unreviewed mutation or fallback-slot deletion, including before the first write.

### F05 · P0 · Incomplete or ambiguous ROMs can reach a successful final state

**Source trace**  
`core/TgzRomParser.kt:71-89,141-164` · `viewmodel/MiToolViewModel.kt:779-809,954-958,1237-1277` · `universal/script/FlashScriptParser.kt:715-738` · `universal/script/FlashExecutor.kt:309-318,925-991` · `universal/ui/FlasherTab.kt:194-196,476`

Mi Flash turns missing image references into notices and proceeds when one image matches. If parsing yields no flash task, the fallback selects every IMG. Basenames can bind the first of two different files. Universal analysis accepts loose prefix matches, warns about missing files and resolves sources again mid-run, including a shared extracted directory.

**Fix**  
Create one immutable manifest per import, retaining canonical relative paths, sizes and source identity. Resolve every required input exactly once, check readable bytes and reject ambiguous, missing, stale or zero-length sources before any mutation. Allow optional non-image steps only by explicit rule. Never guess a replacement image after execution starts.

**Acceptance test**  
Try two different paths ending in the same filename, a missing last image, a prefix-only match and a revoked URI. Each invalid plan must stop before the first mutation. Preserve supported optional metadata fixtures in the existing tests.

### F06 · P0 · Device and rollback checks can be unknown when flashing proceeds

**Conditional**  
`viewmodel/MiToolViewModel.kt:869-898,913-945` · `usb/UsbHub.kt:163-205` · `core/TgzRomParser.kt:215-234` · `ui/screens/FlashScreen.kt:577-587` · `universal/vm/UniversalViewModel.kt:1022-1027`

The product check runs only when both values are available. Anti-rollback comparison needs two parseable numbers. USB metadata is queried only for specific vendor and mode combinations. The ROM parser takes the first match across scripts, and the lock dialog leaves region matching to the user. The Universal path logs a Xiaomi warning only.

**Fix**  
For supported official packages, validate the selected script against trustworthy package and live device metadata under the USB lock. Model unknown, unsupported and mismatched states separately. Block unresolved required checks, especially relocking. Disable relock where compatibility, region and stock status cannot be established. Do not turn missing values into zero or an implied match.

**Acceptance test**  
Test unknown product, missing required rollback value, conflicting scripts, device rollback above ROM, wrong region and a verified compatible case. Only the compatible fixture can reach its reviewed operations.

### F07 · P0 · Slot selection can diverge from the actual destination

**Conditional**  
`universal/vm/UniversalViewModel.kt:616-657,707-748,1058-1071,1337-1356` · `universal/script/FlashScriptParser.kt:21-34,492-498` · `universal/script/FlashExecutor.kt:307-310,405-416,715-725` · `universal/ui/FlasherTab.kt:247-253,439-440` · `viewmodel/MiToolViewModel.kt:708-716,933-951`

The single-target setter removes explicit slot suffixes before the executor tries to detect them. When resolving a slotted destination the executor can also fall back to A if the current slot is unknown. In script mode, the wizard filters some paired logical targets but leaves explicit physical targets and SET_ACTIVE tasks unchanged. The executor reads a FLASH task’s partition without applying its separate slot field. Mi preview resolves with an unknown layout, then recomputes using a missing slot count as non-A/B.

**Fix**  
Separate lookup stems from exact targets. Resolve the device layout once, preserve explicit slot choices and reject conflicting script/wizard settings. Render the actual slot and final active slot. If the resolved plan changes, require a new review before execution.

**Acceptance test**  
On a fake A/B device currently on A, request a B-only target via picker and script. Assert B is retained and no A write occurs. A conflict, unsupported slot value or unknown required layout must stop.

### F08 · P1 · Script control flow is flattened and command encoding differs by path

**Source trace**  
`universal/script/FlashScriptParser.kt:151-167,221-235,317-348,394-440,617-665` · `universal/script/FlashExecutor.kt:837-856` · `core/TgzRomParser.kt:198-207` · `usb/UsbDeviceManager.kt:187-202`

Ignoring an if line does not suppress commands inside its body. Both branches can become tasks. Universal sends the original command line for RAW and logical tasks, including the desktop executable prefix. Mi maps a flashing-family action to an OEM wrapper that prepends a different command family.

**Fix**  
Parse only an explicitly supported, declarative subset. Reject unresolved branches, substitutions and unsupported critical commands with line numbers. Encode validated typed tasks centrally and forbid forwarding source lines directly. Keep unsupported lock actions disabled.

**Acceptance test**  
Use mutually exclusive branch fixtures and a fake command recorder. Ambiguous scripts must be blocked. Every supported task must emit exactly one expected protocol request without desktop syntax.

### F09 · P1 · Mi wipe-super can run without staging its input

**Conditional**  
`viewmodel/MiToolViewModel.kt:954-968,1047-1063,1200-1221` · `core/TgzRomParser.kt:141-151` · `universal/script/FlashExecutor.kt:332-375`

The archive extraction set includes only Flash actions. WipeSuper has a separate type. When no staged file or URI exists, execution still sends the update request. When a file exists the Mi path performs a partition flash, unlike the Universal upload-only stage. File cleanup also ignores later WipeSuper consumers.

**Fix**  
Include all typed input consumers in staging, free-space and last-use checks. Require the correct validated input and acknowledged upload before the associated operation. If the workflow is unsupported, stop before any change. Remove alternate destructive fallbacks.

**Acceptance test**  
Use archive and folder fixtures with a dedicated super metadata image. Missing input or failed upload must leave the update call count at zero. Verify no unintended extra partition write.

### F10 · P1 · A failed second import can leave the first plan bound to new files

**Conditional**  
`universal/vm/UniversalViewModel.kt:775-835,974-995` · `universal/script/RomZipExtractor.kt:259-265` · `universal/script/FlashExecutor.kt:963-991`

Import reuses a directory and deletes prior files before the new selection succeeds. On failure, the view model clears progress and shows a banner while retaining prior tasks and maps. Matching paths may now hold files from a different ROM.

**Fix**  
Invalidate Start immediately on source change. Extract under a unique generation directory, build and validate a complete manifest, then switch generations atomically. Clean up only an unreferenced generation.

**Acceptance test**  
Load A, then interrupt B after writing a same-named image. No action for A may open B. Repeat with overlapping loads and a late completion.

### F11 · P1 · Mi classifies mixed recovery ZIPs as Fastboot packages

**Source trace**  
`core/MiFlashRomManager.kt:126-184,333-345` · `core/TgzRomParser.kt:84-89` · `viewmodel/MiToolViewModel.kt:757-806`

A ZIP with payload.bin and an ancillary IMG or shell script reaches the fastboot branch before OTA checks. An IMG can become an inferred plan. Single-image prefix matching also maps names such as bootloader.img to boot and vbmeta_vendor.img to vbmeta.

**Fix**  
Prioritize positive OTA identification, block ambiguous mixed packages, and allow a full flash only with validated fastboot evidence. Infer single targets by exact supported stem with separate slot handling. Ask for explicit selection on ambiguity.

**Acceptance test**  
Test payload plus boot image, update-binary plus helper script, genuine fastboot archive, bootloader.img and vbmeta_vendor.img. No unrelated target may be proposed as a safe default.

### F12 · P0 · ZIP and folder aliases can point both slots at one image

**Conditional**  
`universal/script/RomZipExtractor.kt:531-548` · `universal/vm/UniversalViewModel.kt:810-828,847-861` · `universal/script/FlashExecutor.kt:925-966`

For extracted and scanned files, the map sets both suffixed aliases from the same URI, overwriting exact keys. With distinct boot_a.img and boot_b.img in a script-based ZIP, whichever is visited last can supply both lookups. The explicit URI path in generated tasks can avoid this, so exercise the script path specifically.

**Fix**  
Build exact entries first. Generate a convenience alias only from a genuinely unsuffixed unambiguous input and never overwrite a real key. Bind each reviewed task to the exact URI and digest.

**Acceptance test**  
Load a fixture with different A and B bytes and a script referencing both. Reverse archive order and require the same correct digest for each slot in both runs. Repeat with a scanned folder.

### F13 · P1 · Override restoration can lose the original image

**Conditional**  
`universal/vm/UniversalViewModel.kt:419-444,492-535,775-789`

The backup copy is wrapped in runCatching but original deletion is unconditional. Restore deletes all matching stems before copying each backup. A later backup with the same normalized stem can delete the file just restored. Failures are swallowed before the backup folder is cleared.

**Fix**  
Leave extracted base images immutable. Use a separate overlay map with validated override files. Rebuild and swap the map only after all copies succeed. Keep the previous generation usable on failure.

**Acceptance test**  
Exercise low space during backup, a failed second override, and adding then removing an override on distinct A/B images. Both original hashes must survive.

### F14 · P0 · Terminal and wizard use different destructive-action checks

**Source trace**  
`universal/ui/ToolsTab.kt:35-38,71-78,402-409` · `universal/vm/UniversalViewModel.kt:1983-2006,2037-2042,2050-2077` · `universal/ui/PartitionTab.kt:29-31,302-308`

The terminal decides whether to confirm using a short text pattern. Execution separately recognizes multiple aliases for full data wipe, critical partition writes and partition changes. Several destructive actions can therefore proceed directly. The wipe result can also report success when only cache was erased.

**Fix**  
Parse actions into typed operations before presenting a decision. Apply one mandatory risk and consent policy in the operation owner across terminal, wizard and single-image entry points. Block unsupported mutating commands until their effects can be reviewed. Require a new decision if any input changes.

**Acceptance test**  
Use only a mock transport. Cover every supported spelling of each destructive action. Assert zero calls before approval and on Cancel, identical review for equivalent actions, and accurate handling of partial failure.

### F15 · P1 · Blank target can silently resolve to an inferred partition

**Conditional**  
`ui/screens/FlashScreen.kt:328-348,570-596` · `core/MiFlashRomManager.kt:275-280` · `viewmodel/MiToolViewModel.kt:851-854,937-946`

An empty custom partition field is displayed as empty in the confirmation, but the resolver silently substitutes the inferred partition. A wrong inferred destination can be used when the user clears the field specifically to avoid that suggestion.

**Fix**  
Require an explicit valid destination for a single-image operation and display its resolved name verbatim. Disable Start for blank, invalid or unresolved targets. Preserve exactly the reviewed value through dispatch.

**Acceptance test**  
Clear the target, paste an invalid name, and then enter a valid partition. Only the last case may open a confirmation and the displayed target must match the recorded action.

### F16 · P1 · Import can report success on unsupported input or a failed payload

**Conditional**  
`universal/ui/RomPickerSheet.kt:163-173,411-418` · `universal/ui/FlasherTab.kt:534-543` · `universal/vm/UniversalViewModel.kt:802-844` · `universal/script/RomZipExtractor.kt:366-383,467-483,519-525,559-580`

The Universal picker advertises TGZ and exposes other files but sends every non-folder selection through the ZIP path. A non-ZIP can yield no entries yet return success. In the fallback path a failed payload dump is only logged and the original payload.bin can remain in the generic BIN inventory.

**Fix**  
Route by verified format, redirect supported TAR/TGZ input to the appropriate parser, and reject unsupported data. Treat payload failure as terminal. Never treat an OTA container as a partition image. Require a nonempty validated plan for success. Close descriptors using scoped resource handling on every exit.

**Acceptance test**  
Test TGZ, an ordinary text file, empty ZIP, invalid payload in a ZIP and a valid full ZIP. Only a compatible, fully parsed set may be labeled ready.

### F17 · P1 · Verification settings can differ from executed behavior

**Source trace**  
`universal/script/FlashScriptParser.kt:86-101,485-495` · `core/TgzRomParser.kt:164-179` · `viewmodel/MiToolViewModel.kt:1036-1085,1299-1324` · `universal/vm/UniversalViewModel.kt:561-568` · `universal/ui/FlasherTab.kt:439-444` · `universal/script/FlashExecutor.kt:540-549`

Universal leaves existing script flags unchanged when the switch is off. Review text can still show Default while the executor honors the script flags. Mi records flags in actions, but its staging and direct output paths do not use them. The parser and helper tests do not establish agreement between the review and the executed transfer.

**Fix**  
Keep integrity protection enabled by default. Refuse any conflicting or unsupported request. Show the effective reviewed state consistently across both tools. Do not silently weaken verification or modify an image.

**Acceptance test**  
Use a fixture that requests a change conflicting with the safe default. It must be blocked with an explanation and original bytes preserved. Check the reviewed state against actual behavior in both paths.

## USB transfers and lifecycle

### U01 · P0 · Reconnection can accept the wrong phone or mode

**Conditional**  
`universal/fastboot/FastbootUsbManager.kt:852-923,960-994` · `usb/UsbDeviceManager.kt:49-58,125-142,169-184` · `usb/UsbHub.kt:159-165,198-205` · `universal/vm/UniversalViewModel.kt:1323-1335`

The previous USB ID is used for settling. The polling loop accepts a verified candidate without matching the original target identity. After a mode mismatch it returns the candidate even when the settling loop never reaches the requested mode. Several callers treat non-null as sufficient. Mi commands repeatedly read a mutable global device reference.

**Fix**  
Bind a session to verified device identity, expected mode and connection generation. Invalidate the session on unexpected detach. Require fresh identity and mode before every resumed mutation. If identity is unavailable or changes across modes, pause for explicit re-identification. Clear old per-device secrets and metadata.

**Acceptance test**  
Simulate A disconnecting, B appearing, two attached phones, wrong mode past the deadline and A returning correctly. Only verified A in the required mode may continue.

### U02 · P0 · Premature EOF can turn into a zero-filled image

**Conditional**  
`universal/fastboot/FastbootProtocol.kt:386-405,431-439,475-510,518-524`

In the raw multi-slice path an early EOF breaks the read loop. The padding loop then fills all missing bytes to the aligned length, making the length check pass. With a successful USB acknowledgement a truncated source can be written.

**Fix**  
Require bytes read from the source to equal the planned data bytes before any padding. Permit only the calculated alignment tail. Abort on short reads, invalidate the incomplete transfer and block automatic retries after an uncertain write.

**Acceptance test**  
Supply a stream shorter than its declared size by one byte and by a full block. Both must fail without committing the affected slice. An intact unaligned tail must still pass.

### U03 · P0 · Invalid sparse data can fall through to raw slicing

**Conditional**  
`universal/fastboot/FastbootProtocol.kt:344-386,666-709` · `universal/fastboot/SparseChunkHelper.kt:141-168,190-226,235-260,289-317`

A null or empty sparse plan or an inconclusive one-read probe can lead to the raw path for an oversized sparse container. The planner can accept incomplete skips and inconsistent counts. If block size exceeds the usable slice budget, blocksThisPart can be zero and the loop makes no progress. A reported device limit below 64 MiB is replaced with 255 MiB.

**Fix**  
Distinguish verified raw, verified sparse and invalid input. Read the complete signature and validate supported headers, types, lengths, block sums and checked arithmetic. Enforce positive progress and strict wire size including headers. Honor every positive device limit or reject unsupported sizes.

**Acceptance test**  
Test split signature reads, short final data, inconsistent block count, an unfit block, a boundary-sized chunk and a 32 MiB limit. Require bounded failure or valid within-limit slices. Reconstruct valid output and compare bytes.

### U04 · P0 · USB exclusion does not cover all writers

**Conditional**  
`usb/UsbHub.kt:115-133` · `universal/vm/UniversalViewModel.kt:1777-1853,1894-1928` · `viewmodel/MiToolViewModel.kt:212-231,1365-1376,1447-1458` · `universal/fastboot/FastbootProtocol.kt:178-196,321-334` · `universal/ui/ToolsTab.kt:117,266-274`

Reboot, slot switching, terminal and some Assistant actions can enter independently of the global operation lease. A low-level command mutex ends between download and flash. It cannot reserve a complete sequence. A second operation may interrupt a transfer or change the device state.

**Fix**  
Route every device operation, including auto-probes that send commands, through one owner. Keep compound transfers indivisible. Reject a second request with a visible busy reason and avoid nested acquisition by owner-internal helpers. Disable conflicting controls on all screens.

**Acceptance test**  
Pause a fake operation between upload and commit, then invoke Tools, Assistant, rescan and reboot. No interleaved call may reach the transport. All controls should recover on termination.

### U05 · P1 · Cancel can leave the global USB lock held indefinitely

**Conditional**  
`universal/vm/UniversalViewModel.kt:1029-1053` · `universal/script/FlashExecutor.kt:137-145,165-181,258-267,860-884` · `usb/UsbHub.kt:115-132`

The lock holder waits on a separate CompletableDeferred while another viewModelScope job runs. Cancellation during delay or I/O can rethrow before onComplete. Empty tasks and the already-active early return also omit the callback. The waiter remains suspended and never reaches the mutex finally block.

**Fix**  
Expose a suspending executor returning a terminal result in the owner coroutine. Cancel and join it, always release the lease in finally, and propagate cancellation distinctly. Validate empty or duplicate starts before waiting.

**Acceptance test**  
Cancel during pause, reconnect, transfer and settling delay. Assert exactly one terminal state, busy=false, no live worker and successful entry for the next operation within a fixed timeout.

### U06 · P1 · Failed commands can still produce a success banner

**Source trace**  
`universal/script/FlashExecutor.kt:387-401,715-725,805-829,837-884` · `viewmodel/MiToolViewModel.kt:1161-1171,1224-1244,1249-1277` · `universal/vm/UniversalViewModel.kt:1675-1689,1820-1833`

A failed logical or RAW task can set FAILED without clearing aggregate success. Slot changes and some unsuccessful super operations are marked complete. A cache-only success can be logged as a userdata wipe. Mi ignores Result for logical delete, snapshot cancellation and optional reboot. Format Data claims metadata success based solely on userdata.

**Fix**  
Define required, optional and skipped outcomes per task. Stop on a required failure, prevent dependent mutations and auto-reboot, and derive the final status from checked outcomes. Distinguish a completed flash with failed reboot from a fully successful run.

**Acceptance test**  
Inject FAIL at every task boundary. No required failure may produce green completion or 100% success. Verify a cache-only success never reports data erased.

### U07 · P1 · Fastboot handshake accepts invalid acknowledgements and ambiguous retries

**Conditional**  
`universal/fastboot/FastbootProtocol.kt:105-116,186-195,232-235,266-278,328-334,447-457,624-637` · `universal/fastboot/FastbootConstants.kt:70-75` · `universal/script/FlashExecutor.kt:629-642` · `universal/vm/UniversalViewModel.kt:1429-1432`

The DATA length is parsed but not compared with requested bytes. A premature OKAY is returned as success without sending any image. The caller can then issue a flash request. Whether the device accepts it depends on its state. A short positive command write is accepted and the low-level sender can repeat a failed write. Higher layers retry whole operations after a timeout or transport error without knowing whether the device committed the prior write.

**Fix**  
Check the exact command length, valid DATA frame and matching byte count before transmitting. Require a separate final OKAY. Treat uncertain completion as an interrupted operation that needs reconciliation. Use bounded retries only where no mutation could have occurred. See reference 1.

**Acceptance test**  
Test short command writes, wrong DATA length, malformed frame, early OKAY and lost final ACK. No flash after a rejected handshake and no blind repeat after an uncertain commit.

### U08 · P1 · Notification Cancel can stop protection while work continues

**Conditional**  
`universal/service/FlashForegroundService.kt:35-56,137-155,176-213` · `universal/ui/UniversalHostScreen.kt:64-113` · `universal/ui/PartitionTab.kt:302-308,383-390` · `viewmodel/MiToolViewModel.kt:181-186,912-915,1290-1295,1339-1347,1563-1566,1744-1756`

The Cancel action emits an event with no replay and requests service shutdown immediately. MiToolViewModel handles Mi Flash and Assistant cancellation. Universal cancellation depends on the screen being composed, and its collector omits single-partition flashing and log collection. Opening idle Universal can stop a live Mi service. A critical single flash starts the service before confirmation. Mi cancellation deletes staging before the worker has joined.

**Fix**  
Make the operation owner manage service lifetime and route Cancel by operation ID, independent of composition. Acknowledge cancellation at a safe boundary, wait for the worker, then remove files, markers and wake lock in finally. Start only after permission, confirmation and lease acquisition. Hide unsupported cancellation actions.

**Acceptance test**  
Test Cancel on every notification with its screen closed, switching Mi to Universal, a rejected start, dismissing a confirmation and leaving the activity. Service lifetime must follow the actual worker.

### U09 · P1 · No timeout path for long background transfers

**Conditional**  
`app/src/main/AndroidManifest.xml:53-62` · `universal/service/FlashForegroundService.kt:35-80,179-206` · `universal/service/DownloadForegroundService.kt:28-57,116-129` · `app/build.gradle.kts:16-22`

Both foreground services declare dataSync and neither implements onTimeout. Android 15+ has a shared background time budget for this type. Expiry without prompt shutdown can terminate the app. Service starts are also wrapped in ignored results. This is a platform-dependent risk. See references 2 and 3.

**Fix**  
Keep downloads in the proper transfer category. Evaluate connectedDevice for real USB sessions when the documented prerequisites hold. Handle service start rejection explicitly. Add timeout handling, checkpoint recoverable work, mark interrupted USB state and stop promptly.

**Acceptance test**  
Use shortened test timeouts with simulated operations on API 35+. Verify no crash, stale progress, wake lock or automatic repeat of a device write. Exercise service start rejection separately.

### U10 · P2 · Download and Mi screens can start without a visible notification

**Conditional**  
`app/src/main/AndroidManifest.xml:11-16` · `universal/ui/UniversalHostScreen.kt:115-122` · `core/RomDownloader.kt:183-189` · `universal/service/DownloadForegroundService.kt:28-54` · `viewmodel/MiToolViewModel.kt:912-915,1563-1566`

The only POST_NOTIFICATIONS request found in production Kotlin is in Universal. On fresh Android 13+ installs the Download Hub and Mi flows can start first. A foreground service can start while the ordinary notification drawer lacks its progress and controls. This affects visibility and access to cancellation. See reference 9.

**Fix**  
Offer the notification request from a shared entry point when the first relevant operation starts. Explain the benefit and respect denial. Keep current progress and safe cancellation accessible in the app regardless of permission, including after navigation.

**Acceptance test**  
On fresh API 33 and 35 profiles, start from each entry point before opening Universal. Test grant, denial and dismissal. Progress should remain recoverable and permission dialogs must never repeat in a loop.

## Mi Assistant and sideload

### A01 · P0 · The server’s erase warning never reaches a confirmation

**Conditional**  
`core/MiAssistantClient.kt:144-151` · `viewmodel/MiToolViewModel.kt:1642-1669` · `ui/screens/AssistantScreen.kt:285,442-455,581-603`

The validation response computes eraseWarning for any flag other than zero. The caller logs the value, then proceeds directly to sideload. The separate ROM list may display a wipe label and manual wipe utilities have a dialog. Neither confirms the erase decision for the selected package at this point.

**Fix**  
Pause after validation for a dedicated decision when data loss is possible or unknown. Show the exact device, package and warning. Bind approval to this validation result and reject it on any change. Treat unknown policy as blocked until resolved.

**Acceptance test**  
Use mocked erase flag zero, positive, missing and malformed responses. Decline, dismissal, changed phone and changed package must send no sideload data.

### A02 · P1 · Official validation is lost on the stream fallback

**Conditional**  
`viewmodel/MiToolViewModel.kt:1581-1592,1654-1669,1705-1730` · `usb/UsbDeviceManager.kt:221-270`

Only the channel branch carries the validation ticket. If opening a file descriptor fails, the fallback copies input and calls ordinary sideload. A descriptor can also be a non-seekable pipe. A nonpositive size from the cursor prevents the Elvis fallback to descriptor length.

**Fix**  
Prepare one readable, seekable source before validation. Spool with free-space, cancellation and size checks when needed. Hash and send the same immutable bytes using the chosen protocol. Stop if required ticket handling is unsupported. Never silently downgrade.

**Acceptance test**  
Fake null, pipe, unknown size and regular descriptors. The official path must carry the mock ticket in every supported case or fail before transfer. Standard mode must remain distinct.

### A03 · P1 · Validated sideload can report success after an early close

**Conditional**  
`universal/fastboot/AdbProtocol.kt:1314-1417` · `viewmodel/MiToolViewModel.kt:1686-1703`

A close with no payload, certain invalid block requests and a closed transport can break the loop and reach Complete without a positive terminal reply. A timeout continues indefinitely. A short channel read is accepted, and nonnumeric short block messages can default to index zero.

**Fix**  
Use an explicit protocol state machine with bounded inactivity and overall deadlines. Require a supported positive terminal response. Reject invalid indices, arithmetic overflow and short reads. Distinguish transfer, installation pending, failure and user cancellation.

**Acceptance test**  
Simulate an immediate empty close, out-of-range block, silent recovery, truncated ZIP, failure marker and documented success. Only the last may reach verified success.

### A04 · P1 · Recovery mode, device metadata and ZIP readiness are conflated

**Conditional**  
`usb/UsbHub.kt:212-233,276-280` · `core/RecoveryRomInspector.kt:62-86` · `viewmodel/MiToolViewModel.kt:1365-1384,1404-1416,1500-1511,1548-1554,1594-1609` · `ui/screens/UnlockScreen.kt:55-56,424`

A normal Xiaomi ADB connection is projected as Mi Assistant, while a non-Xiaomi sideload transport is projected as disconnected in that view. Any nonempty ZIP is summarized as verified. The cached Assistant deviceInfo is reused when loaded without a device key. Unlock success can also remain set for the next phone. Official mode does have a later server check.

**Fix**  
Separate transport discovery, recovery capability, structural ZIP checks and remote validation. Scope cached eligibility, success and device info to one connection. Clear them on detach or identity change. Route standard recovery users to the supported sideload path.

**Acceptance test**  
Use two phones in sequence, normal ADB, stock recovery, generic recovery, arbitrary ZIP and a matching official fixture. No stale unlock success, device name or verified badge may survive a switch.

### A05 · P1 · Universal sideload can reuse an abandoned temporary ZIP

**Conditional**  
`universal/vm/UniversalViewModel.kt:1561-1609,1626-1655`

The stream fallback uses a fixed sideload_pkg.zip. A previous process death can leave it behind. If the next provider returns a null stream, the copy is skipped and a nonempty old file is still accepted for the new selection. Copying also lacks cooperative cancellation.

**Fix**  
Allocate a fresh private file per run. Require a successfully opened source, complete cancellable copy and validated association with the selected package. Remove abandoned owned temporary files on startup.

**Acceptance test**  
Leave a stale dummy file, then return a null stream for another URI. No sideload may start. Also cancel a slow copy and verify temporary cleanup.

### A06 · P1 · Legacy OTA validation uses HTTP despite application-layer encryption

**Conditional**  
`core/MiAssistantClient.kt:102-116,155-181,193-205` · `app/src/main/res/xml/network_security_config.xml:2-7`

The validation endpoint uses HTTP with an explicit network exception. The payload contains device details, including serial, and is encrypted at the application layer. The client also compares the SHA-1 value in the validation ticket. Neither fact supplies authenticated HTTPS transport for the full exchange. Endpoint compatibility remains untested.

**Fix**  
Confirm supported secure transport with the provider before changing the endpoint. Prefer authenticated HTTPS, remove the cleartext exception when possible, and reject insecure redirects. If no authenticated option exists, isolate or disable the affected online flow and disclose the limitation. Preserve ticket and package checks.

**Acceptance test**  
Use mocked endpoints. A downgrade, invalid ticket or changed policy must fail closed. Never enable global cleartext or relax certificate checks.

## Downloads and updates

### D01 · P0 · Interrupted downloads can reappear as Ready

**Conditional · Offline probe J1 · JVM behavior only**  
`core/RomDownloader.kt:150-169,246-279,292-317,371-387` · `ui/screens/DownloadHubScreen.kt:59-76` · `ui/screens/DownloadCommon.kt:199,326-342`

The downloader writes under the final name. A ranged download preallocates the full logical size before the first periodic checkpoint, which is roughly two seconds later. An unknown-length stream never persists a checkpoint. Restore marks any nonempty file without a sidecar DONE. This can promote a partial or unverified file after termination. JVM probe J1 confirms the file-length behavior.

**Fix**  
Use a private partial filename and durable metadata before the first byte. Persist the source identity, validated ranges, expected length and digest atomically. Promote only after complete transfer and successful applicable checks. Restore orphaned files as incomplete or awaiting verification. Record actual length for unknown totals.

**Acceptance test**  
Kill a fake download immediately after allocation, during first chunk, during verification and with unknown length. Restart and verify no partial item becomes actionable. Restart after confirmed completion as a positive control.

### D02 · P0 · Failed or absent verification still permits installation or ROM handoff

**Source trace**  
`core/RomDownloader.kt:129-142,165-167,398-425` · `ui/screens/DownloadCommon.kt:286-292,326-349,440-445,580-587` · `ui/navigation/MiToolNavGraph.kt:95-104`

Initial mismatch deletes the file, but failed re-verification leaves DONE with verified=false. Both install and ROM handoff are based on DONE. Another label treats the presence of a checksum as proof for a restored item with verified=null. The details dialog labels the resulting verification status as MD5 even for SHA-256.

**Fix**  
Use one shared eligibility rule on every screen and again at consumption. Distinguish unknown, unavailable, verified, stale and failed. Quarantine mismatches and require verification of any available digest against the current file. An absent hash must never appear verified. A digest alone does not establish publisher identity.

**Acceptance test**  
For each state, test a ROM and an APK in the list and detail surfaces. Mismatch, stale and pending inputs must not reach the installer or flasher. Change bytes after verification and check again.

### D03 · P1 · Parallel chunks are accepted without proving which bytes arrived

**Conditional**  
`core/RomDownloader.kt:200-224,246-257,320-365` · `core/RemoteZipExtractor.kt:498-509`

Workers check HTTP 206 and count bytes only after writing. They do not match Content-Range to the requested interval or stop an overlong body before it enters a neighboring chunk. Resume uses ID and length without a representation validator. The remote extractor also lacks exact range validation.

**Fix**  
Validate exact offsets, total, encoding and representation identity before combining parts. Enforce a hard write boundary and exact body length. Require a strong validator for combined responses, otherwise use one complete transfer or decline random access. Discard stale partials on change. See reference 4.

**Acceptance test**  
Serve wrong-offset equal-length 206, overlong, short, changed-validator and range-ignored responses from a local stub. No wrong range may overwrite an adjacent chunk or complete. Validate the final bytes on a good resume.

### D04 · P1 · Malformed resume metadata can break Download Hub

**Conditional**  
`core/RomDownloader.kt:150-169,246-255,310-317` · `ui/screens/DownloadHubScreen.kt:59-76`

Restore parses chunk tokens using toInt and inserts unchecked indices into a BitSet outside the read guard. It ignores the stored item ID while restoring. Direct sidecar writes are non-atomic and errors are discarded. The Hub calls restore from a launched effect without an outer per-record failure boundary.

**Fix**  
Use versioned, bounded and atomic metadata. Check the item identity, chunk count, positive total, file association and each index. Quarantine invalid records individually and report recoverable state. Never infer completion on parse failure.

**Acceptance test**  
Use an empty record, truncated header, bad integer, out-of-range index, wrong identity and valid neighboring entry. The screen should load and only the valid entry should resume.

### D05 · P1 · Hiding or restarting a job can orphan its worker

**Conditional**  
`core/RomDownloader.kt:68-71,85-125,173-197` · `ui/screens/DownloadCommon.kt:144-156` · `universal/service/DownloadForegroundService.kt:28-44,116-128`

Bulk remove can dismiss active tasks. Dismiss removes state without stopping the worker. The notification derives activity only from that list. Pause, resume and deletion cancel without waiting for old I/O to finish. A rapid restart can use the same path while an older worker still writes or reports state.

**Fix**  
Separate UI history from the active registry. Serialize operations by destination, give each worker a generation, close transport and join before deletion or restart. Remove finished job references. Allow hiding only terminal entries.

**Acceptance test**  
Stress pause/resume, select-all/remove, cancel/restart and duplicate starts with a delayed stream. Require one writer per destination, stable state and accurate notification lifetime.

### D06 · P1 · External names are reused as local paths and distinct downloads can collide

**Conditional**  
`core/HubCatalogs.kt:69-73,173-177,246-254` · `core/RomDownloader.kt:74-79,150-181` · `universal/script/PayloadDumper.kt:340-355,584-595,896-920` · `universal/vm/UniversalViewModel.kt:397-409` · `app/src/main/res/xml/file_paths.xml:2-7` · `ui/screens/DownloadCommon.kt:333-337,471-491`

Catalog filenames, decoded URL components, provider names and manifest partition names are used to form paths. Different release IDs can share the same basename and directory. The provider also declares broad cache and external roots. Access still requires a URI grant. No external access was attempted. If external app storage is unavailable, the fallback under internal filesDir has no matching files-path entry for sharing or handoff.

**Fix**  
Generate internal names from a stable unique identity. Keep display names separate, accept only safe single components, verify canonical containment before create, replace or delete, and reject duplicates. Restrict provider roots to dedicated export, update and download locations. Preserve existing user-owned files. Cover the dedicated internal fallback and handle missing files, unavailable receivers and failed URI creation.

**Acceptance test**  
Use synthetic duplicate, empty, invalid and nested display names in a temporary directory. No operation may affect a file outside its owned directory, and two equal basenames must restore to distinct correct items.

### D07 · P1 · Self-update reaches Ready even when checksum retrieval fails

**Conditional**  
`core/AppUpdater.kt:91-120,133-140,183-197,204-245` · `ui/components/UpdateUi.kt:101-113` · `.github/workflows/release.yml:159-170`

The release workflow emits SHA256SUMS.txt. The updater skips it when missing, unreachable, non-200 or lacking a matching line. It does not compare the downloaded length with the advertised asset size or perform its own package and signer preflight. This concerns app readiness. The operating system still performs its own checks.

**Fix**  
For this release channel require the expected checksum and exact bytes. Validate expected package, allowed signing identity and increasing version code before handoff. Keep Android installer checks. Handle missing installer or settings handlers and recheck cancellation before changing state. Offer the official releases page if verification is unavailable.

**Acceptance test**  
Mock missing manifest, malformed or missing entry, network outage, bad size, bad digest, wrong package, bad signer, cancellation and a correct release. Only the verified correct file can reach Ready.

### D08 · P1 · Root Manager can recommend or retry the wrong APK variant

**Conditional**  
`core/HubCatalogs.kt:189-201,223-228` · `ui/screens/RootManagerScreen.kt:111-123,165-176,198-209` · `ui/screens/DownloadCommon.kt:577-596` · `core/AppUpdater.kt:183-187`

The Root Manager picker uses substring matching, so x86 matches x86_64. With no known match it can recommend an arbitrary APK. The release card also groups all variant tasks and its Retry uses the recommended asset even if a different variant was selected. The app’s own updater has a stricter suffix check.

**Fix**  
Use explicit ABI metadata where available or parse exact ABI tokens with precedence for full names. Offer universal only when declared. Leave ambiguous builds for manual selection. Preserve the chosen asset ID and digest for retries and clearly label a change of build.

**Acceptance test**  
Inject supported ABIs into a pure matcher. Test x86 with reversed asset order, unsupported-only, universal and ambiguous names. Fail a manually selected alternate build. Retry must retain the selected ID and URL.

### D09 · P1 · A malformed module entry can interrupt the entire Download Hub

**Conditional**  
`core/HubCatalogs.kt:244-253,276-282,297` · `ui/screens/DownloadHubScreen.kt:59-76` · `ui/screens/ModulesDownloadScreen.kt:45,65-73,138-141`

Module parsing accepts any nonblank archive URL and converts numeric timestamps directly. Later, item creation decodes the filename with URLDecoder and calls Instant.ofEpochSecond. Invalid encoding or out-of-range time can throw. The Hub constructs all items after the guarded fetch, outside its error handling. One record can prevent restoration of unrelated catalogs.

**Fix**  
Validate and normalize each record once during ingestion. Parse URL path components without form-decoding valid plus signs. Bound timestamp values and handle unavailable dates. Skip unusable records with a count and isolate restoration errors by feed. Preserve cancellation.

**Acceptance test**  
Load mixed valid and malformed module fixtures, including a literal plus in a filename, an invalid escaped name and an out-of-range timestamp. Valid records and other catalogs must still load and report partial results.

### D10 · P2 · Changing storage permission or catalog availability hides download history

**Conditional**  
`core/RomDownloader.kt:74-79,150-181,237-244` · `ui/screens/DownloadHubScreen.kt:59-76` · `universal/ui/RomPickerSheet.kt:74-83,241-269`

Restore reconstructs paths from the current catalog and the current all-files permission. A previously downloaded file can disappear from the list when access changes, the current feed is unavailable offline or a release leaves the catalog. Dismissal also has no durable record, so a removed row can reappear. The free-space check credits the entire logical file length even for a preallocated file with little real data.

**Fix**  
Persist a small independent download ledger including destination, original asset, visibility, verified file identity and resumable state. Reconcile access changes without silently moving or deleting files. Show inaccessible entries and let the user reselect their location. Budget for remaining unallocated bytes and handle low space during writes.

**Acceptance test**  
Start with a confirmed file and a partial one. Restart offline, drop a release from the feed, grant and revoke file access, dismiss a row and simulate low space during resume. Entries should keep the same identity and recover safely.

## Firmware extraction and exports

### E01 · P0 · Local payload extraction can publish invalid image bytes

**Conditional**  
`universal/script/PayloadDumper.kt:304-310,630-685,719-733,799-805,841-855,959-989` · `core/RemotePayloadParser.kt:50-64,164-166,265-267,362-372`

The local path can skip operations without blob data, accept unsupported incremental operations, or write original compressed bytes if decoder construction or decoding fails. It does not parse the expected hashes in the local model. Local type 11 is tried as Zstd although the remote model and AOSP identify it as ZUCCHINI. Corrupt output can enter the Universal flash plan.

**Fix**  
Share one validated full-payload decoder. Reject delta operations without a verified base and refuse unknown or unsupported codecs. No undecoded fallback. Check complete operation output, applicable operation hashes, final partition size and supplied digest before publishing or flashing. See reference 5.

**Acceptance test**  
Test unsupported delta, malformed compressed data, incorrect operation hash, incorrect final hash and full supported payload. Both local paths and remote extraction must agree on valid expected bytes and reject unsupported inputs.

### E02 · P0 · ZERO tails can leave partition images shorter than declared

**Conditional · Offline probe J1 · JVM behavior only**  
`universal/script/PayloadDumper.kt:337-355,402-406,452-453,697-733,812-835`

Both local paths open a truncated file and call FileChannel.truncate with the desired larger size. That API cannot enlarge a file. ZERO and DISCARD operations are skipped while progress can still reach completion. An all-zero image can remain empty and a trailing zero region can be absent. See JVM probe J1 and reference 6.

**Fix**  
Initialize a fresh output to the exact supported logical length using an API that extends it. Validate extent bounds and final length, handle zero semantics explicitly, require full writes and verify the final hash. Reject unsupported discard semantics.

**Acceptance test**  
Test all-zero, first-block data plus a zero tail, a hole between data extents and a short write. Check logical length and every byte in both streaming and random-access modes.

### E03 · P1 · A small inspection request can try to buffer an entire ROM

**Conditional**  
`core/RemoteZipExtractor.kt:147-160,228-233,456-467,498-509` · `universal/script/PayloadDumper.kt:416-435,719-730,858-866`

The extractor requests the first 24 bytes. HTTP 200 is accepted at offset zero and fetchRange reads to EOF into a growing buffer. A range-ignoring server can return the whole ROM. Directory lengths can also cause large allocations. Locally, operation lengths are narrowed to Int for whole-blob buffers.

**Fix**  
Reject ignored bounded ranges before reading. Apply strict per-structure and total memory limits, checked conversions, output quotas and streaming decompression. Cancel and close the connection on excess. Bound concurrency by memory budget.

**Acceptance test**  
Use a small mocked response that advertises an unbounded body, oversized metadata, a legal small archive and a stream generating data on demand. Assert bounded bytes read, clear errors and no large heap allocation.

### E04 · P1 · Selective extraction lacks complete integrity and selection checks

**Conditional**  
`core/RemoteZipExtractor.kt:326-406` · `universal/script/RomZipExtractor.kt:710,1491-1506,1544-1586` · `core/RemotePayloadParser.kt:312-318,356-369,418-426`

Remote ordinary ZIP entries and the local direct-channel path can finish without matching output length and CRC. A missing local entry location is skipped. The remote payload code breaks on short decompressed data and can pad the remaining output. Its final SHA check helps when supplied, but cannot cover missing hashes.

**Fix**  
Verify exact requested identities and count, computed CRC for ZIP entries, declared lengths and complete payload extents. Distinguish a valid final partial block from premature EOF. Fail or report partial completion explicitly. Apply bounded arithmetic to offsets, sizes and expansion.

**Acceptance test**  
Test short stored content, bad CRC, missing second selection, truncated compressed extent and a valid non-block-aligned final image. No incomplete file may be shown as verified.

### E05 · P1 · Changing the URL can still extract from the earlier archive

**Conditional**  
`viewmodel/MiToolViewModel.kt:2248-2250,2297-2338,2353-2399` · `core/RemoteZipExtractor.kt:304-321` · `ui/screens/ExtractorScreen.kt:211-240,422-434`

Editing the URL leaves prior selections and archiveInfo in state. Both extraction paths can prefer the old resolved URL. A delayed inspection can also repopulate results after the input changes.

**Fix**  
Invalidate metadata, selection and summary on URL change. Cancel pending inspection, compare generation and source identity before applying results, and require inspection of the current input before export.

**Acceptance test**  
Inspect A, select an entry, paste B and try to save. Extraction must stay disabled until B is inspected. Repeat with A responding late and a cancelled picker.

### E06 · P1 · Failed exports can remove a good file or leave a partial image

**Conditional**  
`universal/script/RomZipExtractor.kt:1544-1589,1614-1649,1894-1921,1958-1979` · `viewmodel/MiToolViewModel.kt:2380-2428`

The direct path can truncate an existing same-name file. SAF and MediaStore delete matching outputs before a replacement succeeds. Remote extraction streams directly to the final URI and does not clean incomplete new output on failure. A cancellation or late digest failure can leave a misleading image.

**Fix**  
Default to a unique name. Stage under an owned temporary name, validate, then commit. Use the provider’s supported pending or rename mechanism. Never remove an old user file before a successful replacement. Clean only newly created incomplete items and report partial saves.

**Acceptance test**  
Pre-create a known file and inject cancellation, low space, hash failure and revoked access during replacement. The old hash must survive. No failed output should appear ready on any destination.

## Account and privacy

### S01 · P1 · Keystore failure can silently persist plaintext credentials

**Conditional**  
`core/SecretCipher.kt:26-59` · `data/repository/SettingsRepository.kt:85-90,177-201,224-227` · `tests/universal/fastboot/SecurityAndLockTest.kt:13-23` · `README.md:160,245`

Both key acquisition and encryption failures return the input. DataStore persists that value. The test accepts any nonempty fallback in a JVM without Android Keystore. Decryption failure returns empty while the stored signed-in state can survive with a user ID.

**Fix**  
Return a typed failure or keep the session in memory only. Never save a plaintext fallback. Migrate legacy values only after successful encryption. If keys are invalid, clear the affected credentials and request reauthentication. Inject the key provider in tests. See reference 7.

**Acceptance test**  
Force unavailable key, invalidated key, failed encryption and legacy migration. Inspect the test store for the absence of raw synthetic tokens. Confirm the UI does not advertise a usable saved session on failure.

### S02 · P1 · Changing accounts can retain old credentials and approval state

**Conditional**  
`viewmodel/MiToolViewModel.kt:245-271,290-327,390-445,458-482,1793-1807,2022-2032,2141-2149` · `data/repository/SettingsRepository.kt:165-203`

Absent new values are passed as null, meaning no update to the old preference. When a new account lacks a Community token the UI message changes but the old token may remain. Previous detected region, approval or a pending refresh can cross accounts. An armed request captures the old token while a replacement can be pasted independently.

**Fix**  
Replace the entire account record atomically on identity change. Track session generation, cancel or invalidate old requests and schedules, and reject stale writes after logout. Reset account-specific approval and wait state, and synchronize manual token changes across screens.

**Acceptance test**  
Use synthetic A and B sessions. B has no Community token. Reload the app, release a delayed A response and log out during refresh. No credential, old approval or scheduled request may cross identities.

### S03 · P1 · Native sign-in redirects do not constrain cookie destinations

**Conditional**  
`core/XiaomiUnlockClient.kt:159-195,394-445` · `ui/screens/XiaomiLoginScreen.kt:290-307` · `core/XiaomiCookieParser.kt:146-151`

The native ticket flow follows a returned location and subsequent redirects, rebuilding a combined Cookie header for every hop. A name-only map drops domain, path and secure attributes. The WebView host check does not govern this native path. This is a defensive review finding. No live credentials were used.

**Fix**  
Validate HTTPS and explicitly trusted service origins at every hop, including the first returned location. Use a standards-aware cookie store scoped by domain and path. Strip credentials on disallowed transitions and reject unexpected destinations. See reference 8.

**Acceptance test**  
Use an in-memory redirect stub and fake cookies. Check permitted relative redirects, a rejected origin, a non-HTTPS transition and expired cookies. Disallowed destinations must receive no authenticated request.

### S04 · P1 · Token fragments and device details reach logs and clipboard actions

**Source trace**  
`viewmodel/MiToolViewModel.kt:559,612,1377,1767-1789,2169-2181` · `ui/screens/UnlockScreen.kt:392-415` · `ui/screens/CommunityApplyScreen.kt:157-172,798-819` · `universal/fastboot/DeviceLogCollector.kt:131-170,231-259,270-297` · `universal/util/UniLogger.kt:101-132`

Unlock logs include a device-token prefix and serial. The screen exposes a longer prefix and copies the full value. The cookie paste field is plain while screenshot protection follows only the revealed-token state. Diagnostics include raw device logs and properties, and exports can also write a public Downloads copy. The review found no evidence of a complete account secret in an exported bundle.

**Fix**  
Redact at collection, remove token fragments and serials from routine logs, protect sensitive input surfaces and mark clipboard content sensitive where supported. Default to private exports. Offer a reviewed, redacted bundle and explicit public-save choice. Keep only necessary history.

**Acceptance test**  
Insert fake identifiers into every input and log source. Check stored history, export text, generated ZIP and screen states. Verify cancelling sharing leaves no unsolicited public copy.

### S05 · P2 · Clear Token signs out the whole Xiaomi account

**Source trace**  
`ui/screens/CommunityApplyScreen.kt:321-327` · `ui/navigation/MiToolNavGraph.kt:339-344` · `viewmodel/MiToolViewModel.kt:458-482,1793-1807` · `ui/screens/SettingsScreen.kt:87-93`

The delete icon is labeled Clear Token but invokes full account sign-out and removes all WebView cookies. Conversely, manually replacing the Community token updates one state holder and preferences while Settings reads the separate account object.

**Fix**  
Implement a scoped Community-token unlink that cancels dependent schedules, clears the relevant state in one transaction and preserves unrelated login credentials. Keep full sign-out as a separately labeled action.

**Acceptance test**  
Paste a token and check Settings immediately. Clear only that token, reopen the app and verify independent login remains. Then check explicit full sign-out.

## Mi Apply and timing

### T01 · P1 · An NTP failure can arm the timer without fallback consent

**Conditional**  
`viewmodel/MiToolViewModel.kt:1912-1918,2035-2055,2079-2090` · `core/timing/NtpClock.kt:151-177` · `ui/screens/CommunityApplyScreen.kt:254-286,634-639`

The arm path sets ntpFailedNeedsConfirm on failure, then continues into the armed state using the device clock. The UI separately asks whether to use it. When fallback is accepted the readiness chip still treats any non-null clock object as NTP Synced.

**Fix**  
Stop at a pending confirmation state. On explicit consent recompute the plan from the chosen source. Show distinct synced, device clock and unavailable labels with the source age. Prevent concurrent sync operations from replacing a newer result.

**Acceptance test**  
With a fake clock and failed sync, assert zero scheduling before confirmation. Decline must leave the timer idle. Accept must display device time and recompute the target.

### T02 · P1 · Overlapping schedules can bunch requests and block the UI

**Conditional**  
`core/timing/TriggerPlanner.kt:12-18,50-75` · `data/model/ApplyModels.kt:134-139` · `core/timing/BurstEngine.kt:50-56,71-75,115-130,243-263` · `viewmodel/MiToolViewModel.kt:2028-2032,2130-2151`

The scheduler processes every shot for one moment before considering the next. With the shipped Asia offsets, the first two moments are 300 ms apart while a default 20-shot group spans 1,900 ms. Overdue work can run immediately. The waiting loop is invoked from viewModelScope and can spin on the main thread for the final interval. The planner also moves all remaining moments to the next day if the first has already passed.

**Fix**  
Prefer a single explicit, rate-limited submission. Drop expired and duplicate work instead of catching up. Show the total and actual date before consent. Keep scheduling off the main thread and honor server cooldown, cancellation and account state. Do not increase concurrency or request rate.

**Acceptance test**  
Use a virtual clock and fake executor only. Check overlapping moments, launch between moments, process suspension, a server cooldown and cancellation. No catch-up burst or blocked UI is acceptable.

### T03 · P2 · Explicit rejection can become No response and HTTP failures are ambiguous

**Source trace**  
`core/XiaomiCommunityClient.kt:53-71,74-93,109-145` · `core/timing/BurstEngine.kt:183-225` · `core/timing/LatencyProbe.kt:36-54`

A rejected response is logged without contributing a distinct terminal outcome. If the final check is only Ready, the summary can remain NO_RESPONSE. The network layer parses bodies without requiring a successful status. The latency probe counts error status codes and averages missing TCP samples as zero.

**Fix**  
Separate transport errors, rejected requests, rate limits, invalid sessions and confirmed outcomes. Validate HTTP and application status together. Do not invent a default approval period. Exclude failed samples and use only available measurements or show unavailable.

**Acceptance test**  
Test all-rejected, HTTP 429, HTTP 500 with stale-looking data, malformed JSON, no response, HTTP-only latency and confirmed approval using fixtures. Respect Retry-After and stop on throttling.

### T04 · P2 · History updates can race and persist logs from earlier sessions

**Conditional**  
`data/repository/ApplyHistoryRepository.kt:27-42,73-91,107-124` · `viewmodel/MiToolViewModel.kt:458-475,1767-1782,2169-2181`

Record, delete and undo read and replace state independently on IO, then write the same JSON file. A concurrent save or interrupted write can lose changes. The last 120 entries come from a shared log buffer, which is not reset by sign-out.

**Fix**  
Serialize changes and use atomic replacement or a transactional store. Associate logs with a single run and account, redact before persistence and make retention clear. Surface persistence errors without losing the last good history.

**Acceptance test**  
Race completion with undo and deletion. Restart after a simulated failed write. Make two runs across two synthetic accounts and verify exact record membership and log isolation.

### T05 · P2 · Two parts of the UI clear the same keep-awake flag

**Conditional**  
`MainActivity.kt:38-49` · `ui/screens/CommunityApplyScreen.kt:156-173` · `viewmodel/MiToolViewModel.kt:2028-2032,2101-2136`

The activity controls the window flag from USB busy state, while Mi Apply sets or clears the same flag on composition and disposal. Opening an idle Mi Apply screen can clear a running USB operation’s request. Leaving that screen can also remove keep-awake while a timer is still armed in the view model.

**Fix**  
Combine active reasons in one activity-level owner. Show timer status beyond its tab. State what happens when the activity or process ends and do not silently resubmit missed requests.

**Acceptance test**  
Navigate among Apply, USB tools and Settings during simulated work, then complete each owner separately. The flag must stay set until the last active reason ends.

## UI, website and release automation

### R01 · P1 · Provider I/O can block a screen or throw during selection

**Conditional**  
`ui/screens/FlashScreen.kt:65-84` · `ui/screens/AssistantScreen.kt:70-79` · `universal/vm/UniversalViewModel.kt:1058-1065,2089-2111` · `viewmodel/MiToolViewModel.kt:2380-2388`

The picker callbacks issue synchronous provider queries on the UI path. Some lack exception handling. Single-file resolution may open a descriptor synchronously. Remote output is opened from a view-model coroutine before the extractor shifts to IO.

**Fix**  
Move queries, descriptor operations and stream open/close to IO. Recover from missing columns, revoked grants, null streams and exceptions. Use latest-selection-wins state and a visible cancellation option.

**Acceptance test**  
Use a slow fake provider, an exception, unknown length and a revoked URI while navigating. No crash or frozen frame, no reuse of a stale file and no main-thread provider access.

### R02 · P1 · Release cleanup can delete artifacts from unrelated workflows

**Source trace · Offline probe W1 · mocked release cleanup**  
`.github/workflows/release.yml:28-37,238-284`

`auto_remove` defaults to true. The run lookup is scoped to a workflow and branch. The artifact loop lists the entire repository and requests deletion of every listed artifact outside two run IDs. A missing prior-run lookup widens the deletion scope. Deleting while paginating can also skip records. Mock W1 selected artifacts from other workflows and branches even when the prior-run lookup failed.

**Fix**  
Remove repository-wide deletion, default cleanup off and prefer native retention. If retained, scope to explicit verified release-run IDs, collect all candidates before deletion and fail closed on lookup errors. Give cleanup a separate least-privilege context.

**Acceptance test**  
Dry-run only against a mocked inventory with a pull request build, another branch, old releases, running jobs and failed listing. Only explicitly eligible release artifacts may be selected. Never run live deletion as a test.

### R03 · P1 · Replacing a release deletes the existing tag before the replacement exists

**Conditional**  
`.github/workflows/release.yml:98-105,206-236` · `core/AppUpdater.kt:171-176`

When replace_existing is enabled, the workflow attempts to delete both the release and its tag before creating the new one. A later publication failure can leave users without the prior release. Reusing an existing version also makes a replacement invisible to clients already at that version.

**Fix**  
Prefer a new version and immutable tags. Stage and verify a draft and all checksums before publication. Require increasing versionCode and versionName. Preserve a rollback path and surface errors instead of ignoring deletion failures.

**Acceptance test**  
Use a mocked release client. Simulate failed upload, failed publication and duplicate version. The previous public release and tag must remain intact and the updater should detect an actual new version.

### R04 · P1 · The website can offer x86_64 when x86 is selected

**Source trace · Offline probe N1 · both site scripts**  
`site/js/main.js:98-128` · `site/js/app.min.js:543-559` · `site/index.html:1089-1096,1263`

The substring matcher assigns the x86_64 asset to both x86_64 and x86. Node probe N1 reproduced the incorrect mapping in both the source and shipped bundle. It depends on asset order and also occurs if only the 64-bit file exists. The Android app updater already uses a suffix check. D08 covers the separate Root Manager picker.

**Fix**  
Match the exact expected asset basename or ABI suffix. Do not silently substitute an incompatible file. Rebuild the served app.min.js and update its cache version. Mark an unavailable ABI explicitly.

**Acceptance test**  
Run all permutations of the five ABI files, then remove each one individually. Check both displayed filename and actual URL in the deployed bundle.

### R05 · P2 · Docs, privacy wording and automated checks disagree with the shipped project

**Source trace**  
`README.md:13-24,50,146-160,188-195,245` · `CONTRIBUTING.md:16-19` · `core/AppUpdater.kt:54-56` · `ui/navigation/MiToolNavGraph.kt:65` · `core/HubCatalogs.kt:12-20,259-263` · `.github/workflows/release.yml:13-16,130-143`

README and contribution links target Mi-Tool while site and updater target Mi-Tool-Plus. The CI badge refers to ci.yml, absent from this archive. Only the manual release workflow is present. Network descriptions omit automatic update and catalog requests. Broad checksum and encryption claims exceed some paths.

**Fix**  
Confirm the canonical repository, update references and document the actual network, verification and fallback behavior. Add a read-only push and pull-request workflow with full lint, debug assembly and tests. Keep signing secrets out of that workflow.

**Acceptance test**  
Validate links and commands from a fresh checkout. A failing test must block the check. Confirm the documented endpoints match expected traffic and the release workflow still verifies all intended APKs.

### R06 · P2 · Catalog cache writes can replace valid data with unusable content

**Conditional**  
`core/HubCatalogs.kt:20-40` · `core/RomCatalog.kt:65-93` · `ui/screens/DownloadHubScreen.kt:59-75`

The shared JSON loader checks syntax before saving but does not validate the catalog schema first. A syntactically valid error object can replace the last good response. Fresh-cache reads bypass the network path. Direct cache writes and parallel loads can also expose partial content.

**Fix**  
Validate required fields, nonempty expected content and sane size limits before atomic replacement. Coordinate one load per feed. Invalidate an unreadable fresh cache and retry. Show stale/offline state without claiming live availability.

**Acceptance test**  
Start with a good cache and then return an empty object, a truncated file, a failed refresh and overlapping requests. The last good catalog should remain usable with an accurate freshness label.

### R07 · P2 · Links from catalogs can fail without a recovery path

**Conditional**  
`ui/screens/RecoveryDownloadScreen.kt:161-167` · `ui/screens/RootManagerScreen.kt:181-185` · `ui/screens/ModulesDownloadScreen.kt:142-144,246-249` · `core/HubCatalogs.kt:189-201,282-291`

Recovery guide and Root Manager page actions send catalog strings directly to ACTION_VIEW. An empty, unsupported or unhandled destination can throw on tap. Some module actions swallow the exception and leave the user without feedback.

**Fix**  
Centralize link handling. Validate allowed HTTPS destinations for each action, disable absent links, handle unavailable browsers and show a useful error or a safe copy option. Use the same behavior in dialogs and list cards.

**Acceptance test**  
Provide missing links, invalid URIs, an unsupported scheme, a browser-free test environment and a valid HTTPS page. No tap should crash, silently fail or open an unexpected app.

## Verification record

### Snapshot and scope

| Field | Evidence |
|---|---|
| Input | `Mi-Tool-Plus-main(1).zip` |
| SHA-256 | `765aa7ab5f1d634b6732173ca73042d51c3d910d1df23de1ee457a5ef4ae9f7c` |
| Archive comment | `a06d5868ca604198181856ea81f4478d1c665942` · remote revision unverified |
| Android config | Minimum API 26, target 37, compile 37 with minor level 2. Version 2.2.0, code 4. |
| Inventory | 261 ZIP entries including directories, 199 files. 77 production Kotlin files with 34,564 lines and 11 test Kotlin files with 2,848 lines. |
| Test inventory | 74 `@Test` annotations in 9 test classes. No `app/src/androidTest` suite in the archive. |

The review traced high-impact workflows across Mi Flash, Universal Flasher, scripts, USB discovery, Fastboot, ADB, Assistant, download and update handling, firmware extraction, account state, unlock UI, Mi Apply, persistence, release automation and the included download site. Inventory covers the entire archive. Review depth was highest where code can change device state, persist credentials or publish files. No exhaustive line-by-line correctness guarantee is possible. Third-party binaries, device firmware and remote service internals were outside scope.

### What ran

| Check | Observed result |
|---|---|
| Archive integrity | ZIP CRC check passed. Each of the 199 extracted files was byte-compared with its original ZIP entry after the audit. |
| Source references | Every cited file resolved. All 422 line selections were checked against source lengths across 70 named files. This checks location accuracy, independent of the runtime behavior. |
| Structured files | 11 XML files, 5 YAML files, one TOML and the web manifest parsed. Syntax checks do not establish Android resource or workflow semantics. |
| Website | Six JavaScript files passed `node --check`. Static checks found no missing target among 31 local href/src/data-src references, broken internal anchors or duplicate IDs. See N1 for the behavior defect. |
| Release shell | 11 shell blocks passed Bash syntax checks after placeholder substitution. The version extraction and changelog logic found a nonempty 2.2.0 section. Only the cleanup block was exercised with a fully mocked external client. |
| Android build | **Blocked before Gradle started.** The wrapper attempted `https://services.gradle.org/distributions/gradle-9.9.3-bin.zip` and returned `java.net.SocketException: Network is unreachable`. No Android test, lint or assembly result was produced. |
| Local environment | OpenJDK 21.0.13.1 and Node 24.24.0 were available. No usable cached Gradle distribution, Android SDK platform, Kotlin compiler, ADB or emulator was found. The supplied release workflow selects JDK 17. |
| External/device behavior | No live Xiaomi login, token exchange, scheduling, endpoint checks, remote firmware download, release action, installer action or physical USB operation. No assessment of live endpoint uptime, dependency freshness or signing identity. |

### Offline probes

**J1 · File length and preallocation · D01 and E02**

A standalone Java program used a new throwaway file and the same relevant JVM file operations. It set an empty channel’s truncate length to 8,192, wrote one 4,096-byte extent, skipped the final zero region, then separately used RandomAccessFile.setLength on an empty file.

| Step | Measured logical length |
|---|---:|
| Empty channel after truncate to 8,192 | 0 bytes |
| After one data extent and a skipped final ZERO | 4,096 bytes |
| After setting length to 8 MiB with zero completed chunks | 8,388,608 bytes |

This confirms why the extractor must verify final logical length and why a downloader cannot infer completeness from that length. Android integration and individual filesystems still need tests. See reference 6.

**N1 · Website APK selection · R04**

Node executed the actual `applyReleaseData` body from both `site/js/main.js` and the served `site/js/app.min.js` with a stub renderer, version tag and synthetic assets. Each file ran through all 120 orderings of five APKs, plus 24 permutations for each of the five single-omission cases. The measurement inspected the resulting asset map. It did not download an APK or exercise a browser.

| Inputs | Wrong x86 mapping in source | Wrong x86 mapping in served bundle |
|---|---:|---:|
| All five assets | 60 / 120 | 60 / 120 |
| x86 absent | 24 / 24 | 24 / 24 |
| x86_64 absent | 0 / 24 | 0 / 24 |
| Any one of the other three assets absent, combined | 36 / 72 | 36 / 72 |

Only the x86 mapping failed. Each wrong result pointed at x86_64. These frequencies describe synthetic orderings. Actual user exposure depends on release asset order.

**W1 · Release retention · R02**

The final cleanup shell block ran in a process with an empty command search path and a shell function replacing every GitHub CLI call. A six-item inventory represented current and previous releases, an old release, another workflow, another branch and an active pull request. Every deletion request was captured as text. **No network or real deletion took place.**

| Mock lookup | Selected for deletion | Expected when correctly scoped |
|---|---|---|
| Current and previous IDs known | 4 artifacts including 3 unrelated items | At most the single eligible old release artifact |
| Previous-run lookup failed | 5 artifacts including the prior release | 0 until scope is known |

Both simulated runs exited successfully. The fix should make the second scenario skip cleanup with a visible diagnostic. Test the candidate-selection function alone before allowing any remote integration.

## Regression tests to add first

These starter tests use the current Kotlin APIs and JUnit 4. They specify proposed behavior and were **not compiled or executed** here. If a safer API returns an explicit rejection instead of null or a Boolean, assert that typed outcome and the absence of device calls. A test that simply empties every plan must also pass the positive controls.

Suggested destination — `app/src/test/java/com/maheshtechnicals/mitoolplus/core/AuditRegressionTest.kt`

```kotlin
package com.maheshtechnicals.mitoolplus.core

import com.maheshtechnicals.mitoolplus.data.model.FlashMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditRegressionTest {
    private fun zip(vararg names: String): ByteArrayInputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { z ->
            for (name in names) {
                z.putNextEntry(ZipEntry(name))
                z.write(byteArrayOf(1, 2, 3))
                z.closeEntry()
            }
        }
        return ByteArrayInputStream(bytes.toByteArray())
    }

    @Test fun f01_preserveModeRejectsCleanOnlyScript() {
        val scripts = mapOf("flash_all.sh" to "clean-only")
        assertNull(TgzRomParser.selectBestScript(scripts, FlashMode.SAVE_USER_DATA))
    }

    @Test fun f01_matchingPreserveScriptStillWins() {
        val scripts = linkedMapOf(
            "flash_all.sh" to "clean-only",
            "flash_all_except_storage.sh" to "preserve"
        )
        assertEquals("preserve",
            TgzRomParser.selectBestScript(scripts, FlashMode.SAVE_USER_DATA))
    }

    @Test fun f11_vendorMetadataKeepsItsExactTarget() {
        assertEquals("vbmeta_vendor",
            MiFlashRomManager.inferPartitionFromFilename("vbmeta_vendor.img"))
    }

    @Test fun f11_mixedOtaIsKeptOutOfFastboot() {
        val result = MiFlashRomManager.inspectZip(
            zip("payload.bin", "images/boot.img"), "mixed.zip"
        )
        assertTrue(result.isRecoveryOta)
    }

    @Test fun a04_genericZipDoesNotClaimVerification() {
        val result = RecoveryRomInspector.inspect(zip("notes.txt"))
        assertFalse(result.summary.startsWith("Verified", ignoreCase = true))
    }
}
```

The last two tests cover classification and labeling only. A real acceptance suite must reject bogus package bytes even when an entry has a recognizable filename. Add a separate test for the full F01 resolver because removing the selector fallback alone leaves the image-only fallback reachable. Retain the existing compatible package tests in `tests/MiToolUnitTest.kt` and add assertions on the final plan.

### Test infrastructure and release checks

| Layer | Minimum checks to record |
|---|---|
| Pure Kotlin | Parse fixture scripts without executing them. Compare complete ordered actions, effective options, approved plan identity and source digests. Add fixtures for A-only, A/B, unknown slot and multiple scripts. |
| Fake USB | Record target identity, generation, mode, operation ID, ordered calls and acknowledged byte counts. Inject disconnects and cancellation before and after each boundary. Reject any unapproved mutation and verify the next job can acquire the lease. |
| File and network fixtures | Use temporary files and a local stub server with valid, partial, changed, oversized and unsupported responses. Check length, digest and old-file survival. Inject process restart, insufficient space, slow SAF providers and null descriptors. |
| Account and timer | Inject synthetic account/session IDs, a fake protected store and a virtual clock. Check account switches, logout, stale responses, NTP failure, cancellation, rejections and cooldowns. No production requests. |
| Android UI | Configure a test runner and instrumentation dependencies first. Cover API 26, 29, 30, 33/34, 35 and the target API where available. Test permission denial, process recreation, navigation during work, split screen, large text, dark theme and TalkBack. |
| Packaging | Run minified and debug builds separately. Inspect arm64-v8a, armeabi-v7a, x86, x86_64 and universal packaging. Smoke-test native decompression, APK selection, expected package/version, installer refusal and checksum manifest names. Keep signing outside routine test runs. |
| Hardware sign-off | Only with separate authorization, use dedicated expendable OTG test devices. Begin with discovery and read-only checks. Require an independently reviewed recovery procedure and an approved test plan before any physical write. Emulators and mocks alone cannot establish real-device reliability. |

From a clean checkout with working wrapper access, JDK 17 and the configured Android SDK, run the following separate invocations. The build script enables ABI splits when any requested task name contains `release`.

```bash
bash ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon
bash ./gradlew :app:lintRelease :app:assembleRelease --no-daemon
```

Once instrumented tests and an isolated test emulator are configured, run `bash ./gradlew :app:connectedDebugAndroidTest --no-daemon`. Archive the test counts, lint report, failures and reproduction details. Do not report success from a skipped or empty suite. The existing release workflow invokes `lintVitalRelease`. Include full lint in routine validation as well.

**Exit criteria**

- Every P0 has a negative test that rejects the unsafe path and a positive control proving legitimate behavior. Unresolved write paths remain unavailable.
- Every shipped P1 has a tested resolution or the affected feature is held back. A verified failure cannot appear as successful in any screen, log or notification.
- A second operation always starts cleanly after failure or cancellation. A new phone, account, ROM or URL cannot inherit prior approval.
- The local build, test and lint results, device matrix and residual limitations are recorded against the exact candidate version. Ship decisions remain with the maintainer.

## Technical references

1. [AOSP Fastboot protocol](https://android.googlesource.com/platform/system/core/+/refs/heads/main/fastboot/README.md) — data phase and terminal replies for U07.
2. [Android foreground service timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout) — background dataSync limits and timeout handling for U09.
3. [Android foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types) — prerequisites for connected-device work in U09.
4. [RFC 9110, section 15.3.7.3](https://www.rfc-editor.org/rfc/rfc9110.html#section-15.3.7.3) — combining partial responses and representation validators for D03.
5. [AOSP update metadata schema](https://android.googlesource.com/platform/system/update_engine/+/refs/heads/main/update_metadata.proto) — operation numbers, source-dependent updates, extents and hashes for E01.
6. [Java FileChannel.truncate](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/nio/channels/FileChannel.html#truncate(long)) — behavior on extension requests for E02.
7. [Android Keystore](https://developer.android.com/privacy-and-security/keystore) — protected key handling for S01.
8. [Android URI validation guidance](https://developer.android.com/privacy-and-security/risks/unsafe-uri-loading) — scheme and destination validation for S03 and R07.
9. [Android notification permission](https://developer.android.com/develop/ui/compose/notifications/notification-permission) — foreground service visibility and permission behavior for U10.
