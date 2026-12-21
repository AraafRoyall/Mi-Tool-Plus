# EDL module

Reserved feature area for the Royall Emergency Download (EDL) workflow.

Keep future EDL transport, protocol/session logic, programmer handling and UI isolated in this module. Do not place EDL code in ADB or Fastboot packages, and do not duplicate shared USB ownership without an explicit transport design.

This is a directory scaffold only; no EDL flashing implementation or binaries are included yet.
