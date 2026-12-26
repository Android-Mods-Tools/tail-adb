#!/usr/bin/env bash
# 使い捨ての Linux 環境でのみ実行し、Android や稼働中のホストでは実行しない。
set -euo pipefail
if [[ "$(uname -s)" != Linux || "$(id -u)" != 0 || -e /system/bin/sha256sum ]]; then
  echo 'Use a disposable Linux environment as root; Android is not a test host.' >&2
  exit 1
fi
test_root="$(cd "$(dirname "$0")/.." && pwd)"
test_output="$(mktemp -d)"
trap 'rm -rf "$test_output"' EXIT
for test_name in backend_status wireless_adb auth_policy recovery_io session_wait; do
  "${CC:-cc}" -std=c11 -Wall -Wextra -Werror -Wno-unused-function \
    -I"$test_root/tests/host_include" \
    "$test_root/tests/${test_name}_integration.c" -o "$test_output/$test_name" -ldl -pthread
  "$test_output/$test_name"
done
