#!/system/bin/sh
# Runs on the phone, from a folder holding run_core, gen.so (the instrumented core) and roms/.
# Plays every game with scripted input, three at a time, and leaves the counters in prof/.
cd "$(dirname "$0")" || exit 1
rm -rf prof; export PLAY=1 THREAD=1 ASYNC=1 EXIT=1
train() { LLVM_PROFILE_FILE=prof/$1_$3.profraw ./run_core ./gen.so roms $1 $2 $3 $2 2>/dev/null | grep TOTAL; }
train sams64 2500 1.0 & train roadedge 2700 1.0 & train buriki 2300 1.0 & wait
train xrally 2900 1.0 & train sams64_2 2300 1.0 & train bbust2 2100 1.0 & wait
train fatfurwa 2400 1.0 & train sams64 2100 2.0 & train buriki 2200 1.5 & wait
ls prof
