// SPDX-License-Identifier: MIT
#ifndef TAILADB_TRANSPORT_HEALTH_H
#define TAILADB_TRANSPORT_HEALTH_H

#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <stdbool.h>
#include <stddef.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/socket.h>

static inline bool tailadb_transport_profile(int fd, int idle, int interval, int timeout_ms) {
  int enabled = 1, count = 3;
  return !setsockopt(fd, SOL_SOCKET, SO_KEEPALIVE, &enabled, sizeof(enabled)) &&
         !setsockopt(fd, IPPROTO_TCP, TCP_KEEPIDLE, &idle, sizeof(idle)) &&
         !setsockopt(fd, IPPROTO_TCP, TCP_KEEPINTVL, &interval, sizeof(interval)) &&
         !setsockopt(fd, IPPROTO_TCP, TCP_KEEPCNT, &count, sizeof(count)) &&
         !setsockopt(fd, IPPROTO_TCP, TCP_USER_TIMEOUT, &timeout_ms, sizeof(timeout_ms));
}

static inline bool tailadb_transport_health(int fd) {
  return tailadb_transport_profile(fd, 30, 10, 45000);
}

static inline bool tailadb_transport_probe_profile(int fd) {
  return tailadb_transport_profile(fd, 2, 2, 8000);
}

enum tailadb_transport_liveness {
  TAILADB_TRANSPORT_LIVE,
  TAILADB_TRANSPORT_DEAD,
  TAILADB_TRANSPORT_GONE
};

static inline enum tailadb_transport_liveness
tailadb_transport_inspect(int fd, dev_t expected_dev, ino_t expected_ino) {
  struct stat st;
  if (fstat(fd, &st) || !S_ISSOCK(st.st_mode) || st.st_dev != expected_dev ||
      st.st_ino != expected_ino)
    return TAILADB_TRANSPORT_GONE;
  struct pollfd descriptor = {.fd = fd};
#ifdef POLLRDHUP
  descriptor.events = POLLRDHUP;
#endif
  if (poll(&descriptor, 1, 0) > 0) {
    if (descriptor.revents & POLLNVAL)
      return TAILADB_TRANSPORT_GONE;
    if (descriptor.revents & (descriptor.events | POLLHUP | POLLERR))
      return TAILADB_TRANSPORT_DEAD;
  }
#ifdef TCP_INFO
  // SO_ERROR を読むと adbd に届くはずのエラーが消える。
  struct tcp_info info = {0};
  socklen_t length = sizeof(info);
  if (!getsockopt(fd, IPPROTO_TCP, TCP_INFO, &info, &length) &&
      length >= offsetof(struct tcp_info, tcpi_state) + sizeof(info.tcpi_state) &&
      info.tcpi_state != TCP_ESTABLISHED)
    return TAILADB_TRANSPORT_DEAD;
#endif
  return TAILADB_TRANSPORT_LIVE;
}

#endif
