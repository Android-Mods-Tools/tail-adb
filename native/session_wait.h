// SPDX-License-Identifier: MIT
#ifndef TAILADB_SESSION_WAIT_H
#define TAILADB_SESSION_WAIT_H

#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <stdbool.h>
#include <stdint.h>
#include <time.h>
#include <unistd.h>

// One listener thread waits for the current authenticated transport to close.
// The pipe is private, nonblocking and close-on-exec; shell children never inherit it.
struct tailadb_session_wait {
  int read_fd;
  int write_fd;
};

static inline bool tailadb_session_wait_init(struct tailadb_session_wait *state) {
  int descriptors[2];
  if (pipe(descriptors))
    return false;
  for (unsigned i = 0; i < 2; ++i) {
    int flags = fcntl(descriptors[i], F_GETFL);
    if (flags < 0 || fcntl(descriptors[i], F_SETFL, flags | O_NONBLOCK) ||
        fcntl(descriptors[i], F_SETFD, FD_CLOEXEC)) {
      int saved = errno;
      close(descriptors[0]);
      close(descriptors[1]);
      errno = saved;
      return false;
    }
  }
  state->read_fd = descriptors[0];
  state->write_fd = descriptors[1];
  return true;
}

static inline bool tailadb_session_wait_signal(const struct tailadb_session_wait *state) {
  char byte = 1;
  ssize_t result;
  do {
    result = write(state->write_fd, &byte, sizeof(byte));
  } while (result < 0 && errno == EINTR);
  // A full pipe already contains the notification; the writer must never block.
  return result == 1 || (result < 0 && (errno == EAGAIN || errno == EWOULDBLOCK));
}

static inline int64_t tailadb_wait_now_ms(void) {
  struct timespec now;
  if (clock_gettime(CLOCK_MONOTONIC, &now))
    return -1;
  return (int64_t)now.tv_sec * 1000 + now.tv_nsec / 1000000;
}

// 未認証データには触れず、通知は 1、切断は 0、期限切れは 2、失敗は -1 を返す。
static inline int tailadb_session_wait_poll_timeout(const struct tailadb_session_wait *state,
                                                    int peer, int timeout_ms) {
  int64_t deadline = 0;
  if (timeout_ms > 0) {
    int64_t now = tailadb_wait_now_ms();
    if (now < 0)
      return -1;
    deadline = now + timeout_ms;
  }
  short peer_events = 0;
#ifdef POLLRDHUP
  peer_events |= POLLRDHUP;
#endif
  struct pollfd descriptors[] = {{.fd = peer, .events = peer_events},
                                 {.fd = state->read_fd, .events = POLLIN}};
  for (;;) {
    int result = poll(descriptors, 2, timeout_ms);
    if (!result)
      return 2;
    if (result < 0) {
      if (errno != EINTR)
        return -1;
      if (timeout_ms >= 0) {
        int64_t now = tailadb_wait_now_ms();
        if (now < 0)
          return -1;
        if (now >= deadline)
          return 2;
        timeout_ms = (int)(deadline - now);
      }
      continue;
    }
    short gone = POLLHUP | POLLERR | POLLNVAL;
#ifdef POLLRDHUP
    gone |= POLLRDHUP;
#endif
    if (descriptors[0].revents & gone)
      return 0;
    if (descriptors[1].revents & (POLLHUP | POLLERR | POLLNVAL)) {
      errno = EIO;
      return -1;
    }
    if (descriptors[1].revents & POLLIN) {
      char bytes[128];
      for (;;) {
        ssize_t count = read(state->read_fd, bytes, sizeof(bytes));
        if (count > 0 || (count < 0 && errno == EINTR))
          continue;
        if (count < 0 && (errno == EAGAIN || errno == EWOULDBLOCK))
          return 1;
        errno = EIO;
        return -1;
      }
    }
  }
}

static inline int tailadb_session_wait_poll(const struct tailadb_session_wait *state, int peer) {
  return tailadb_session_wait_poll_timeout(state, peer, -1);
}

#endif
