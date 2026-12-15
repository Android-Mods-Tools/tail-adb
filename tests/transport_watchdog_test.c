// SPDX-License-Identifier: MIT
#include "../native/transport_watchdog.h"

#include <assert.h>
#include <stdio.h>

int main(void) {
  struct tailadb_transport_watchdog state;
  tailadb_watchdog_reset(&state);
  assert(tailadb_watchdog_timeout_ms(&state, 0) == -1);
  assert(!tailadb_watchdog_request_probe(&state, 0));
  assert(tailadb_watchdog_step(&state, 0, false) == TAILADB_WATCHDOG_NONE);
  tailadb_watchdog_attach(&state);
  assert(tailadb_watchdog_timeout_ms(&state, 0) == -1);
  assert(tailadb_watchdog_request_probe(&state, 0));
  assert(tailadb_watchdog_timeout_ms(&state, 0) == 9000);
  assert(!tailadb_watchdog_request_probe(&state, 6000));
  assert(tailadb_watchdog_step(&state, 8999, true) == TAILADB_WATCHDOG_NONE);
  assert(tailadb_watchdog_timeout_ms(&state, 9000) == 0);
  assert(tailadb_watchdog_step(&state, 9000, true) == TAILADB_WATCHDOG_RESTORE_KEEPALIVE);
  assert(tailadb_watchdog_timeout_ms(&state, 9001) == -1);
  assert(!tailadb_watchdog_request_probe(&state, 13999));
  assert(tailadb_watchdog_request_probe(&state, 14000));
  assert(tailadb_watchdog_step(&state, 15000, false) == TAILADB_WATCHDOG_NONE);
  assert(!state.probe_active && state.dead_seen);
  assert(!tailadb_watchdog_request_probe(&state, 15001));
  assert(tailadb_watchdog_timeout_ms(&state, 15000) == 1500);
  assert(tailadb_watchdog_step(&state, 16499, false) == TAILADB_WATCHDOG_NONE);
  assert(tailadb_watchdog_step(&state, 16500, false) == TAILADB_WATCHDOG_SHUTDOWN_ACTIVE);
  assert(tailadb_watchdog_timeout_ms(&state, 16500) == 3000);
  assert(tailadb_watchdog_step(&state, 19499, false) == TAILADB_WATCHDOG_NONE);
  assert(tailadb_watchdog_step(&state, 19500, false) == TAILADB_WATCHDOG_RECYCLE_BACKEND);

  tailadb_watchdog_attach(&state);
  assert(tailadb_watchdog_step(&state, 0, false) == TAILADB_WATCHDOG_NONE);
  assert(tailadb_watchdog_step(&state, 1500, true) == TAILADB_WATCHDOG_RESTORE_KEEPALIVE);
  assert(!state.dead_seen && tailadb_watchdog_timeout_ms(&state, 1500) == -1);
  tailadb_watchdog_attach(&state);
  assert(tailadb_watchdog_mark_dead(&state, 1, true) == TAILADB_WATCHDOG_SHUTDOWN_ACTIVE);
  assert(tailadb_watchdog_mark_dead(&state, 3000, true) == TAILADB_WATCHDOG_NONE);
  assert(tailadb_watchdog_mark_dead(&state, 3001, true) == TAILADB_WATCHDOG_RECYCLE_BACKEND);
  tailadb_watchdog_reset(&state);
  assert(!state.shutdown_sent && !state.active && !state.dead_seen);
  assert(tailadb_watchdog_timeout_ms(&state, 5000) == -1);
  puts("Transport watchdog: PASS");
}
