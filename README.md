# MiToolkit

> **Xiaomi Service Station** — USB-OTG দিয়ে host phone থেকে Xiaomi/Redmi/POCO flash, root, debloat এবং unlock করার Android app।

## Project Info
- **Package:** `dev.mitoolkit.app`  
- **Tech Stack:** Kotlin · Jetpack Compose · Miuix UI · Hilt · Room · DataStore · WorkManager
- **Min SDK:** 26 (Android 8.0)
- **PRD Version:** 0.0.01

## Phase Progress
- [x] **Phase 0 — Foundation** (Step 0.1 ✅)
- [ ] Phase 1 — Device Connection & Dashboard
- [ ] Phase 2 — Firmware Finder
- [ ] Phase 3 — Download Manager
- [ ] Phase 4 — Extract Tools
- [ ] Phase 5 — Bloatware Remover & Dialer
- [ ] Phase 6 — Fastboot Flashing
- [ ] Phase 7 — Recovery Flashing
- [ ] Phase 8 — Root / Unroot
- [ ] Phase 9 — Bootloader Unlock
- [ ] Phase 10 — Hardening & Release

## কীভাবে খুলবেন (AndroidIDE)
1. AndroidIDE খুলুন
2. **Open Project** → `/sdcard/XiaomiToolkit` সিলেক্ট করুন
3. Gradle sync হতে দিন (প্রথমবার কিছুটা সময় লাগবে)
4. Debug build run করুন

## ফোল্ডার স্ট্রাকচার
```
XiaomiToolkit/
├── app/
│   ├── build.gradle.kts
│   └── src/main/kotlin/dev/mitoolkit/app/
│       ├── MiToolkitApp.kt         ← Hilt Application
│       ├── MainActivity.kt
│       ├── AppEnums.kt             ← ThemeMode, AppMode
│       ├── FileLoggingTree.kt      ← File log writer
│       ├── data/local/preferences/ ← DataStore prefs
│       ├── di/                     ← Hilt modules
│       └── ui/
│           ├── theme/AppTheme.kt   ← Light/Dark/AMOLED/Monet
│           ├── navigation/         ← Screen routes + NavHost
│           └── screens/
│               ├── home/           ← 11-feature card grid
│               ├── disclaimer/     ← First-run warning
│               ├── settings/       ← Theme, Mode, Monet
│               ├── logs/           ← Live log viewer
│               ├── storage/        ← Storage manager
│               └── placeholder/    ← "Coming Soon" screen
├── gradle/
│   ├── libs.versions.toml          ← Version catalog
│   └── wrapper/
├── build.gradle.kts
└── settings.gradle.kts
```
