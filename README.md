# MiToolkit

**MiToolkit** is an Android toolkit for Xiaomi, Redmi, and POCO devices featuring a native HyperOS-inspired Miuix interface. It brings firmware discovery, ROM flashing, recovery flashing, device diagnostics, and Fastboot/ADB utilities together in one app.

## Features

- **Device Dashboard**
  - Displays live Fastboot and ADB device details (codename, product, bootloader/unlock status, slot, Android version, and system properties) with clean fallback states when disconnected.

- **Firmware Finder**
  - Search by device marketing name, model number, or codename with live autocomplete suggestions.
  - Fetches both the latest releases and full historical ROM archives (HyperOS & MIUI) across regions (Global, India, EEA, China, Indonesia, Russia, Taiwan, Turkey, and carrier/regional variants).
  - Filter by ROM type (**Fastboot** / **Recovery**) and region, with automatic Xiaomi CDN mirror resolution and link verification before downloading.

- **ROM Flasher**
  - Flash official Fastboot ROMs from an extracted folder (zero-copy direct directory access) or directly from `.zip` / `.tgz` archives with fast single-pass extraction.
  - Automatic codename detection and validation from flash scripts (`flash_all.sh`, `flash_all_except_storage.sh`, etc.) with live progress and console output.

- **Recovery Flasher**
  - Select and flash custom `recovery.img` files directly via Fastboot.

- **Fastboot Flasher**
  - Flash individual partition images (`boot`, `init_boot`, `vendor_boot`, `dtbo`, `vbmeta`, and more) with partition selection and slot support.

- **Bootloader Unlock**
  - Guided bootloader status checks and unlock utilities.

- **Command Console**
  - Interactive ADB and Fastboot command execution with live output logs.

- **Download Manager**
  - Built-in background ROM downloader with progress tracking, speed/ETA display, and MD5 hash verification.
