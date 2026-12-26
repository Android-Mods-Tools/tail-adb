// SPDX-License-Identifier: MIT
// 使い捨ての Linux コンテナで監視処理と TCP の設定を検査する。
#define main supervisor_main
#include "../native/supervisor.c"
#undef main
#include "../native/transport_health.h"
#include <assert.h>

static int loopback(struct sockaddr_in *address) {
  int listener = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC | SOCK_NONBLOCK, 0);
  assert(listener >= 0);
  *address = (struct sockaddr_in){.sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK)};
  assert(!bind(listener, (struct sockaddr *)address, sizeof(*address)) && !listen(listener, 4));
  socklen_t size = sizeof(*address);
  assert(!getsockname(listener, (struct sockaddr *)address, &size));
  return listener;
}

static void health(int listener, struct sockaddr_in *address, struct backend *backend,
                   struct authorization *allow, const char *expected) {
  int client = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
  assert(client >= 0 && !connect(client, (struct sockaddr *)address, sizeof(*address)));
  health_reply(listener, backend, allow);
  char text[128] = {0};
  ssize_t size = read(client, text, sizeof(text) - 1);
  assert(size >= 0 && !strcmp(text, expected));
  close(client);
}

int main(void) {
  struct {
    struct nlmsghdr header;
    struct rtmsg route;
    struct rtattr attribute;
    unsigned index;
  } change = {.header = {.nlmsg_type = RTM_NEWROUTE},
               .route = {.rtm_family = AF_INET},
               .attribute = {.rta_type = RTA_OIF, .rta_len = RTA_LENGTH(sizeof(unsigned))},
               .index = 7};
  change.header.nlmsg_len = sizeof(change);
  assert(!tailadb_relevant_network_event(&change, sizeof(change), 9));
  assert(tailadb_relevant_network_event(&change, sizeof(change), 7));
  assert(tailadb_relevant_network_event(&change, sizeof(change), 0));
  assert(tailadb_relevant_network_event(&change, sizeof(change) - 1, 9));
  change.header.nlmsg_type = NLMSG_OVERRUN;
  assert(tailadb_relevant_network_event(&change, sizeof(change), 9));
  struct {
    struct nlmsghdr header;
    struct ifinfomsg link;
  } link = {.header = {.nlmsg_type = RTM_DELLINK}, .link = {.ifi_index = 8}};
  link.header.nlmsg_len = sizeof(link);
  assert(!tailadb_relevant_network_event(&link, sizeof(link), 9));
  assert(tailadb_relevant_network_event(&link, sizeof(link), 8));
  link.link.ifi_flags = IFF_POINTOPOINT;
  assert(tailadb_relevant_network_event(&link, sizeof(link), 9));
  struct {
    struct nlmsghdr header;
    struct ifaddrmsg address;
    struct rtattr attribute;
    uint32_t ip;
  } added = {.header = {.nlmsg_type = RTM_NEWADDR},
              .address = {.ifa_family = AF_INET, .ifa_prefixlen = 32, .ifa_index = 11},
              .attribute = {.rta_type = IFA_LOCAL, .rta_len = RTA_LENGTH(sizeof(uint32_t))}};
  added.header.nlmsg_len = sizeof(added);
  added.ip = inet_addr("192.168.1.4");
  assert(!tailadb_relevant_network_event(&added, sizeof(added), 9));
  added.ip = inet_addr("100.100.1.4");
  assert(tailadb_relevant_network_event(&added, sizeof(added), 9));
  struct sockaddr_in address;
  int listener = loopback(&address);
  struct backend backend = {.child = 42, .listener = -1, .control = -1};
  int pair[2];
  assert(!socketpair(AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC, 0, pair));
  backend.control = pair[0];
  struct control_message probe;
  struct authorization allow = {0};
  backend.active = true;
  backend.peers[0] = inet_addr("100.64.0.12");
  backend.peer_count = 1;
  health(listener, &address, &backend, &allow, ""); // 未登録の接続元には状態を返さない。
  assert(recv(pair[1], &probe, sizeof(probe), MSG_DONTWAIT) < 0 && errno == EAGAIN);
  backend.active = false;
  backend.peer_count = 0;
  // テストでは VPN の代わりにループバックを使う。実際の許可リストは Tailscale 以外を拒否する。
  assert(!parse_authorization("127.0.0.1", &allow));
  allow.count = 1;
  allow.addresses[0].s_addr = htonl(INADDR_LOOPBACK);
  health(listener, &address, &backend, &allow, "TAILADB_HEALTH\t1\tREADY\t42\n");
  assert(recv(pair[1], &probe, sizeof(probe), MSG_DONTWAIT) < 0 && errno == EAGAIN);
  backend.active = true;
  backend.peer_count = 1;
  backend.peers[0] = htonl(INADDR_LOOPBACK);
  health(listener, &address, &backend, &allow, "TAILADB_HEALTH\t1\tCHECK_ADB_SERVER\t42\n");
  assert(recv(pair[1], &probe, sizeof(probe), MSG_DONTWAIT) == sizeof(probe));
  assert(probe.type == CONTROL_PROBE && probe.peer == 1);
  assert(backend.probe_deadline == backend.probe_sent_at + 5000);
  backend.peers[0] = inet_addr("100.64.0.12");
  health(listener, &address, &backend, &allow, "TAILADB_HEALTH\t1\tREADY\t42\n");
  while (backend.peer_count < MAX_SESSIONS)
    backend.peers[backend.peer_count++] = inet_addr("100.64.0.13");
  health(listener, &address, &backend, &allow, "TAILADB_HEALTH\t1\tOTHER_HOST\t42\n");
  backend.peers[MAX_SESSIONS - 1] = htonl(INADDR_LOOPBACK);
  health(listener, &address, &backend, &allow, "TAILADB_HEALTH\t1\tCHECK_ADB_SERVER\t42\n");
  assert(recv(pair[1], &probe, sizeof(probe), MSG_DONTWAIT) < 0 && errno == EAGAIN);
  backend.probe_deadline = 0;
  maybe_probe_backend(&backend, backend.probe_sent_at + 4999, false);
  assert(recv(pair[1], &probe, sizeof(probe), MSG_DONTWAIT) < 0 && errno == EAGAIN);
  maybe_probe_backend(&backend, backend.probe_sent_at + 5000, false);
  assert(recv(pair[1], &probe, sizeof(probe), MSG_DONTWAIT) == sizeof(probe));
  assert(probe.type == CONTROL_PROBE && !probe.peer);

  // 送信待ちの間は応答期限を設けず、次の送信成功時に初めて計測する。
  backend.probe_deadline = 0;
  int64_t previous = backend.probe_sent_at;
  while (send(pair[0], &probe, sizeof(probe), MSG_DONTWAIT) == sizeof(probe)) {}
  assert(errno == EAGAIN || errno == EWOULDBLOCK);
  maybe_probe_backend(&backend, previous + 5000, false);
  assert(!backend.probe_deadline && backend.probe_sent_at == previous);
  while (recv(pair[1], &probe, sizeof(probe), MSG_DONTWAIT) == sizeof(probe)) {}
  maybe_probe_backend(&backend, previous + 5001, false);
  assert(backend.probe_deadline == previous + 10001);
  assert(recv(pair[1], &probe, sizeof(probe), MSG_DONTWAIT) == sizeof(probe));
  backend.child = 0;
  health(listener, &address, &backend, &allow, "TAILADB_HEALTH\t1\tWAITING\t0\n");

  int client = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
  assert(client >= 0 && !connect(client, (struct sockaddr *)&address, sizeof(address)));
  int accepted = accept(listener, NULL, NULL);
  assert(accepted >= 0 && tailadb_transport_health(accepted));
  struct stat st;
  assert(!fstat(accepted, &st));
  assert(tailadb_transport_inspect(accepted, st.st_dev, st.st_ino) == TAILADB_TRANSPORT_LIVE);
  int options[][4] = {{SOL_SOCKET, SO_KEEPALIVE, 1, 1},
                      {IPPROTO_TCP, TCP_KEEPIDLE, 30, 2},
                      {IPPROTO_TCP, TCP_KEEPINTVL, 10, 2},
                      {IPPROTO_TCP, TCP_KEEPCNT, 3, 3},
                      {IPPROTO_TCP, TCP_USER_TIMEOUT, 45000, 8000}};
  for (int phase = 0; phase < 3; phase++) {
    bool fast = phase == 1;
    assert(fast ? tailadb_transport_probe_profile(accepted) : tailadb_transport_health(accepted));
    for (size_t i = 0; i < sizeof(options) / sizeof(options[0]); i++) {
      int value = 0;
      socklen_t size = sizeof(value);
      assert(!getsockopt(accepted, options[i][0], options[i][1], &value, &size));
      assert(value == options[i][fast ? 3 : 2]);
    }
  }
  close(client);
  struct pollfd ended = {.fd = accepted, .events = POLLRDHUP};
  assert(poll(&ended, 1, 1000) == 1);
  assert(tailadb_transport_inspect(accepted, st.st_dev, st.st_ino) == TAILADB_TRANSPORT_DEAD);
  close(accepted);
  assert(tailadb_transport_inspect(accepted, st.st_dev, st.st_ino) == TAILADB_TRANSPORT_GONE);
  assert(dup2(listener, accepted) == accepted);
  assert(tailadb_transport_inspect(accepted, st.st_dev, st.st_ino) == TAILADB_TRANSPORT_GONE);
  close(accepted);

  backend.listener = listener;
  backend.control = pair[0];
  backend.active = true;
  memset(backend.token, 0x41, sizeof(backend.token));
  drop_backend(&backend);
  assert(backend.child == 0 && backend.listener == -1 && backend.control == -1 && !backend.active);
  assert(!backend.peer_count && !backend.probe_sent_at && !backend.probe_deadline);
  for (size_t i = 0; i < MAX_SESSIONS; i++)
    assert(!backend.peers[i]);
  for (size_t i = 0; i < sizeof(backend.token); i++)
    assert(!backend.token[i]);
  assert(fcntl(listener, F_GETFD) < 0 && errno == EBADF);
  assert(fcntl(pair[0], F_GETFD) < 0 && errno == EBADF);
  close(pair[1]);
  puts(
      "Recovery I/O: PASS (real health protocol, ACL, other host, TCP options, stale peer/FD cleanup)");
}
