# Audit v2.2.0 - repair ledger

Status: **Fixed** (code + test), **Partial**, **Open** (not touched), **Hardware** (needs a real phone/server to verify).
"Test" = JVM unit test unless noted. Nothing here was flashed to a real phone, and no live Xiaomi request was made.

| ID | Status | What changed | Test / check | Remaining risk |
|---|---|---|---|---|
| F01 | Fixed | Mode-compatible script only; preserve plans touching userdata/metadata/wipe/lock refused; image-only fallback only for Keep Data | `AuditRegressionTest` f01_* | Universal path has its own selector (see F02) |
| F02 | Open | - | - | Universal Keep Data can still schedule userdata/metadata image writes |
| F03 | Fixed | Filename never selects a super wipe; mismatch refused; `super_empty` is critical; destructive fallbacks removed | code review, build | needs device to exercise |
| F04 | Fixed | Implicit opposite-slot deletion, resize-to-zero, no-space recovery and implicit snapshot-cancel removed from `FlashExecutor` | build + code review (no fake for `FlashExecutor`: needs Android Context) | Hardware |
| F05 | Open | - | - | missing/ambiguous source files still resolved late |
| F06 | Partial | `FlashPreflight` blocks unknown codename, ARB regression and relock with unknown ARB (Mi Flash) | `FlashPreflightTest` | Universal path still only warns |
| F07 | Open | - | - | slot setter/executor divergence unchanged |
| F08-F11 | Open | - | - | script control flow, wipe-super staging, stale second import, mixed ZIPs |
| F12 | Fixed | `FileMapIndex`: exact keys win, slotted files never alias the other slot, bare name only if unambiguous | `FileMapIndexTest` | scripts that relied on boot_a answering boot_b now report a missing file (intended) |
| F13 | Open | - | - | |
| F14 | Fixed | `CommandPolicy` shared by terminal UI and VM; VM refuses unconfirmed destructive commands; wipe result honest | `CommandPolicyTest` | other unsupported mutating commands are still passed through |
| F15 | Fixed | blank/invalid target gives empty plan | `TargetNameTest` | |
| F16, F17 | Open | - | - | |
| U01 | Open | - | - | reconnect identity binding not implemented |
| U02 | Fixed | short source no longer zero-padded | code review (needs USB fake) | Hardware |
| U03 | Fixed | sparse plan validates chunk shapes/sizes/block sum; split signature read; invalid sparse refused; small device limits honoured | `SparsePlanTest` | |
| U04 | Fixed (partial) | `UsbHub.tryAcquire/release`; reboot, slot switch, terminal use the lease | `UsbLeaseTest` | auto-probes and some Assistant commands still outside |
| U05-U08, U10 | Open | - | - | cancel/lease owner, result codes, handshake, notification cancel, permission prompt |
| U09 | Fixed | `onTimeout` in both foreground services | build | service type choice (connectedDevice) not changed; API 35 not exercised |
| A01 | Fixed | erase warning pauses for confirmation; decline sends nothing | build + code review | Hardware / Xiaomi server |
| A02-A04, A06 | Open | - | - | |
| A05 | Fixed | fresh spool file per run, stale files removed, null stream refused, cancellable copy | build | |
| D01-D09 | Fixed | (previous session) | `AuditRegressionTest` + emulator | D03 per-chunk validator only partly |
| D10 | Partial | free-space budget uses missing bytes only | | no persistent ledger |
| E01 | Fixed | delta op types refused; no undecoded fallback; Zstd-as-type-11 removed; short output rejected | `PayloadSafetyTest` | no operation/partition hash check |
| E02 | Fixed | `ensureLogicalLength` | `AuditRegressionTest` e02 | |
| E03-E06 | Open | - | - | |
| S01 | Partial | no plaintext fallback, injectable key | `SecurityAndLockTest` | signed-in flag with empty token may survive |
| S02-S05 | Open | - | - | |
| T01 | Fixed | arming stops until the device clock is accepted | build | UI chip label unchanged |
| T02-T05 | Open | - | - | |
| R01 | Open | - | - | |
| R02-R04, R06, R07 | Fixed | (previous session) | | |
| R05 | Partial | read-only `ci.yml` added | YAML parses | README links/network wording unchanged |

Emulator: debug build installs, Home, Download Hub (5 catalogs) and Mi Flash screens load, 0 crashes. USB, Mi Assistant and flashing paths cannot be run on the emulator.
