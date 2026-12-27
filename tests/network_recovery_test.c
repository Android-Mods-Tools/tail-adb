// SPDX-License-Identifier: MIT
#include "../native/network_recovery.h"
#include <assert.h>
#include <stdio.h>

static void test_inspection_deadlines(void) {
  struct tailadb_recovery state = {0};
  assert(!tailadb_poll_timeout(&state, 100));
  tailadb_network_checked(&state, 100, true, false);
  assert(state.inspect_at == 15100);
  // 無関係なソケット通信が続いても検査の絶対期限は変わらない。
  for (int i = 101; i < 15100; i += 37)
    assert(tailadb_poll_timeout(&state, i) == 15100 - i);
  assert(!tailadb_poll_timeout(&state, 15100));

  tailadb_network_event(&state, 200);
  assert(state.inspect_at == 1100);
  for (int i = 201; i < 1100; i++)
    tailadb_network_event(&state, i);
  assert(state.inspect_at == 1100); // リンクの通知が続いても検査を延期しない。
}

static void check_next_delay(struct tailadb_recovery *state, bool available, bool unchanged,
                             int expected_ms) {
  int64_t now = state->inspect_at;
  tailadb_network_checked(state, now, available, unchanged);
  assert(tailadb_poll_timeout(state, now) == expected_ms);
}

static void check_event_at_limit(struct tailadb_recovery *state) {
  // 5分待ちの途中でも、前回の検査から1秒経っていれば通知の250ms後に検査する。
  int64_t event_at = state->last_inspected + 1000;
  tailadb_network_event(state, event_at);
  assert(state->network_dirty);
  assert(state->stable_checks == 0);
  assert(state->waiting_attempts == 0);
  assert(tailadb_poll_timeout(state, event_at) == 250);
}

static void test_waiting_backoff(void) {
  struct tailadb_recovery state = {0};
  check_next_delay(&state, true, false, 15000);
  check_next_delay(&state, true, true, 30000);

  const int delays_ms[] = {1000, 2000, 4000, 8000, 15000, 30000, 60000, 120000, 300000, 300000};
  for (size_t i = 0; i < sizeof(delays_ms) / sizeof(delays_ms[0]); i++)
    check_next_delay(&state, false, false, delays_ms[i]);
  assert(state.stable_checks == 0);
  assert(state.waiting_attempts == 8);
  check_event_at_limit(&state);
  check_next_delay(&state, false, false, 1000);
  check_next_delay(&state, true, false, 15000);
  assert(state.waiting_attempts == 0);
}

static void test_stable_backoff(void) {
  struct tailadb_recovery state = {0};
  const int delays_ms[] = {15000, 30000, 60000, 120000, 240000, 300000, 300000};
  for (size_t i = 0; i < sizeof(delays_ms) / sizeof(delays_ms[0]); i++)
    check_next_delay(&state, true, i != 0, delays_ms[i]);
  assert(state.stable_checks == 5);
  check_event_at_limit(&state);

  // 通知後は同じVPNでも15秒から再開し、次の検査から再び間隔を延ばす。
  check_next_delay(&state, true, true, 15000);
  assert(!state.network_dirty);
  assert(state.stable_checks == 0);
  check_next_delay(&state, true, true, 30000);

  // 通知がなくてもVPNの変更を検出したら初期間隔に戻す。
  check_next_delay(&state, true, false, 15000);
  assert(state.stable_checks == 0);
}

int main(void) {
  test_inspection_deadlines();
  test_waiting_backoff();
  test_stable_backoff();

  struct tailadb_recovery state = {0};
  int64_t now = 1000;
  tailadb_bind_retry(&state, now);
  tailadb_network_event(&state, now);
  assert(tailadb_poll_timeout(&state, now) == 1000); // アドレス変更時もbindの再試行間隔を守る。
  assert(tailadb_transient_bind_error(EADDRNOTAVAIL));
  assert(tailadb_transient_bind_error(ENETDOWN));
  assert(!tailadb_transient_bind_error(EACCES));
  assert(!tailadb_transient_bind_error(EADDRINUSE));

  state.child_started = now;
  assert(tailadb_child_failed(&state, now + 10));
  state.child_started = now + 1000;
  assert(tailadb_child_failed(&state, now + 1010));
  state.child_started = now + 3000;
  assert(!tailadb_child_failed(&state, now + 3010)); // 短時間に3回異常終了したら停止する。
  state.child_started = now + 5000;
  tailadb_child_stable(&state, now + 65000);
  assert(state.child_failures == 0);
  assert(tailadb_child_failed(&state, now + 65001));
  assert(state.child_failures == 1); // 安定稼働後の異常終了は1回目として扱う。
  puts("Network recovery: PASS (deadlines, flaps, backoff, bind errors, stable/crashing child)");
}
