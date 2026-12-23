# Hyper 64 for Android

Standalone single-player frontend for the seven SNK Hyper Neo Geo 64 games. Includes an ARM64 MAME 0.289 libretro core built with only the Hyper Neo Geo 64 driver, so the APK is about 29 MB, about half of it preview clips. You don’t need RetroArch. No games or BIOS are included.

## Install and play

Use an ARM64 Android 9 or newer device. Allow about 100 MB for the app plus space for your own game ZIPs. Installing a local APK may require allowing installs from your file manager. Open Hyper 64 and tap **Import ZIPs**, or **Import folder** to add everything at once. Choose your own MAME 0.289-compatible **hng64.zip** BIOS and one or more game archives. Keep them zipped and use separate files for each game.

| Game | ZIP |
| --- | --- |
| Road’s Edge | roadedge.zip |
| Samurai Shodown 64 | sams64.zip |
| Xtreme Rally | xrally.zip |
| Beast Busters – Second Nightmare | bbust2.zip |
| Samurai Shodown 64 – Warriors Rage | sams64_2.zip |
| Fatal Fury – Wild Ambition | fatfurwa.zip |
| Buriki One | buriki.zip |

Swipe the cabinet carousel, or use the D-pad or bumpers, to pick a game. The centred cabinet plays a preview clip with sound (tap Sound to mute). Tap it or press A to play. **Import folder** scans a picked folder and its subfolders for the eight ZIP names. The app copies archives into private storage. Long-press a cabinet, or the BIOS line, to remove its copy. The import check compares ZIP directory CRCs with unique ROM checksums from the MAME driver for the default Export BIOS. A warning means the set may be incomplete or for another revision. MAME performs the final check at launch.

Tap a game, acknowledge MAME warnings with an action button if prompted, press Coin, then Start. Tap pause or Android Back to resume, hide controls or quit. The left stick moves, steers or aims. Use the racing pedals and shift buttons or the shooter’s fire, pump and bomb buttons. With a gamepad, Select adds credit, Start begins play and A/B/X/Y map to arcade buttons 1–4. Use triggers for brake and gas, bumpers for views and stick clicks to shift. Physical input is assigned to player one.

The pause menu also has video settings, remembered between games:

- **Resolution** draws the 3D at 1×, 1.5×, 2×, 2.5×, 3×, 3.5×, 4×, 5× or 6× the arcade's 512×448. Sprites, text and 2D backgrounds keep their original pixels. The 3D is drawn by the CPU, so each step costs speed. Turn on **Show FPS** and pick the highest setting that stays near 59 FPS; the racing games need the most power. Sizes taller than the screen (above about 2.5× on a 1080p phone) smooth the edges of the 3D rather than add detail.
- **Screen filter** scales the picture to the screen on the GPU: Sharp (default, crisp pixels without uneven sizes), Smooth, Pixels or CRT (scanlines and a light RGB mask).

## Testing and known limits

All seven games have been run with real game data on ARM64 Android phones. As a check on the speed work, at least 1,599 frames of each game were compared before and after the changes at 1× resolution, and every frame was identical. Unit tests cover ZIP import: accepted names, missing checksums, invalid ZIPs and preserving existing files.

Speeds measured in the app on a Pixel 10a, where full speed is about 59 FPS:

| Game | Resolution | FPS |
| --- | --- | --- |
| Samurai Shodown 64 | 4× to 6× | about 59 |
| Buriki One | 4× | 58 |
| Road’s Edge | 3× | 59 |
| Road’s Edge | 4× | 53 |
| Xtreme Rally | 4× | 43 |

These are samples from parts of each game, so busier scenes can be slower. The games have not been systematically tested from start to finish, and only a few devices have been tried. MAME flags graphics and sound as imperfect for all seven games, and racing LAN play is unavailable.

If a game fails to launch, check the Android logs with `adb logcat -s Hyper64`.

## Build

Requirements: JDK 21, Android SDK platform 37.2, build tools 37.0.0, NDK 30.0.16248370 and CMake 3.30.3. Open the folder in Android Studio, or from a terminal:

```sh
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest      # ZIP import tests
./gradlew assembleRelease        # minified; signed if keystore.properties exists
```

Clone with `git clone --recursive`, or run `git submodule update --init` afterwards. The MAME core is compiled from the `third_party/mame` submodule, libretro/mame pinned at cc989eb (MAME 0.289), by `scripts/build_mame_core.sh`. The script builds only `src/mame/snk/hng64.cpp` (`SUBTARGET=hng64`) for arm64-v8a with the project's NDK and copies the stripped result into the APK as `libmame.so`. Gradle runs it automatically before the first build. That first build compiles MAME's shared emulator code and takes a while. MAME keeps its object files in `third_party/mame/build`, so later builds, including after `clean`, only relink. After changing the MAME source, build with `-Phyper64.rebuildCore`.

Hyper 64's changes to MAME live in `patches/mame` and are applied to the submodule by the script: `0001` lets the Android build use MAME's ARM64 recompiler, `0002` adds the internal resolution setting to the Hyper Neo Geo 64 renderer and makes it compose frames in the background on several CPU cores, and `0003` speeds up the emulated CPUs and stops idle timers from interrupting them thousands of times per frame. The core is optimised with ThinLTO and a profile recorded from the games; [scripts/profile](scripts/profile/README.md) explains how to renew it and how to measure speed.

For signed release builds create `keystore.properties` in the project root (gitignored):

```properties
storeFile=/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Use the same key for every release so updates install over earlier versions.

## License and dependencies

Frontend licensed under GNU GPL version 2 only. Game logos and preview clips are the property of SNK and are used only to identify the games. See assets/GPL-2.txt, assets/MAME.txt and the libretro header notice. Unofficial project, unaffiliated with SNK or MAMEdev.

libmame.so is built from libretro/mame source at https://github.com/libretro/mame/tree/cc989eb6a2682f4f49ed968cfe24176714c933bf (the `third_party/mame` submodule), with the changes in `patches/mame` applied, using `scripts/build_mame_core.sh`. See src/mame/snk/hng64.cpp for the driver and ROM definitions. MAME is licensed under GPL-2.0-or-later. See docs/legal in its source.
