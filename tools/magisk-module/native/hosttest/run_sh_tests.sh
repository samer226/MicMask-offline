#!/bin/bash
# Runs the shpath / shhost tests on a PC (Linux glibc; CXX is clang++ by default, or CXX="zig c++" or CXX="python3 -m ziglang c++").
# The fake library is built twice: with a GNU hash (v2 functions) and with a SysV hash (v1 functions).
set -e
cd "$(dirname "$0")"
CXX=${CXX:-clang++}; CC=${CC:-clang}
O=$(mktemp -d)
$CC -shared -fPIC -fvisibility=hidden -Wl,--hash-style=gnu fake_shadowhook.c -o $O/libshadowhook.so
$CC -shared -fPIC -fvisibility=hidden -DFAKE_V1 -Wl,--hash-style=sysv fake_shadowhook.c -o $O/libshadowhook_v1.so
$CXX -std=c++17 -O1 -Wall -Wextra -I.. shpath_test.cpp ../shhost.cpp -ldl -o $O/shpath_test
$O/shpath_test $O/libshadowhook.so $O/libshadowhook_v1.so
