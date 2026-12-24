// SPDX-License-Identifier: MIT
#define TAILADB_HOST_AUTH_TEST 1
#define constructor unused
#include "../native/policy.c"
#undef constructor

#include <assert.h>
#include <stdatomic.h>
#include <sys/wait.h>

struct pending_accept {
  int fd;
  struct sockaddr_in peer;
  atomic_int result;
};

static void *accept_pending(void *data) {
  struct pending_accept *pending = data;
  atomic_store(&pending->result,
               accepted(pending->fd, (struct sockaddr *)&pending->peer, sizeof(pending->peer)));
  return NULL;
}

static void tcp_pair(int *server, int *client) {
  int listener = socket(AF_INET, SOCK_STREAM, 0);
  assert(listener >= 0);
  struct sockaddr_in local = {.sin_family = AF_INET, .sin_addr.s_addr = htonl(INADDR_LOOPBACK)};
  assert(!bind(listener, (struct sockaddr *)&local, sizeof(local)));
  assert(!listen(listener, 1));
  socklen_t length = sizeof(local);
  assert(!getsockname(listener, (struct sockaddr *)&local, &length));
  *client = socket(AF_INET, SOCK_STREAM, 0);
  assert(*client >= 0 && !connect(*client, (struct sockaddr *)&local, sizeof(local)));
  // Bypass the interposed listener wrapper; accepted() is the function under test.
  *server = real_accept(listener, NULL, NULL);
  assert(*server >= 0);
  close(listener);
}

static struct control_message receive_control(int fd, enum control_type expected) {
  struct control_message message;
  assert(recv(fd, &message, sizeof(message), 0) == sizeof(message));
  assert(message.type == (unsigned)expected);
  return message;
}

static void *update_session(void *arg) {
  atomic_bool *locked = arg;
  assert(!pthread_mutex_lock(&session_lock));
  atomic_store(locked, true);
  usleep(100000);
  token_valid = true;
  assert(!pthread_mutex_unlock(&session_lock));
  return NULL;
}

static void check_fork_during_update(int receiver) {
  pthread_t thread;
  atomic_bool locked = false;
  assert(!pthread_create(&thread, NULL, update_session, &locked));
  while (!atomic_load(&locked))
    usleep(1000);
  pid_t child = fork();
  assert(child >= 0);
  if (!child) {
    alarm(3);
    assert(!pthread_mutex_trylock(&session_lock));
    assert(!pthread_mutex_unlock(&session_lock));
    // 存在しないパスで、実行せずにブローカーの受け渡しと失敗時の close まで確認する。
    char *env[] = {NULL};
    assert(execle("", "test", (char *)NULL, env) == -1 && errno == ENOENT);
    _exit(0);
  }
  assert(!pthread_join(thread, NULL));
  int status;
  assert(waitpid(child, &status, 0) == child);
  assert(WIFEXITED(status) && WEXITSTATUS(status) == 0);
  receive_control(receiver, CONTROL_BROKER);
  assert(!pthread_mutex_trylock(&session_lock));
  token_valid = false;
  assert(!pthread_mutex_unlock(&session_lock));
}

static void *run_watchdog(void *unused) {
  (void)unused;
  adbd_auth_run(&auth_context);
  return NULL;
}

static void check_stalled_teardown(struct sockaddr_in peer, int receiver) {
  pid_t child = fork();
  assert(child >= 0);
  if (!child) {
    alarm(7);
    daemon_pid = getpid();
    assert(tailadb_session_wait_init(&watchdog_wake));
    int server, client;
    tcp_pair(&server, &client);
    int owner = accepted(server, (struct sockaddr *)&peer, sizeof(peer));
    assert(owner >= 0);
    receive_control(receiver, CONTROL_CONNECTED);
    pthread_t thread;
    assert(!pthread_create(&thread, NULL, run_watchdog, NULL));
    struct control_message request = {.type = CONTROL_PROBE, .peer = 1};
    assert(send(receiver, &request, sizeof(request), 0) == sizeof(request));
    assert(receive_control(receiver, CONTROL_PONG).peer == 1);
    assert(!shutdown(client, SHUT_WR));
    struct pollfd ended = {.fd = owner, .events = POLLRDHUP};
    assert(poll(&ended, 1, 1000) == 1);
    // adbd が close しない場合、次の接続を認可せずプロセスごと回収する。
    int waiting, waiting_client;
    tcp_pair(&waiting, &waiting_client);
    accepted(waiting, (struct sockaddr *)&peer, sizeof(peer));
    _exit(1);
  }
  int status;
  assert(waitpid(child, &status, 0) == child);
  assert(WIFEXITED(status) && WEXITSTATUS(status) == 124);
}

int main(void) {
  init_hooks();
  alarm(25);
  assert(tailadb_session_wait_init(&session_wait));
  int control[2];
  assert(!socketpair(AF_UNIX, SOCK_SEQPACKET, 0, control));
  control_fd = control[0];
  daemon_pid = getpid();
  configured = true;
  check_fork_during_update(control[1]);

  int first, first_client;
  tcp_pair(&first, &first_client);
  struct sockaddr_in first_peer = {.sin_family = AF_INET,
                                   .sin_addr.s_addr = inet_addr("100.64.0.10")};
  int owner = accepted(first, (struct sockaddr *)&first_peer, sizeof(first_peer));
  assert(owner >= 0 && owner == active_fd && token_valid);
  struct control_message initial = receive_control(control[1], CONTROL_CONNECTED);

  int second, second_client;
  tcp_pair(&second, &second_client);
  struct pending_accept pending = {
      .fd = second,
      .peer = {.sin_family = AF_INET, .sin_addr.s_addr = inet_addr("100.64.0.20")},
      .result = -2};
  pthread_t thread;
  assert(!pthread_create(&thread, NULL, accept_pending, &pending));
  assert(send(second_client, "CNXN", 4, 0) == 4);
  usleep(100000);
  assert(atomic_load(&pending.result) == -2);
  pthread_mutex_lock(&session_lock);
  assert(active_fd == owner && active_peer == first_peer.sin_addr.s_addr);
  assert(!memcmp(initial.token, active_token, TOKEN_BYTES));
  assert(watchdog.probe_active);
  pthread_mutex_unlock(&session_lock);
  // 実際にプローブ窓を完走し、正常な所有者と未読の接続要求が残ることを確認する。
  for (int i = 0; i < 110; i++) {
    usleep(100000);
    pthread_mutex_lock(&session_lock);
    bool probing = watchdog.probe_active;
    pthread_mutex_unlock(&session_lock);
    if (!probing)
      break;
  }
  pthread_mutex_lock(&session_lock);
  assert(!watchdog.probe_active && active_fd == owner && atomic_load(&pending.result) == -2);
  int idle;
  socklen_t length = sizeof(idle);
  assert(!getsockopt(owner, IPPROTO_TCP, TCP_KEEPIDLE, &idle, &length) && idle == 30);
  pthread_mutex_unlock(&session_lock);
  assert(send(first_client, "live", 4, 0) == 4);
  char data[4];
  assert(recv(owner, data, 4, 0) == 4 && !memcmp(data, "live", 4));

  close(owner);
  receive_control(control[1], CONTROL_CLOSED);
  assert(!pthread_join(thread, NULL));
  int next = atomic_load(&pending.result);
  assert(next >= 0 && next == active_fd && active_peer == pending.peer.sin_addr.s_addr);
  struct control_message admitted = receive_control(control[1], CONTROL_CONNECTED);
  assert(memcmp(initial.token, admitted.token, TOKEN_BYTES));
  assert(recv(next, data, 4, 0) == 4 && !memcmp(data, "CNXN", 4));

  // Cancellation while data is queued must not replace the authenticated owner.
  int third, third_client;
  tcp_pair(&third, &third_client);
  pending.fd = third;
  atomic_store(&pending.result, -2);
  assert(!pthread_create(&thread, NULL, accept_pending, &pending));
  assert(send(third_client, "CNXN", 4, 0) == 4);
  usleep(100000);
  close(third_client);
  assert(!pthread_join(thread, NULL));
  assert(atomic_load(&pending.result) == -1);
  assert(active_fd == next && token_valid && !memcmp(active_token, admitted.token, TOKEN_BYTES));

  assert(!shutdown(second_client, SHUT_WR));
  struct pollfd ended = {.fd = next, .events = POLLRDHUP};
  assert(poll(&ended, 1, 1000) == 1);
  int fourth, fourth_client;
  tcp_pair(&fourth, &fourth_client);
  pending.fd = fourth;
  atomic_store(&pending.result, -2);
  assert(!pthread_create(&thread, NULL, accept_pending, &pending));
  assert(send(fourth_client, "CNXN", 4, 0) == 4);
  struct pollfd closed = {.fd = second_client, .events = POLLRDHUP};
  assert(poll(&closed, 1, 1000) == 1);
  pthread_mutex_lock(&session_lock);
  assert(watchdog.shutdown_sent && active_fd == next);
  pthread_mutex_unlock(&session_lock);
  close(next);
  receive_control(control[1], CONTROL_CLOSED);
  assert(!pthread_join(thread, NULL));
  int fourth_owner = atomic_load(&pending.result);
  assert(fourth_owner >= 0);
  receive_control(control[1], CONTROL_CONNECTED);
  assert(recv(fourth_owner, data, 4, 0) == 4 && !memcmp(data, "CNXN", 4));

  // 介入を経由せず閉じた番号を別の TCP 接続で再利用する。
  int unrelated, unrelated_client;
  tcp_pair(&unrelated, &unrelated_client);
  assert(!syscall(__NR_close, fourth_owner));
  assert(dup2(unrelated, fourth_owner) == fourth_owner);
  int fifth, fifth_client;
  tcp_pair(&fifth, &fifth_client);
  int fifth_owner = accepted(fifth, (struct sockaddr *)&first_peer, sizeof(first_peer));
  assert(fifth_owner >= 0 && fifth_owner == active_fd);
  receive_control(control[1], CONTROL_CLOSED);
  receive_control(control[1], CONTROL_CONNECTED);
  assert(send(unrelated_client, "live", 4, 0) == 4);
  assert(recv(fourth_owner, data, 4, 0) == 4 && !memcmp(data, "live", 4));
  close(fourth_owner);
  close(unrelated);
  close(unrelated_client);
  close(fourth_client);
  close(fifth_owner);
  close(fifth_client);
  receive_control(control[1], CONTROL_CLOSED);
  check_stalled_teardown(first_peer, control[1]);
  assert(active_fd == -1 && !token_valid && active_peer == 0);
  for (unsigned i = 0; i < TOKEN_BYTES; ++i)
    assert(active_token[i] == 0);
  configured = false;
  close(first_client);
  close(second_client);
  close(control[0]);
  close(control[1]);
  close(session_wait.read_fd);
  close(session_wait.write_fd);
  puts("Session integration: PASS (live owner, parked data, handoff, fresh token, cancellation)");
  return 0;
}
