# Compiler profile for the MAME core

`hng64.profdata` records which code runs while the games are played. `scripts/build_mame_core.sh` passes it to Clang (with ThinLTO), which makes the core about 15% faster. An outdated profile is harmless: functions that changed since are just compiled without it. After larger changes to `patches/mame`, or a new NDK, it can be renewed with an ARM64 phone and your own game files:

```sh
NDK=$ANDROID_HOME/ndk/30.0.16248370/toolchains/llvm/prebuilt/linux-x86_64/bin
DEV=/data/local/tmp/hyper64-profile
HYPER64_PROFILE_DIR=$DEV/prof scripts/build_mame_core.sh "$PWD/build/gen.so"
$NDK/aarch64-linux-android28-clang -O2 -Iapp/src/main/cpp scripts/profile/run_core.c -o build/run_core -ldl
adb shell mkdir -p $DEV/roms
adb push build/gen.so build/run_core scripts/profile/train.sh $DEV/
adb push /path/to/roms/*.zip $DEV/roms/
adb shell sh $DEV/train.sh
adb pull $DEV/prof build/prof
$NDK/llvm-profdata merge -sparse --compress-all-sections -o scripts/profile/hng64.profdata build/prof/*.profraw
adb shell rm -r $DEV
```

`run_core` is also a benchmark. It runs a game as fast as possible and prints the speed: `PLAY=1 THREAD=1 ASYNC=1 NOHASH=1 ./run_core ./libmame.so roms sams64 2100 1.0`. Without `NOHASH` it hashes every frame, and `HASH=file` writes the hashes, so two cores can be compared frame by frame.
