// SPDX-License-Identifier: MIT
// 使い捨ての Linux 環境でのみ root で実行する。Android デーモンは起動しない。
#define main supervisor_main
#include "../native/supervisor.c"
#undef main
#include <assert.h>

static const char *test_directory = "/data/local/tmp/net.ryuya_dev.tailadb";

static void record(const char *name, const char *value) {
  char path[PATH_MAX];
  snprintf(path, sizeof(path), "%s/%s", test_directory, name);
  int fd = open(path, O_WRONLY | O_CREAT | O_TRUNC | O_NOFOLLOW, 0600);
  assert(fd >= 0);
  assert(write(fd, value, strlen(value)) == (ssize_t)strlen(value));
  assert(!close(fd));
}

static void read_status(char *out, size_t size) {
  int channel[2];
  assert(!pipe(channel));
  fflush(stdout);
  int saved = dup(STDOUT_FILENO);
  assert(saved >= 0 && dup2(channel[1], STDOUT_FILENO) >= 0);
  close(channel[1]);
  assert(!status_backend(test_directory));
  fflush(stdout);
  assert(dup2(saved, STDOUT_FILENO) >= 0);
  close(saved);
  ssize_t length = read(channel[0], out, size - 1);
  assert(length > 0 && length < (ssize_t)size - 1);
  out[length] = 0;
  close(channel[0]);
}

static void check_start(char *start, char *auth, char *wifi, int expected, const char *message) {
  int output[2];
  assert(!pipe(output));
  fflush(stdout);
  pid_t child = fork();
  assert(child >= 0);
  if (!child) {
    close(output[0]);
    assert(dup2(output[1], STDOUT_FILENO) >= 0);
    close(output[1]);
    char *args[] = {"tailadb-test",
                    start ? start : "tailadb-test",
                    "/unused/policy",
                    "/unused/su",
                    (char *)test_directory,
                    "5555",
                    "0",
                    "",
                    "",
                    auth,
                    wifi,
                    NULL};
    int argc = 9 + (auth != NULL) + (wifi != NULL);
    _exit(start ? supervisor_main(argc, args) : supervisor_main(argc - 1, args + 1));
  }
  close(output[1]);
  int status;
  assert(waitpid(child, &status, 0) == child);
  assert(WIFEXITED(status) && WEXITSTATUS(status) == expected);
  char text[256] = {0};
  ssize_t count = read(output[0], text, sizeof(text) - 1);
  assert(count > 0 && !strcmp(text, message));
  close(output[0]);
}

static void expect_peer_record(const char *expected) {
  char actual[256];
  assert(read_control_record(test_directory, "peer", actual, sizeof(actual)));
  assert(!strcmp(actual, expected));
}

static void test_peer_records(void) {
  struct backend backend = {.listener = -1, .control = -1};
  struct authorization shell = {0}, root = {0};
  assert(parse_authorization("100.64.0.11,100.64.0.12,100.64.0.13", &shell));
  assert(parse_authorization("100.64.0.11,100.64.0.13", &root));
  struct control_message pending = {.type = CONTROL_PENDING, .peer = inet_addr("100.64.0.14")};
  struct control_message first = {
      .type = CONTROL_CONNECTED, .peer = inet_addr("100.64.0.11"), .token = {42}};
  struct control_message second = first;
  second.peer = inet_addr("100.64.0.12");
  struct control_message broker = {.type = CONTROL_BROKER};
  assert(handle_peer_message(&backend, &pending, &shell, &root));
  assert(!backend.active && !backend.peer_count && !broker_root_allowed(&backend, &broker, &root));
  expect_peer_record("TAILADB\tPEER\t100.64.0.14\tPENDING\n");
  assert(handle_peer_message(&backend, &first, &shell, &root));
  assert(handle_peer_message(&backend, &first, &shell, &root));
  assert(backend.active && backend.peer_count == 2 &&
         broker_root_allowed(&backend, &broker, &root));
  expect_peer_record("TAILADB\tPEER\t100.64.0.11\tROOT\n");
  assert(handle_peer_message(&backend, &second, &shell, &root));
  assert(handle_peer_message(&backend, &pending, &shell, &root));
  assert(backend.peer_count == 3 && !broker_root_allowed(&backend, &broker, &root));
  expect_peer_record("TAILADB\tPEER\t100.64.0.11,100.64.0.12\tSHELL\n");

  struct control_message closed = {.type = CONTROL_CLOSED, .peer = first.peer};
  assert(handle_peer_message(&backend, &closed, &shell, &root));
  assert(backend.active && backend.peer_count == 2 && backend.token[0] == 42);
  expect_peer_record("TAILADB\tPEER\t100.64.0.11,100.64.0.12\tSHELL\n");
  broker.peer = backend.close_generation;
  assert(!broker_root_allowed(&backend, &broker, &root));
  closed.peer = second.peer;
  assert(handle_peer_message(&backend, &closed, &shell, &root));
  assert(backend.active && backend.peer_count == 1 && backend.peers[0] == first.peer);
  expect_peer_record("TAILADB\tPEER\t100.64.0.11\tROOT\n");
  // 切断前に生成された子プロセスには、切断後の権限を適用しない。
  assert(!broker_root_allowed(&backend, &broker, &root));
  broker.peer = backend.close_generation;
  assert(broker_root_allowed(&backend, &broker, &root));
  closed.peer = first.peer;
  assert(handle_peer_message(&backend, &closed, &shell, &root));
  assert(!backend.active && !backend.peer_count && !backend.token[0]);
  expect_peer_record("TAILADB\tPEER_CLOSED\t\n");

  // 後から root 許可済みのホストが参加しても、先にいるホストの権限を超えない。
  broker.peer = 0;
  assert(handle_peer_message(&backend, &second, &shell, &root));
  assert(handle_peer_message(&backend, &first, &shell, &root));
  assert(!broker_root_allowed(&backend, &broker, &root));
  expect_peer_record("TAILADB\tPEER\t100.64.0.12,100.64.0.11\tSHELL\n");
  assert(handle_peer_message(&backend, &closed, &shell, &root));
  expect_peer_record("TAILADB\tPEER\t100.64.0.12\tSHELL\n");
  clear_backend_peer(&backend);

  second.peer = inet_addr("100.64.0.13");
  assert(handle_peer_message(&backend, &first, &shell, &root));
  assert(handle_peer_message(&backend, &second, &shell, &root));
  assert(broker_root_allowed(&backend, &broker, &root));
  struct control_message pong = {.type = CONTROL_PONG, .peer = 2};
  backend.probe_deadline = 123;
  assert(handle_peer_message(&backend, &pong, &shell, &root));
  assert(!backend.probe_deadline && backend.active && backend.peer_count == 2);
  expect_peer_record("TAILADB\tPEER\t100.64.0.11,100.64.0.13\tROOT\n");
  pong.peer = 0;
  assert(handle_peer_message(&backend, &pong, &shell, &root));
  assert(!backend.active && !backend.peer_count && !backend.token[0]);
  expect_peer_record("TAILADB\tPEER_CLOSED\t\n");

  // 最長の IPv4 表記を全枠に並べても、末尾の実効権限まで欠けない。
  shell = (struct authorization){0};
  assert(parse_authorization("100.127.255.100,100.127.255.101,100.127.255.102,100.127.255.103,"
                             "100.127.255.104,100.127.255.105,100.127.255.106,100.127.255.107",
                             &shell));
  assert(shell.count == MAX_SESSIONS);
  for (size_t i = 0; i < shell.count; i++) {
    first.peer = shell.addresses[i].s_addr;
    assert(handle_peer_message(&backend, &first, &shell, &root));
  }
  assert(!handle_peer_message(&backend, &first, &shell, &root));
  assert(backend.peer_count == MAX_SESSIONS);
  expect_peer_record(
      "TAILADB\tPEER\t100.127.255.100,100.127.255.101,100.127.255.102,100.127.255.103,"
      "100.127.255.104,100.127.255.105,100.127.255.106,100.127.255.107\tSHELL\n");
  clear_backend_peer(&backend);
}

static void test_recovered_state(void) {
  // 別プロセスで記録し、以後の照会テストにファイル名やキャッシュを残さない。
  pid_t child = fork();
  assert(child >= 0);
  if (!child) {
    daemon_child = true;
    snprintf(status_path, sizeof(status_path), "%s/status", test_directory);
    snprintf(peer_path, sizeof(peer_path), "%s/peer", test_directory);
    test_peer_records();
    const char *states[] = {"LISTENING", "WAITING_TAILSCALE"};
    const char *details[] = {"100.64.0.10:5555\ttun0\t0\t42\t5556", "0"};
    for (int i = 0; i < 2; i++) {
      struct backend backend = {.listener = -1, .control = -1};
      struct tailadb_recovery recovery = {0};
      char actual[256], expected[256];
      assert(record_state(states[i], details[i]));
      assert(recover_child(&backend, &recovery));
      assert(read_control_record(test_directory, "status", actual, sizeof(actual)));
      assert(!strcmp(actual, "TAILADB\tRETRYING\t\n"));
      assert(record_state(states[i], details[i]));
      assert(read_control_record(test_directory, "status", actual, sizeof(actual)));
      snprintf(expected, sizeof(expected), "TAILADB\t%s\t%s\n", states[i], details[i]);
      assert(!strcmp(actual, expected));
    }
    _exit(0);
  }
  int status;
  assert(waitpid(child, &status, 0) == child && WIFEXITED(status) && !WEXITSTATUS(status));
}

static void probe_is_isolated(void) {
  pid_t child = fork();
  assert(child >= 0);
  if (!child) {
    assert(prepare_adbd_probe());
    assert(getuid() == 2000 && geteuid() == 2000 && getgid() == 2000 && getegid() == 2000);
    assert(prctl(PR_GET_NO_NEW_PRIVS, 0, 0, 0, 0) == 1);
    assert(socket(AF_INET, SOCK_STREAM, 0) == -1 && errno == EPERM);
    assert(socket(AF_UNIX, SOCK_STREAM, 0) == -1 && errno == EPERM);
    _exit(0);
  }
  int status;
  assert(waitpid(child, &status, 0) == child);
  assert(WIFEXITED(status) && WEXITSTATUS(status) == 0);
}

int main(void) {
  assert(getuid() == 0);
  probe_is_isolated();
  // 実際のバックエンドが使っている可能性があるため既存ディレクトリには触れない。
  assert(access(test_directory, F_OK) && errno == ENOENT);
  assert(access("/system/bin/sha256sum", F_OK) && errno == ENOENT);
  bool made_data = !mkdir("/data", 0755);
  bool made_local = !mkdir("/data/local", 0755);
  bool made_tmp = !mkdir("/data/local/tmp", 0755);
  assert(!mkdir(test_directory, 0711));
  umask(077);
  char output[2048];

  // ロックファイル作成前の失敗も子から親の標準出力へ伝える。
  char lockpath[PATH_MAX];
  snprintf(lockpath, sizeof(lockpath), "%s/lock", test_directory);
  assert(!mkdir(lockpath, 0700));
  // 引数が正しいときだけ、用意したロック取得失敗まで進む。
  check_start("--start", NULL, NULL, 3, "TAILADB\tERROR_STORAGE\t\n");
  check_start("--start", "paired-key", NULL, 3, "TAILADB\tERROR_STORAGE\t\n");
  check_start("--start", "host", "keep-wifi-adb", 3, "TAILADB\tERROR_STORAGE\t\n");
  check_start("--start-force-compat", "paired-key", "auto-disable-wifi-adb", 3,
              "TAILADB\tERROR_STORAGE\t\n");
  check_start("--start", "invalid", "keep-wifi-adb", 2, "TAILADB\tERROR_ARGUMENT\t\n");
  check_start("--start", "host", "invalid", 2, "TAILADB\tERROR_ARGUMENT\t\n");
  assert(!rmdir(lockpath));
  test_recovered_state();

  // ロック取得後の互換性エラーは終了後も状態ファイルに残す。
  check_start(NULL, NULL, NULL, 1, "TAILADB\tSTARTING\t\nTAILADB\tERROR_COMPAT\tREAD_FAILED\n");
  read_status(output, sizeof(output));
  assert(!strcmp(output, "TAILADB\tERROR_COMPAT\tREAD_FAILED\n"));

  record("status", "TAILADB\tWAITING_TAILSCALE\t0\n");
  record("peer", "TAILADB\tPEER\t100.64.0.11\t1\n");
  read_status(output, sizeof(output));
  assert(!strcmp(output, "TAILADB\tSTOPPED\t\n"));

  int ready[2];
  assert(!pipe(ready));
  pid_t owner = fork();
  assert(owner >= 0);
  if (!owner) {
    close(ready[0]);
    signal(SIGTERM, SIG_IGN); // 古いバックエンドが応答しない状況を再現する。
    char path[PATH_MAX], pid[32];
    snprintf(path, sizeof(path), "%s/lock", test_directory);
    int lock = open(path, O_CREAT | O_RDWR, 0600);
    assert(lock >= 0 && !flock(lock, LOCK_EX | LOCK_NB));
    snprintf(pid, sizeof(pid), "%ld\n", (long)getpid());
    record("pid", pid);
    record("status", "TAILADB\tLISTENING\t100.64.0.10:5555\n");
    assert(write(ready[1], "1", 1) == 1);
    close(ready[1]);
    for (;;)
      pause();
  }
  close(ready[1]);
  char byte;
  assert(read(ready[0], &byte, 1) == 1);
  close(ready[0]);
  read_status(output, sizeof(output));
  assert(strstr(output, "TAILADB\tLISTENING\t"));
  assert(strstr(output, "TAILADB\tPEER\t"));

  // VPN 待機中は以前の接続元を再表示しない。
  record("status", "TAILADB\tWAITING_TAILSCALE\t0\n");
  read_status(output, sizeof(output));
  assert(!strcmp(output, "TAILADB\tWAITING_TAILSCALE\t0\n"));
  record("status", "TAILADB\tLISTENING\t100.64.0.10:5555\n");

  // 二重起動で稼働中の状態や接続元を上書きしない。
  check_start(NULL, NULL, NULL, 3, "TAILADB\tERROR_ALREADY_RUNNING\t\n");
  check_start("--start", NULL, NULL, 3, "TAILADB\tERROR_ALREADY_RUNNING\t\n");
  read_status(output, sizeof(output));
  assert(strstr(output, "TAILADB\tLISTENING\t"));
  assert(strstr(output, "TAILADB\tPEER\t"));

  // 再利用された PID はロックの所有者ではない。
  char pid[32];
  snprintf(pid, sizeof(pid), "%ld\n", (long)getpid());
  record("pid", pid);
  read_status(output, sizeof(output));
  assert(!strcmp(output, "TAILADB\tSTOPPED\t\n"));
  assert(stop_backend(test_directory) == 1); // 別のプロセスにシグナルを送らない。
  snprintf(pid, sizeof(pid), "%ld\n", (long)owner);
  record("pid", pid);
  assert(!stop_backend(test_directory));
  int owner_status = 0;
  assert(waitpid(owner, &owner_status, 0) == owner);
  assert(WIFSIGNALED(owner_status) && WTERMSIG(owner_status) == SIGKILL);
  read_status(output, sizeof(output));
  assert(!strcmp(output, "TAILADB\tSTOPPED\t\n"));

  record("status", "TAILADB\tERROR_CRASH_LOOP\t3\n");
  read_status(output, sizeof(output));
  assert(!strcmp(output, "TAILADB\tERROR_CRASH_LOOP\t3\n"));

  char path[PATH_MAX];
  snprintf(path, sizeof(path), "%s/status", test_directory);
  assert(!unlink(path) && !symlink("/etc/passwd", path));
  read_status(output, sizeof(output));
  assert(!strcmp(output, "TAILADB\tSTOPPED\t\n"));

  const char *files[] = {"status", "peer", "pid", "lock"};
  for (size_t i = 0; i < sizeof(files) / sizeof(files[0]); i++) {
    snprintf(path, sizeof(path), "%s/%s", test_directory, files[i]);
    assert(!unlink(path));
  }
  assert(!rmdir(test_directory));
  if (made_tmp)
    assert(!rmdir("/data/local/tmp"));
  if (made_local)
    assert(!rmdir("/data/local"));
  if (made_data)
    assert(!rmdir("/data"));
  puts("Backend status integration: PASS (real startup, lock owner, stale PID, peer, symlink)");
  return 0;
}
