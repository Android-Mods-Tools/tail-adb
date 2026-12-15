// SPDX-License-Identifier: MIT
#ifndef TAILADB_TRANSPORT_WATCHDOG_H
#define TAILADB_TRANSPORT_WATCHDOG_H

#include <limits.h>
#include <stdbool.h>
#include <stdint.h>

enum {
  TAILADB_PROBE_WINDOW_MS = 9000,
  TAILADB_PROBE_COOLDOWN_MS = 5000,
  TAILADB_DEAD_GRACE_MS = 1500,
  TAILADB_TEARDOWN_GRACE_MS = 3000
};

enum tailadb_watchdog_action {
  TAILADB_WATCHDOG_NONE,
  TAILADB_WATCHDOG_RESTORE_KEEPALIVE,
  TAILADB_WATCHDOG_SHUTDOWN_ACTIVE,
  TAILADB_WATCHDOG_RECYCLE_BACKEND
};

struct tailadb_transport_watchdog {
  bool active, probe_active;
  int64_t probe_until_ms, last_probe_ms;
  bool dead_seen;
  int64_t dead_since_ms;
  bool shutdown_sent;
  int64_t shutdown_at_ms;
};

static inline void tailadb_watchdog_reset(struct tailadb_transport_watchdog *state) {
  *state = (struct tailadb_transport_watchdog){0};
}

static inline void tailadb_watchdog_attach(struct tailadb_transport_watchdog *state) {
  tailadb_watchdog_reset(state);
  state->active = true;
  state->last_probe_ms = -1;
}

static inline bool tailadb_watchdog_request_probe(struct tailadb_transport_watchdog *state,
                                                  int64_t now_ms) {
  if (!state->active || state->dead_seen || state->probe_active ||
      (state->last_probe_ms >= 0 && now_ms - state->last_probe_ms < TAILADB_PROBE_COOLDOWN_MS))
    return false;
  state->probe_active = true;
  state->probe_until_ms = now_ms + TAILADB_PROBE_WINDOW_MS;
  state->last_probe_ms = now_ms;
  return true;
}

static inline enum tailadb_watchdog_action
tailadb_watchdog_mark_dead(struct tailadb_transport_watchdog *state, int64_t now_ms,
                           bool immediate_shutdown) {
  if (!state->active)
    return TAILADB_WATCHDOG_NONE;
  if (!state->dead_seen) {
    state->dead_seen = true;
    state->dead_since_ms = now_ms;
    state->probe_active = false;
  }
  if (state->shutdown_sent)
    return now_ms - state->shutdown_at_ms >= TAILADB_TEARDOWN_GRACE_MS
               ? TAILADB_WATCHDOG_RECYCLE_BACKEND
               : TAILADB_WATCHDOG_NONE;
  if (immediate_shutdown || now_ms - state->dead_since_ms >= TAILADB_DEAD_GRACE_MS) {
    state->shutdown_sent = true;
    state->shutdown_at_ms = now_ms;
    return TAILADB_WATCHDOG_SHUTDOWN_ACTIVE;
  }
  return TAILADB_WATCHDOG_NONE;
}

static inline enum tailadb_watchdog_action
tailadb_watchdog_step(struct tailadb_transport_watchdog *state, int64_t now_ms, bool still_live) {
  if (!still_live)
    return tailadb_watchdog_mark_dead(state, now_ms, false);
  if (!state->active)
    return TAILADB_WATCHDOG_NONE;
  // 一時的な POLLERR が解消した場合、期限切れのまま再検査を繰り返さない。
  if (state->dead_seen) {
    tailadb_watchdog_attach(state);
    state->last_probe_ms = now_ms;
    return TAILADB_WATCHDOG_RESTORE_KEEPALIVE;
  }
  if (state->probe_active && now_ms >= state->probe_until_ms) {
    state->probe_active = false;
    // 復元後にも通常設定で動作する時間を確保する。
    state->last_probe_ms = now_ms;
    return TAILADB_WATCHDOG_RESTORE_KEEPALIVE;
  }
  return TAILADB_WATCHDOG_NONE;
}

static inline int tailadb_watchdog_timeout_ms(const struct tailadb_transport_watchdog *state,
                                             int64_t now_ms) {
  if (!state->active || (!state->probe_active && !state->dead_seen))
    return -1;
  int64_t deadline = state->probe_until_ms;
  if (state->dead_seen)
    deadline = state->shutdown_sent ? state->shutdown_at_ms + TAILADB_TEARDOWN_GRACE_MS
                                    : state->dead_since_ms + TAILADB_DEAD_GRACE_MS;
  int64_t remaining = deadline - now_ms;
  return remaining <= 0 ? 0 : remaining > INT_MAX ? INT_MAX : (int)remaining;
}

#endif
