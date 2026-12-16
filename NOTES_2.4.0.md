# Mi Tool Plus 2.4.0 notes

- B1 uses one final reboot task builder for generated ROM plans and provided scripts. Both paths preserve Recovery as selected. The chip and status text already read the selected target.
- The sandbox could not resolve GitHub for the Leaf Flasher clone. The GitHub connector returned reference commit `8dc4320` for B1.
- The workspace Gradle cache is read-only. With a writable copy of the cached distribution and dependencies, both required B1 Gradle commands stopped before compilation because the sandbox denied socket creation for Gradle's file-lock service.
- Compiled the B1 source and regression test directly against cached project dependencies using Kotlin 2.4.21. JUnit passed all four tests in `UniversalScriptRegressionTest`, including the two B1 cases.
- A direct JUnit run of the compiled test suite reported 113 tests and one failure. The existing HTTP Range fixture could not open its loopback server socket. The optional real-ROM benchmark had no fixture.
- B1 remains in the working tree pending the required Gradle checks. The workspace Git metadata is read-only in this session.

## B2 onward

- This checkout contains the B1 changes in the working tree and its visible Git history ends at `e537e21`. B1 was carried forward without edits to its implementation.
- The offline reference was supplied as `leaf_reference_v2.4.0_to_v2.7.0.zip`. Extracted and consulted it from scratch storage.
- Retried Gradle normally and with a writable offline cache. The same Gradle file-lock socket restriction remains. The checkout's Git metadata is read-only. Proceeded with direct Kotlin and JUnit verification and left changes in the working tree as requested.
- B3 shares its implementation and fixtures with T2. The Universal Flasher's existing archive labels were kept during Phase 1.

### Implementation decisions

- B2 stops on the first rejected RAW or logical operation. A confirmed logical delete can continue only when Fastboot explicitly reports a missing partition.
- T1 serializes reconnect waits and Fastboot verification. The reconnect guard always clears in `finally`. USB attachment and permission callbacks still serve the shared UsbHub through the existing manager; the operation lock is the same.
- T2 flattens archive entry names into the private extraction directory, compares duplicate contents, limits nesting and disk usage, and removes staging files. Partition-tab selective archive extraction continues to use its ZIP path. The stored-ZIP payload path remains seekable and zero-copy.
- T3 expands static loops and leaves runtime `for /f`, nested control blocks and unresolved substitutions out of the executable plan. The specified `OTH=a` / `CUR=b` placeholders are visible in the expanded commands when used.
- T4/T5 remove pre-existing implicit resize, create and delete operations from ROM, single-image and terminal-image flashing. The existing snapshot-cancel preparatory command for a super wipe is included in the reviewed command list. Wipe-super uses the reviewed wire command only. The executor rejects destructive operations missing from the current confirmation.
- A1 keeps the super-wipe operation outside the image Skip control. Boot-chain and critical images require a warning before exclusion. Changes to the plan invalidate a previous confirmation.
- A2 uses the existing USB-locked reboot path to switch into FastbootD. A successful reconnect returns the user to the ROM summary for a new start.
- A3 probes the target's `su` only when the Tools switch is enabled and uses fixed commands for root fallbacks. A4 selects eight payload workers only when Android reports a non-low-RAM device and the existing heap guard allows it.

### Release verification

- Required Gradle debug and release invocations could not start because the sandbox blocks Gradle's file-lock socket. There is no verified R8 APK or refreshed screenshot set from this run.
- Final direct Kotlin compilation succeeded. Direct JUnit reported 128 tests and one failure at loopback socket creation in the existing HTTP Range fixture. The targeted 61-test run covering the Universal Flasher, archives, payload, USB lease and command policy passed. The optional real-ROM benchmark had no fixture.
- Reviewed the diff against Sections 2 and 8. The Android manifest and USB device filter are unchanged.
- The real-device matrix remains open. Load a Xiaomi fastboot TGZ, a HyperOS ZIP with payload.bin, and a 7z ROM. Review a loop-based flash_all.bat and Port ROM with my_product. Verify Bootloader to FastbootD prompts once and works with Always open, Recovery after flash reaches recovery, and the signed R8 release APK installs and completes a flash.

### FastbootD image resize regression

- At baseline `e537e21`, `FlashExecutor.kt:441` resized the flash target and `:455` created it if missing. `UniversalViewModel.kt:1384` resized a single-image target, `:1388` created it if missing, `:1394` deleted opposite-slot logical partitions, `:1396` retried the resize, and `:1398–1399` deleted and then recreated the selected target. The terminal image path at `:2051–2052` resized the target and created it on resize failure.
- Flasher defaults to including image-bound resize steps and offers a switch to turn them off. Partition retains its dedicated Resize & Flash review. The executor checks the confirmed target against the next flash and recalculates the resize size before dispatch. Sparse images use the expanded length from the header, and raw images use the file length. A missing or ambiguous slot prevents an unsuffixed resize unless FastbootD positively reports that the partition is unslotted. Ordinary terminal image flashing sends the image flash as entered.
