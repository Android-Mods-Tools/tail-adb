// SPDX-License-Identifier: MIT
// Copyright (c) 2026 ryuya0124

#define _GNU_SOURCE
#include <android/log.h>
#include <android/multinetwork.h>
#if defined(__ANDROID__)
#include <android/api-level.h>
#endif
#include <arpa/inet.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <grp.h>
#include <ifaddrs.h>
#include <linux/audit.h>
#include <linux/filter.h>
#include <linux/netlink.h>
#include <linux/rtnetlink.h>
#include <linux/seccomp.h>
#include <limits.h>
#include <net/if.h>
#include <poll.h>
#include <sched.h>
#include <signal.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/file.h>
#include <sys/inotify.h>
#include <sys/mount.h>
#include <sys/prctl.h>
#include <sys/random.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

#include "daemon_profiles.h"
#include "elf_audit.h"
#include "auth_compat.h"
#include "bounded_command.h"
#include "network_recovery.h"
#include "status_record.h"
#include "package_uids.h"
#include "network_events.h"
#include "wireless_adb.h"

#define TOKEN_BYTES 32
#define MAX_REQUEST 4096
#define MAX_ALLOWED 32
#define MAX_SESSIONS 8
#define MAX_VPN_CANDIDATES 8
#define LOG_TAG "TailAdbSupervisor"
#define ADBD_PATH "/apex/com.android.adbd/bin/adbd"
#define ADBD_AUTH_PATH "/system/lib64/libadbd_auth.so"
#define BROKER_WARN(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

enum control_type {
  CONTROL_READY = 1,
  CONTROL_CONNECTED = 2,
  CONTROL_CLOSED = 3,
  CONTROL_BROKER = 4,
  CONTROL_FAILURE = 5,
  CONTROL_PROBE = 6,
  CONTROL_PONG = 7,
  CONTROL_PENDING = 8
};

struct control_message {
  uint32_t type;
  uint32_t peer;
  uint8_t token[TOKEN_BYTES];
};

struct request {
  uint8_t token[TOKEN_BYTES];
  uint32_t argc;
  uint32_t bytes;
  char arguments[];
};

struct authorization {
  struct in_addr addresses[MAX_ALLOWED];
  size_t count;
};

struct vpn {
  char iface[IFNAMSIZ];
  char ip[INET_ADDRSTRLEN];
  uint64_t handle;
  unsigned index;
  unsigned uid;
};

struct vpn_scan {
  struct vpn candidates[MAX_VPN_CANDIDATES];
  size_t count;
};

enum vpn_result { VPN_UNAVAILABLE, VPN_READY, VPN_OTHER_USER, VPN_AMBIGUOUS, VPN_INSPECTION_ERROR };

static volatile sig_atomic_t stopped;
static bool terminal_error;
static char status_path[PATH_MAX];
static char peer_path[PATH_MAX];

static void secure_zero(void *memory, size_t length) {
  volatile uint8_t *bytes = memory;
  while (length--)
    *bytes++ = 0;
}

static void stop_signal(int signal) {
  (void)signal;
  stopped = 1;
}

static bool daemon_child;

static bool write_record(const char *target, const char *state, const char *detail) {
  char temporary[PATH_MAX];
  if (snprintf(temporary, sizeof(temporary), "%s.tmp", target) >= (int)sizeof(temporary))
    return false;
  int fd = open(temporary, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC | O_NOFOLLOW, 0600);
  if (fd < 0)
    return false;
  bool failed = dprintf(fd, "TAILADB\t%s\t%s\n", state, detail) < 0 || fsync(fd) != 0;
  if (close(fd))
    failed = true;
  if (!failed && rename(temporary, target))
    failed = true;
  if (failed)
    unlink(temporary);
  return !failed;
}

static bool record_state(const char *state, const char *detail) {
  static char last_state[41], last_detail[768];
  if (!strncmp(state, "ERROR_", 6))
    terminal_error = true;
  // 接続元の記録は待受状態とは別のファイルで管理する。
  bool peer = !strcmp(state, "PEER") || !strcmp(state, "PEER_CLOSED");
  if (*status_path && !peer && !strcmp(last_state, state) && !strcmp(last_detail, detail))
    return true;
  if (!daemon_child) {
    printf("TAILADB\t%s\t%s\n", state, detail);
    fflush(stdout);
  }
  if (!*status_path)
    return true;
  if (peer)
    return write_record(peer_path, state, detail);
  // 書き込みに失敗した状態は次回も再試行する。
  if (!write_record(status_path, state, detail))
    return false;
  snprintf(last_state, sizeof(last_state), "%s", state);
  snprintf(last_detail, sizeof(last_detail), "%s", detail);
  return true;
}

struct startup_result {
  int code;
  char state[41];
};

// 子の初期化中は親だけが標準出力へ結果を返す。
static int report_startup(int channel, const char *state, int code) {
  if (!record_state(state, "") && !code) {
    state = "ERROR_STORAGE";
    code = 3;
    record_state(state, "");
  }
  if (channel >= 0) {
    struct startup_result result = {.code = code};
    snprintf(result.state, sizeof(result.state), "%s", state);
    ssize_t sent;
    do {
      sent = write(channel, &result, sizeof(result));
    } while (sent < 0 && errno == EINTR);
    close(channel);
    if (sent != sizeof(result))
      return 1;
  }
  return code;
}

static int await_startup(int channel) {
  struct startup_result result;
  ssize_t received;
  do {
    received = read(channel, &result, sizeof(result));
  } while (received < 0 && errno == EINTR);
  close(channel);
  if (received != sizeof(result)) {
    record_state("ERROR_PIPE", "");
    return 1;
  }
  record_state(result.state, "");
  return result.code;
}

static bool safe_iface(const char *name) {
  if (!*name || strlen(name) >= IFNAMSIZ)
    return false;
  for (const char *p = name; *p; p++)
    if (!((*p >= 'a' && *p <= 'z') || (*p >= 'A' && *p <= 'Z') || (*p >= '0' && *p <= '9') ||
          *p == '_' || *p == '.' || *p == '-'))
      return false;
  return true;
}

static bool package_uid(unsigned uid, int64_t deadline) {
  char user[16], line[512];
  snprintf(user, sizeof(user), "%u", uid / 100000);
  char *args[] = {"/system/bin/cmd",   "package", "list", "packages", "-U", "--user", user,
                  "com.tailscale.ipn", NULL};
  int64_t remaining = deadline - tailadb_now_ms();
  if (remaining <= 0)
    return false;
  char *text = tailadb_capture(args, 65536, remaining < 3000 ? (int)remaining : 3000, &stopped);
  if (!text)
    return false;
  FILE *f = fmemopen(text, strlen(text), "r");
  if (!f) {
    free(text);
    return false;
  }
  bool good = false;
  while (fgets(line, sizeof(line), f)) {
    unsigned read_uid = 0;
    char pkg[200] = {0};
    if (sscanf(line, "package:%199s uid:%u", pkg, &read_uid) == 2 &&
        !strcmp(pkg, "com.tailscale.ipn") && read_uid == uid)
      good = true;
  }
  fclose(f);
  free(text);
  return good;
}

static bool same_vpn(const struct vpn *left, const struct vpn *right) {
  return left->handle == right->handle && left->uid == right->uid && left->index == right->index &&
         !strcmp(left->ip, right->ip) && !strcmp(left->iface, right->iface);
}

static void vpn_detail(const struct vpn_scan *scan, unsigned user_id, char *detail, size_t size) {
  int used = snprintf(detail, size, "%u", user_id);
  if (used < 0 || (size_t)used >= size)
    return;
  for (size_t i = 0; i < scan->count; i++) {
    const struct vpn *v = &scan->candidates[i];
    int written = snprintf(detail + used, size - (size_t)used, "\t%u,%s,%s", v->uid / 100000, v->ip,
                           v->iface);
    if (written < 0 || (size_t)written >= size - (size_t)used)
      return;
    used += written;
  }
}

static enum vpn_result vpn_info(struct vpn *out, unsigned user_id, struct vpn_scan *scan) {
  int64_t deadline = tailadb_now_ms() + 5000;
  char *args[] = {"/system/bin/dumpsys", "-t", "3", "connectivity", "networks", NULL};
  char *text = tailadb_capture(args, 2 * 1024 * 1024, 4000, &stopped);
  if (!text)
    return VPN_INSPECTION_ERROR;
  FILE *f = fmemopen(text, strlen(text), "r");
  if (!f) {
    free(text);
    return VPN_INSPECTION_ERROR;
  }
  struct tailadb_package_uids package_uids = {0};
  bool queried_packages = false;
  char *line = NULL;
  size_t cap = 0;
  int matches = 0;
  struct vpn candidate = {0};
  while (getline(&line, &cap, f) > 0) {
    if (tailadb_now_ms() >= deadline) {
      free(line);
      fclose(f);
      free(text);
      return VPN_INSPECTION_ERROR;
    }
    if (!strstr(line, "NetworkAgentInfo{") ||
        !strstr(line, "VPN CONNECTED extra: VPN:com.tailscale.ipn}"))
      continue;
    char *iface = strstr(line, "InterfaceName: "), *ips = strstr(line, "LinkAddresses: [ "),
         *handle = strstr(line, "handle{"), *owner = strstr(line, "OwnerUid: ");
    if (!iface || !ips || !handle || !owner)
      continue;
    struct vpn v = {0};
    unsigned long long h = 0;
    if (sscanf(iface, "InterfaceName: %15s", v.iface) != 1 ||
        sscanf(handle, "handle{%llu}", &h) != 1 || sscanf(owner, "OwnerUid: %u", &v.uid) != 1)
      continue;
    // 接続先の候補は Tailscale の CGNAT 範囲の /32 に限定する。
    const char *p = ips + strlen("LinkAddresses: [ ");
    bool found = false;
    while (*p && *p != ']') {
      if ((*p >= '0' && *p <= '9') &&
          (p == ips + strlen("LinkAddresses: [ ") || p[-1] == ',' || p[-1] == ' ')) {
        char ip[INET_ADDRSTRLEN] = {0};
        unsigned prefix = 0;
        int n = 0;
        if (sscanf(p, "%15[0-9.]/%u%n", ip, &prefix, &n) == 2 && n > 0 && prefix == 32) {
          struct in_addr a;
          if (inet_pton(AF_INET, ip, &a) == 1 && (ntohl(a.s_addr) & 0xffc00000) == 0x64400000) {
            strcpy(v.ip, ip);
            found = true;
            break;
          }
        }
      }
      p++;
    }
    if (!found || !safe_iface(v.iface) || !(v.index = if_nametoindex(v.iface)))
      continue;
    // 有効な候補が見つかった時点で全ユーザーを一度だけ照会する。
    if (!queried_packages) {
      queried_packages = true;
      char *package_args[] = {"/system/bin/cmd", "package", "list", "packages", "-U", "--user",
                              "all", "com.tailscale.ipn", NULL};
      int64_t remaining = deadline - tailadb_now_ms();
      char *packages = remaining > 0
                           ? tailadb_capture(package_args, 65536,
                                             remaining < 3000 ? (int)remaining : 3000, &stopped)
                           : NULL;
      if (packages) {
        tailadb_parse_package_uids(packages, &package_uids);
        free(packages);
      }
    }
    // 一括照会の結果が不完全な端末ではユーザーごとに再確認する。
    if (!tailadb_has_package_uid(&package_uids, v.uid) && !package_uid(v.uid, deadline))
      continue;
    v.handle = h;
    bool duplicate = false;
    for (size_t i = 0; i < scan->count; i++)
      if (same_vpn(&scan->candidates[i], &v))
        duplicate = true;
    if (duplicate)
      continue;
    if (scan->count >= MAX_VPN_CANDIDATES) {
      free(line);
      fclose(f);
      free(text);
      return VPN_INSPECTION_ERROR;
    }
    scan->candidates[scan->count++] = v;
    // 全ユーザーの VPN のうち、選択中のユーザーのものだけを待受に使う。
    if (v.uid / 100000 != user_id)
      continue;
    candidate = v;
    matches++;
  }
  free(line);
  fclose(f);
  free(text);
  if (tailadb_now_ms() >= deadline)
    return VPN_INSPECTION_ERROR;
  if (!matches)
    return scan->count ? VPN_OTHER_USER : VPN_UNAVAILABLE;
  if (matches != 1)
    return VPN_AMBIGUOUS;
  struct ifaddrs *all = NULL;
  if (getifaddrs(&all))
    return VPN_INSPECTION_ERROR;
  bool exists = false;
  for (struct ifaddrs *i = all; i; i = i->ifa_next)
    if (i->ifa_addr && i->ifa_addr->sa_family == AF_INET && !strcmp(i->ifa_name, candidate.iface) &&
        (i->ifa_flags & IFF_UP)) {
      char ip[INET_ADDRSTRLEN];
      inet_ntop(AF_INET, &((struct sockaddr_in *)i->ifa_addr)->sin_addr, ip, sizeof(ip));
      if (!strcmp(ip, candidate.ip))
        exists = true;
    }
  freeifaddrs(all);
  if (!exists)
    return VPN_INSPECTION_ERROR;
  *out = candidate;
  return VPN_READY;
}

static bool daemon_hash(char *path, char hash[65]) {
  char *args[] = {"/system/bin/sha256sum", path, NULL};
  char *output = tailadb_capture(args, 1024, 2000, &stopped);
  if (!output)
    return false;
  bool valid = strspn(output, "0123456789abcdef") == 64 && output[64] == ' ';
  if (valid)
    memcpy(hash, output, 64);
  free(output);
  return valid;
}

static int copy_daemon(const char *destination) {
  const char *source = ADBD_PATH;
  int in = open(source, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
  if (in < 0)
    return -1;
  struct stat st;
  if (fstat(in, &st) || !S_ISREG(st.st_mode) || st.st_size < TAILADB_ADBD_MIN_BYTES ||
      st.st_size > TAILADB_ADBD_MAX_BYTES) {
    close(in);
    errno = EINVAL;
    return -1;
  }
  int out = open(destination, O_WRONLY | O_CREAT | O_TRUNC | O_NOFOLLOW | O_CLOEXEC, 0700);
  if (out < 0) {
    close(in);
    return -1;
  }
  char buffer[65536];
  ssize_t got;
  bool good = true;
  while ((got = read(in, buffer, sizeof(buffer))) > 0) {
    ssize_t done = 0;
    while (done < got) {
      ssize_t n = write(out, buffer + done, got - done);
      if (n <= 0) {
        good = false;
        break;
      }
      done += n;
    }
    if (!good)
      break;
  }
  if (got < 0 || fsync(out) || fchmod(out, 0700))
    good = false;
  close(in);
  close(out);
  return good ? 0 : -1;
}

static int copy_helper(const char *source, const char *destination) {
  int in = open(source, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
  if (in < 0)
    return -1;
  struct stat st;
  if (fstat(in, &st) || !S_ISREG(st.st_mode) || st.st_size < 1000 || st.st_size > 2000000) {
    close(in);
    errno = EINVAL;
    return -1;
  }
  int out = open(destination, O_WRONLY | O_CREAT | O_TRUNC | O_NOFOLLOW | O_CLOEXEC, 0755);
  if (out < 0) {
    close(in);
    return -1;
  }
  char buffer[65536];
  ssize_t got;
  bool good = true;
  while ((got = read(in, buffer, sizeof(buffer))) > 0) {
    ssize_t done = 0;
    while (done < got) {
      ssize_t n = write(out, buffer + done, (size_t)(got - done));
      if (n <= 0) {
        good = false;
        break;
      }
      done += n;
    }
    if (!good)
      break;
  }
  if (got < 0 || fsync(out) || fchmod(out, 0755))
    good = false;
  close(in);
  close(out);
  return good ? 0 : -1;
}

static bool parse_authorization(const char *text, struct authorization *out) {
  if (strlen(text) > 1024)
    return false;
  char copy[1025];
  strcpy(copy, text);
  if (!*copy)
    return true;
  char *save = NULL;
  for (char *item = strtok_r(copy, ",", &save); item; item = strtok_r(NULL, ",", &save)) {
    if (out->count >= MAX_ALLOWED || inet_pton(AF_INET, item, &out->addresses[out->count]) != 1 ||
        (ntohl(out->addresses[out->count].s_addr) & 0xffc00000U) != 0x64400000U)
      return false;
    for (size_t i = 0; i < out->count; i++)
      if (out->addresses[i].s_addr == out->addresses[out->count].s_addr)
        return false;
    out->count++;
  }
  return true;
}

static bool host_allowed(const struct authorization *authorization, uint32_t peer) {
  for (size_t i = 0; i < authorization->count; i++)
    if (authorization->addresses[i].s_addr == peer)
      return true;
  return false;
}

static bool set_socket_creation_context(const char *context) {
  int fd = open("/proc/thread-self/attr/sockcreate", O_WRONLY | O_CLOEXEC | O_NOFOLLOW);
  if (fd < 0)
    return false;
  size_t size = context ? strlen(context) + 1 : 1;
  const char empty = 0;
  const char *value = context ? context : &empty;
  ssize_t written;
  do {
    written = write(fd, value, size);
  } while (written < 0 && errno == EINTR);
  int saved = errno;
  close(fd);
  errno = saved;
  return written == (ssize_t)size;
}

static int enter_clean_mount_namespace(void) {
  int initial = open("/proc/1/ns/mnt", O_RDONLY | O_CLOEXEC);
  if (initial < 0)
    return 1;
  if (setns(initial, CLONE_NEWNS)) {
    close(initial);
    return 2;
  }
  close(initial);
  if (unshare(CLONE_NEWNS))
    return 3;
  if (mount(NULL, "/", NULL, MS_REC | MS_PRIVATE, NULL))
    return 4;
  return 0;
}

static int secure_listener(const struct vpn *v, int port) {
  if (!set_socket_creation_context("u:r:adbd:s0"))
    return -1;
  int fd = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
  int socket_error = errno;
  if (!set_socket_creation_context(NULL)) {
    if (fd >= 0)
      close(fd);
    return -1;
  }
  errno = socket_error;
  if (fd < 0)
    return -1;
  int reuse = 1;
  if (setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &reuse, sizeof(reuse))) {
    close(fd);
    return -1;
  }
  if (setsockopt(fd, SOL_SOCKET, SO_BINDTODEVICE, v->iface, strlen(v->iface) + 1) ||
      android_setsocknetwork(v->handle, fd)) {
    close(fd);
    return -1;
  }
  struct sockaddr_in a = {.sin_family = AF_INET, .sin_port = htons(port)};
  inet_pton(AF_INET, v->ip, &a.sin_addr);
  if (bind(fd, (struct sockaddr *)&a, sizeof(a)) || listen(fd, MAX_SESSIONS)) {
    close(fd);
    return -1;
  }
  char iface[IFNAMSIZ] = {0};
  socklen_t size = sizeof(iface);
  if (getsockopt(fd, SOL_SOCKET, SO_BINDTODEVICE, iface, &size) || strcmp(iface, v->iface)) {
    close(fd);
    errno = EACCES;
    return -1;
  }
  return fd;
}

static void close_unrelated(int keep1, int keep2) {
  DIR *d = opendir("/proc/self/fd");
  if (!d)
    _exit(124);
  int own = dirfd(d);
  struct dirent *e;
  while ((e = readdir(d))) {
    char *end;
    long fd = strtol(e->d_name, &end, 10);
    if (*end || fd <= 2 || fd == own || fd == keep1 || fd == keep2)
      continue;
    close((int)fd);
  }
  closedir(d);
}

static bool prepare_adbd_probe(void) {
  pid_t parent = getppid();
  close_unrelated(-1, -1);
  // バージョン確認には通信手段も既存の接続も特権も渡さない。
#if defined(__aarch64__)
  const uint32_t native_arch = AUDIT_ARCH_AARCH64;
#elif defined(__x86_64__)
  const uint32_t native_arch = AUDIT_ARCH_X86_64;
#else
  return false;
#endif
  struct sock_filter instructions[] = {
      BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, arch)),
      BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, native_arch, 0, 6),
      BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr)),
      BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, 0x40000000, 4, 0),
      BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_socket, 3, 0),
      BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_socketpair, 2, 0),
      BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_io_uring_setup, 1, 0),
      BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
      BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ERRNO | EPERM),
  };
  struct sock_fprog program = {.len = sizeof(instructions) / sizeof(instructions[0]),
                               .filter = instructions};
  return !clearenv() && !setgroups(0, NULL) && !setresgid(2000, 2000, 2000) &&
         !setresuid(2000, 2000, 2000) && !prctl(PR_SET_PDEATHSIG, SIGKILL) &&
         getppid() == parent && !prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) &&
         !prctl(PR_SET_SECCOMP, SECCOMP_MODE_FILTER, &program);
}

static bool probe_daemon_version(struct daemon_check *check) {
  char *args[] = {ADBD_PATH, "--version", NULL};
  char *output = tailadb_capture_prepared(args, 256, 1500, &stopped, prepare_adbd_probe);
  if (!output) {
    check->result = errno == ETIMEDOUT ? "PROBE_TIMEOUT" : "PROBE_FAILED";
    return false;
  }
  unsigned major, minor, patch;
  bool valid = sscanf(output, "Android Debug Bridge Daemon version %6u.%6u.%6u", &major, &minor,
                      &patch) == 3;
  free(output);
  if (!valid) {
    check->result = "PROBE_FAILED";
    return false;
  }
  snprintf(check->version, sizeof(check->version), "%u.%u.%u", major, minor, patch);
  return true;
}

// 動的プロファイルは自身のラベルとハッシュを参照するため、呼び出し元の領域に構築する。
static void check_daemon(struct daemon_check *check) {
  *check = (struct daemon_check){.result = "READ_FAILED"};
  struct stat st;
  if (lstat(ADBD_PATH, &st) || !S_ISREG(st.st_mode) || st.st_size < TAILADB_ADBD_MIN_BYTES ||
      st.st_size > TAILADB_ADBD_MAX_BYTES)
    return;
  bool daemon_read = daemon_hash(ADBD_PATH, check->adbd);
  bool auth_read = daemon_hash(ADBD_AUTH_PATH, check->auth);
  if (!daemon_read || !auth_read)
    return;

  const struct tailadb_daemon_profile *profile = tailadb_daemon_profile(check->adbd, check->auth);
#if defined(__ANDROID__)
  check->sdk = android_get_device_api_level();
#else
  check->sdk = 37;
#endif
  check->result = "ABI_MISMATCH";
  if (tailadb_daemon_sdk_supported(profile, check->sdk)) {
    check->profile = profile;
    check->result = profile->verified ? "VERIFIED" : "TRY_START";
    return;
  }

#if defined(__aarch64__)
  const uint16_t native_machine = TAILADB_EM_AARCH64;
#elif defined(__x86_64__)
  const uint16_t native_machine = TAILADB_EM_X86_64;
#else
  const uint16_t native_machine = 0;
#endif
  struct tailadb_elf_audit_result audit;
  enum tailadb_elf_audit_status status =
      tailadb_elf_audit_files(ADBD_PATH, ADBD_AUTH_PATH, native_machine, check->sdk, &audit);
  if (status != TAILADB_ELF_AUDIT_OK) {
    if (status == TAILADB_ELF_AUDIT_READ_FAILED)
      check->result = "READ_FAILED";
    return;
  }
  if (!probe_daemon_version(check))
    return;

  check->profile = tailadb_dynamic_profile(check, "Mainline ABI audited", audit.policy_abi,
                                           check->sdk);
  check->result = "ABI_AUDITED";
}

static void report_daemon_check(void) {
  struct daemon_check check;
  check_daemon(&check);
  printf("TAILADB\tDAEMON_CHECK\t%s\t%s\t%s\t%s\t%s\n", check.result, check.adbd, check.auth,
         check.profile ? check.profile->label : "", check.version);
}

static void reap(pid_t child) {
  if (child <= 0)
    return;
  kill(child, SIGTERM);
  for (int i = 0; i < 20; i++) {
    pid_t waited = waitpid(child, NULL, WNOHANG);
    if (waited == child || (waited < 0 && errno == ECHILD))
      return;
    usleep(50000);
  }
  kill(child, SIGKILL);
  waitpid(child, NULL, 0);
}

static bool child_ready(pid_t child, pid_t parent, int listener, const char *binary) {
  char path[PATH_MAX], data[4096] = {0};
  snprintf(path, sizeof(path), "/proc/%ld/status", (long)child);
  int fd = open(path, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
  ssize_t length = fd >= 0 ? read(fd, data, sizeof(data) - 1) : -1;
  if (fd >= 0)
    close(fd);
  char parent_line[64];
  snprintf(parent_line, sizeof(parent_line), "\nPPid:\t%ld\n", (long)parent);
  if (length <= 0 || !strstr(data, "\nUid:\t2000\t2000\t2000\t2000\n") ||
      !strstr(data, "\nGid:\t2000\t2000\t2000\t2000\n") ||
      !strstr(data, "\nCapInh:\t0000000000000000\n") ||
      !strstr(data, "\nCapPrm:\t0000000000000000\n") ||
      !strstr(data, "\nCapEff:\t0000000000000000\n") || !strstr(data, parent_line))
    return false;
  snprintf(path, sizeof(path), "/proc/%ld/attr/current", (long)child);
  fd = open(path, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
  memset(data, 0, sizeof(data));
  length = fd >= 0 ? read(fd, data, sizeof(data) - 1) : -1;
  if (fd >= 0)
    close(fd);
  if (length <= 0 || strcmp(data, "u:r:adbd:s0"))
    return false;
  snprintf(path, sizeof(path), "/proc/%ld/exe", (long)child);
  char executable[PATH_MAX] = {0};
  length = readlink(path, executable, sizeof(executable) - 1);
  if (length <= 0 || strcmp(executable, binary))
    return false;
  struct stat expected;
  if (fstat(listener, &expected) || !S_ISSOCK(expected.st_mode))
    return false;
  snprintf(path, sizeof(path), "/proc/%ld/fd", (long)child);
  DIR *directory = opendir(path);
  if (!directory)
    return false;
  bool found = false;
  struct dirent *entry;
  while ((entry = readdir(directory))) {
    char *end = NULL;
    strtol(entry->d_name, &end, 10);
    if (*end)
      continue;
    char descriptor[PATH_MAX];
    if (snprintf(descriptor, sizeof(descriptor), "%s/%s", path, entry->d_name) >=
        (int)sizeof(descriptor))
      continue;
    struct stat actual;
    if (!stat(descriptor, &actual) && actual.st_dev == expected.st_dev &&
        actual.st_ino == expected.st_ino && S_ISSOCK(actual.st_mode))
      found = true;
  }
  closedir(directory);
  return found;
}

static void close_except(const int *keep, size_t count) {
  DIR *directory = opendir("/proc/self/fd");
  if (!directory)
    _exit(124);
  int own = dirfd(directory);
  struct dirent *entry;
  while ((entry = readdir(directory))) {
    char *end = NULL;
    long fd = strtol(entry->d_name, &end, 10);
    if (*end || fd <= 2 || fd == own)
      continue;
    bool retained = false;
    for (size_t i = 0; i < count; i++)
      if (fd == keep[i])
        retained = true;
    if (!retained)
      close((int)fd);
  }
  closedir(directory);
}

static bool constant_equal(const uint8_t *left, const uint8_t *right, size_t length) {
  uint8_t different = 0;
  for (size_t i = 0; i < length; i++)
    different |= left[i] ^ right[i];
  return different == 0;
}

static void run_privileged(int client, int streams[3], struct request *request) {
  char *arguments[130] = {0};
  char *position = request->arguments;
  char *limit = request->arguments + request->bytes;
  for (uint32_t i = 0; i < request->argc; i++) {
    if (position >= limit) {
      int status = 1 << 8;
      send(client, &status, sizeof(status), MSG_NOSIGNAL);
      goto finished;
    }
    size_t remaining = (size_t)(limit - position);
    size_t length = strnlen(position, remaining);
    if (length == remaining) {
      int status = 1 << 8;
      send(client, &status, sizeof(status), MSG_NOSIGNAL);
      goto finished;
    }
    arguments[i] = position;
    position += length + 1;
  }
  if (position != limit) {
    int status = 1 << 8;
    send(client, &status, sizeof(status), MSG_NOSIGNAL);
    goto finished;
  }

  uint32_t first = 0;
  if (request->argc && (!strcmp(arguments[0], "0") || !strcmp(arguments[0], "root")))
    first++;
  char *command[132] = {0};
  if (first == request->argc) {
    command[0] = "/system/bin/sh";
    command[1] = "-i";
  } else if (!strcmp(arguments[first], "-c")) {
    if (first + 1 >= request->argc) {
      int status = 2 << 8;
      send(client, &status, sizeof(status), MSG_NOSIGNAL);
      goto finished;
    }
    command[0] = "/system/bin/sh";
    command[1] = "-c";
    for (uint32_t i = first + 1; i < request->argc; i++)
      command[i - first + 1] = arguments[i];
  } else {
    for (uint32_t i = first; i < request->argc; i++)
      command[i - first] = arguments[i];
  }

  pid_t child = fork();
  if (child == 0) {
    for (int i = 0; i < 3; i++)
      if (dup2(streams[i], i) < 0)
        _exit(126);
    // 許可済みの root コマンドだけに独立したマウント環境を用意し、他のプロセスは変更しない。
    if (enter_clean_mount_namespace()) {
      dprintf(STDERR_FILENO, "su: system mount namespace unavailable\n");
      _exit(126);
    }
    close_except(NULL, 0);
    clearenv();
    setenv("HOME", "/data/local/tmp", 1);
    setenv("USER", "root", 1);
    setenv("LOGNAME", "root", 1);
    setenv("SHELL", "/system/bin/sh", 1);
    setenv(
        "PATH",
        "/product/bin:/apex/com.android.runtime/bin:/apex/com.android.art/bin:/system_ext/bin:/system/bin",
        1);
    chdir("/");
    execvp(command[0], command);
    dprintf(STDERR_FILENO, "su: command failed: %s\n", strerror(errno));
    _exit(errno == ENOENT ? 127 : 126);
  }
  for (int i = 0; i < 3; i++)
    close(streams[i]);
  int status = 1 << 8;
  if (child > 0) {
    while (waitpid(child, &status, 0) < 0 && errno == EINTR) {
    }
  }
  send(client, &status, sizeof(status), MSG_NOSIGNAL);
  return;

finished:
  for (int i = 0; i < 3; i++)
    if (streams[i] >= 0)
      close(streams[i]);
}

static bool shell_process(pid_t pid) {
  if (pid <= 1)
    return false;
  char path[64];
  snprintf(path, sizeof(path), "/proc/%ld/attr/current", (long)pid);
  int fd = open(path, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
  if (fd < 0)
    return false;
  char context[64] = {0};
  ssize_t size = read(fd, context, sizeof(context) - 1);
  close(fd);
  while (size > 0 && (context[size - 1] == '\n' || context[size - 1] == 0))
    context[--size] = 0;
  return size == (ssize_t)strlen("u:r:shell:s0") && !strcmp(context, "u:r:shell:s0");
}

static void broker_session(int client, bool allowed, const uint8_t token[TOKEN_BYTES]) {
  int pass_credentials = 1;
  if (setsockopt(client, SOL_SOCKET, SO_PASSCRED, &pass_credentials, sizeof(pass_credentials)))
    _exit(1);
  for (;;) {
    uint8_t buffer[sizeof(struct request) + MAX_REQUEST] = {0};
    char control[CMSG_SPACE(sizeof(struct ucred)) + CMSG_SPACE(sizeof(int) * 3)] = {0};
    struct iovec iov = {.iov_base = buffer, .iov_len = sizeof(buffer)};
    struct msghdr message = {.msg_iov = &iov,
                             .msg_iovlen = 1,
                             .msg_control = control,
                             .msg_controllen = sizeof(control)};
    ssize_t received;
    do {
      received = recvmsg(client, &message, MSG_CMSG_CLOEXEC);
    } while (received < 0 && errno == EINTR);
    if (received <= 0)
      break;
    int streams[3] = {-1, -1, -1};
    struct ucred credentials = {0};
    bool have_streams = false, have_credentials = false, extra = false;
    for (struct cmsghdr *header = CMSG_FIRSTHDR(&message); header;
         header = CMSG_NXTHDR(&message, header)) {
      if (header->cmsg_level != SOL_SOCKET) {
        extra = true;
      } else if (header->cmsg_type == SCM_RIGHTS && header->cmsg_len == CMSG_LEN(sizeof(streams)) &&
                 !have_streams) {
        memcpy(streams, CMSG_DATA(header), sizeof(streams));
        have_streams = true;
      } else if (header->cmsg_type == SCM_CREDENTIALS &&
                 header->cmsg_len == CMSG_LEN(sizeof(credentials)) && !have_credentials) {
        memcpy(&credentials, CMSG_DATA(header), sizeof(credentials));
        have_credentials = true;
      } else {
        extra = true;
      }
    }
    struct request *request = (struct request *)buffer;
    bool shell_context = have_credentials && shell_process(credentials.pid);
    bool trusted =
        allowed && !(message.msg_flags & (MSG_CTRUNC | MSG_TRUNC)) && !extra && have_streams &&
        have_credentials && credentials.uid == 2000 && credentials.gid == 2000 && shell_context &&
        received >= (ssize_t)sizeof(*request) && request->bytes <= MAX_REQUEST &&
        request->argc <= 128 && received == (ssize_t)(sizeof(*request) + request->bytes) &&
        constant_equal(request->token, token, TOKEN_BYTES);
    for (int i = 0; i < 3; i++)
      if (streams[i] < 0 || fcntl(streams[i], F_GETFD) < 0)
        trusted = false;
    if (!trusted) {
      BROKER_WARN("root request denied policy=%d trunc=%d extra=%d streams=%d "
                  "credentials=%d uid=%u gid=%u shell_context=%d size=%zd argc=%u "
                  "bytes=%u",
                  allowed, !!(message.msg_flags & (MSG_CTRUNC | MSG_TRUNC)), extra, have_streams,
                  have_credentials, credentials.uid, credentials.gid, shell_context, received,
                  received >= (ssize_t)sizeof(*request) ? request->argc : 0,
                  received >= (ssize_t)sizeof(*request) ? request->bytes : 0);
      uint8_t denied = 0;
      send(client, &denied, 1, MSG_NOSIGNAL);
      for (int i = 0; i < 3; i++)
        if (streams[i] >= 0)
          close(streams[i]);
      continue;
    }
    uint8_t granted = 1;
    if (send(client, &granted, 1, MSG_NOSIGNAL) != 1) {
      for (int i = 0; i < 3; i++)
        close(streams[i]);
      break;
    }
    run_privileged(client, streams, request);
  }
  close(client);
  _exit(0);
}

static void start_broker_session(int client, bool allowed, const uint8_t token[TOKEN_BYTES]) {
  pid_t child = fork();
  if (child == 0) {
    pid_t monitor = fork();
    if (monitor < 0)
      _exit(1);
    if (monitor > 0)
      _exit(0);
    int keep[] = {client};
    close_except(keep, 1);
    broker_session(client, allowed, token);
  } else if (child > 0) {
    waitpid(child, NULL, 0);
  }
  close(client);
}

static bool safe_control_directory(const char *directory) {
  if (!directory || strcmp(directory, "/data/local/tmp/net.ryuya_dev.tailadb"))
    return false;
  struct stat st;
  return !lstat(directory, &st) && S_ISDIR(st.st_mode) && st.st_uid == 0 && !(st.st_mode & 066);
}

static bool process_has_file(pid_t pid, const char *path);

static bool read_control_record(const char *directory, const char *name, char *buffer,
                                size_t capacity) {
  char path[PATH_MAX];
  if (snprintf(path, sizeof(path), "%s/%s", directory, name) >= (int)sizeof(path))
    return false;
  int fd = open(path, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
  if (fd < 0)
    return false;
  struct stat st;
  size_t used = 0;
  bool valid = !fstat(fd, &st) && S_ISREG(st.st_mode) && st.st_uid == 0 && !(st.st_mode & 0022) &&
               st.st_size > 0 && st.st_size < (off_t)capacity;
  while (valid && used < capacity - 1) {
    ssize_t count = read(fd, buffer + used, capacity - used - 1);
    if (!count)
      break;
    if (count < 0) {
      if (errno == EINTR)
        continue;
      valid = false;
      break;
    }
    used += (size_t)count;
  }
  close(fd);
  buffer[used] = 0;
  return valid && used == (size_t)st.st_size && !memchr(buffer, 0, used);
}

static bool backend_owns_lock(const char *directory) {
  char text[32], path[PATH_MAX];
  if (!read_control_record(directory, "pid", text, sizeof(text)))
    return false;
  char *end;
  errno = 0;
  long pid = strtol(text, &end, 10);
  if (errno || pid <= 1 || pid > INT_MAX || (*end && strcmp(end, "\n")))
    return false;
  snprintf(path, sizeof(path), "/proc/%ld/status", pid);
  int fd = open(path, O_RDONLY | O_CLOEXEC);
  char status[2048] = {0};
  ssize_t size = fd < 0 ? -1 : read(fd, status, sizeof(status) - 1);
  if (fd >= 0)
    close(fd);
  if (size <= 0 || !strstr(status, "\nUid:\t0\t0\t0\t0\n"))
    return false;
  snprintf(path, sizeof(path), "%s/lock", directory);
  fd = open(path, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
  if (fd < 0)
    return false;
  int locked = flock(fd, LOCK_EX | LOCK_NB);
  bool held = locked < 0 && (errno == EWOULDBLOCK || errno == EAGAIN);
  if (!locked)
    flock(fd, LOCK_UN);
  close(fd);
  return held && process_has_file((pid_t)pid, path) && !kill((pid_t)pid, 0);
}

static int status_backend(const char *directory) {
  if (!safe_control_directory(directory)) {
    record_state("STOPPED", "");
    return 0;
  }
  char buffer[1024];
  if (!read_control_record(directory, "status", buffer, sizeof(buffer))) {
    record_state("STOPPED", "");
    return 0;
  }
  enum tailadb_status_record kind = tailadb_status_record(buffer);
  if (kind == TAILADB_STATUS_INVALID ||
      (kind == TAILADB_STATUS_ACTIVE && !backend_owns_lock(directory))) {
    record_state("STOPPED", "");
    return 0;
  }
  bool listening = !strncmp(buffer, "TAILADB\tLISTENING\t", 18);
  fputs(buffer, stdout);
  if (listening && backend_owns_lock(directory) &&
      read_control_record(directory, "peer", buffer, sizeof(buffer)) &&
      (!strncmp(buffer, "TAILADB\tPEER\t", 13) || !strncmp(buffer, "TAILADB\tPEER_CLOSED\t", 20)) &&
      tailadb_status_record(buffer) != TAILADB_STATUS_INVALID)
    fputs(buffer, stdout);
  return 0;
}

static bool process_has_file(pid_t pid, const char *path) {
  struct stat expected;
  if (stat(path, &expected))
    return false;
  char directory_path[64];
  snprintf(directory_path, sizeof(directory_path), "/proc/%ld/fd", (long)pid);
  DIR *directory = opendir(directory_path);
  if (!directory)
    return false;
  bool found = false;
  struct dirent *entry;
  while (!found && (entry = readdir(directory))) {
    char *end = NULL;
    strtol(entry->d_name, &end, 10);
    if (*end)
      continue;
    char descriptor[96];
    if (snprintf(descriptor, sizeof(descriptor), "%s/%s", directory_path, entry->d_name) >=
        (int)sizeof(descriptor))
      continue;
    struct stat actual;
    if (!stat(descriptor, &actual) && actual.st_dev == expected.st_dev &&
        actual.st_ino == expected.st_ino)
      found = true;
  }
  closedir(directory);
  return found;
}

static int stop_backend(const char *directory) {
  if (!safe_control_directory(directory)) {
    record_state("STOPPED", "");
    return 0;
  }
  char path[PATH_MAX];
  snprintf(path, sizeof(path), "%s/pid", directory);
  int fd = open(path, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
  char text[32] = {0};
  if (fd < 0 || read(fd, text, sizeof(text) - 1) <= 0) {
    if (fd >= 0)
      close(fd);
    record_state("STOPPED", "");
    return 0;
  }
  close(fd);
  char *end = NULL;
  long pid = strtol(text, &end, 10);
  if (!end || (*end && *end != '\n') || pid <= 1 || pid > INT_MAX) {
    record_state("ERROR_CONTROL", "");
    return 1;
  }
  char proc[64];
  snprintf(proc, sizeof(proc), "/proc/%ld/status", pid);
  fd = open(proc, O_RDONLY | O_CLOEXEC);
  char process_status[2048] = {0};
  ssize_t got = fd >= 0 ? read(fd, process_status, sizeof(process_status) - 1) : -1;
  if (fd >= 0)
    close(fd);
  char lock_path[PATH_MAX];
  snprintf(lock_path, sizeof(lock_path), "%s/lock", directory);
  int pidfd = (int)syscall(__NR_pidfd_open, (pid_t)pid, 0);
  if (pidfd < 0 || got <= 0 || !strstr(process_status, "\nUid:\t0\t0\t0\t0\n") ||
      !process_has_file((pid_t)pid, lock_path) ||
      syscall(__NR_pidfd_send_signal, pidfd, SIGTERM, NULL, 0)) {
    if (pidfd >= 0)
      close(pidfd);
    record_state(errno == ESRCH ? "STOPPED" : "ERROR_CONTROL", "");
    return errno == ESRCH ? 0 : 1;
  }
  for (int i = 0; i < 30; i++) {
    struct pollfd exited = {.fd = pidfd, .events = POLLIN};
    if (poll(&exited, 1, 100) > 0) {
      close(pidfd);
      record_state("STOPPED", "");
      return 0;
    }
  }
  // 古い監視プロセスが応答しない場合も、ロックを保持していたプロセスだけを対象にする。
  if (!syscall(__NR_pidfd_send_signal, pidfd, SIGKILL, NULL, 0)) {
    struct pollfd exited = {.fd = pidfd, .events = POLLIN};
    if (poll(&exited, 1, 1000) > 0) {
      close(pidfd);
      record_state("STOPPED", "");
      return 0;
    }
  }
  close(pidfd);
  record_state("ERROR_CONTROL", "");
  return 1;
}

struct backend {
  pid_t child;
  int listener, control;
  struct vpn vpn;
  uint32_t peers[MAX_SESSIONS];
  size_t peer_count;
  uint32_t close_generation;
  uint8_t token[TOKEN_BYTES];
  bool active;
  int64_t probe_sent_at, probe_deadline;
};

static bool peer_already_connected(const struct backend *backend, uint32_t peer) {
  for (size_t i = 0; i < backend->peer_count; i++)
    if (backend->peers[i] == peer)
      return true;
  return false;
}

static bool all_peers_allowed(const struct backend *backend,
                              const struct authorization *authorization) {
  for (size_t i = 0; i < backend->peer_count; i++)
    if (!host_allowed(authorization, backend->peers[i]))
      return false;
  return backend->peer_count > 0;
}

static bool broker_root_allowed(const struct backend *backend,
                                const struct control_message *message,
                                const struct authorization *root_authorization) {
  // fork 時と今の接続集合が異なる場合、切断済みの接続元には昇格を認めない。
  return message->peer == backend->close_generation &&
         all_peers_allowed(backend, root_authorization);
}

static void record_backend_peers(const struct backend *backend,
                                 const struct authorization *root_authorization) {
  // 同じ IP の接続も個別に数え、表示するときだけ重複を除く。
  char detail[MAX_SESSIONS * INET_ADDRSTRLEN + sizeof("\tSHELL")];
  size_t used = 0;
  for (size_t i = 0; i < backend->peer_count; i++) {
    size_t first = 0;
    while (first < i && backend->peers[first] != backend->peers[i])
      first++;
    if (first < i)
      continue;
    if (used)
      detail[used++] = ',';
    if (!inet_ntop(AF_INET, &backend->peers[i], detail + used, INET_ADDRSTRLEN))
      return;
    used += strlen(detail + used);
  }
  strcpy(detail + used, all_peers_allowed(backend, root_authorization) ? "\tROOT" : "\tSHELL");
  record_state("PEER", detail);
}

static void clear_backend_peer(struct backend *backend) {
  backend->probe_sent_at = backend->probe_deadline = 0;
  backend->active = false;
  backend->peer_count = 0;
  backend->close_generation = 0;
  memset(backend->peers, 0, sizeof(backend->peers));
  secure_zero(backend->token, sizeof(backend->token));
  record_state("PEER_CLOSED", "");
}

static bool handle_peer_message(struct backend *backend, const struct control_message *message,
                                const struct authorization *shell_authorization,
                                const struct authorization *root_authorization) {
  switch (message->type) {
  case CONTROL_CONNECTED:
    if (backend->peer_count >= MAX_SESSIONS || !host_allowed(shell_authorization, message->peer) ||
        (backend->active && !constant_equal(message->token, backend->token, TOKEN_BYTES)))
      return false;
    backend->peers[backend->peer_count++] = message->peer;
    memcpy(backend->token, message->token, sizeof(backend->token));
    backend->active = true;
    record_backend_peers(backend, root_authorization);
    return true;
  case CONTROL_CLOSED:
    for (size_t i = 0; i < backend->peer_count; i++) {
      if (backend->peers[i] != message->peer)
        continue;
      backend->peer_count--;
      memmove(&backend->peers[i], &backend->peers[i + 1],
              (backend->peer_count - i) * sizeof(backend->peers[0]));
      backend->peers[backend->peer_count] = 0;
      if (!backend->peer_count) {
        clear_backend_peer(backend);
      } else {
        backend->close_generation++;
        record_backend_peers(backend, root_authorization);
      }
      break;
    }
    return true;
  case CONTROL_PONG:
    backend->probe_deadline = 0;
    if (!message->peer && backend->active)
      clear_backend_peer(backend);
    return true;
  case CONTROL_PENDING:
    if (!backend->active) {
      char detail[INET_ADDRSTRLEN + sizeof("\tPENDING")];
      if (!inet_ntop(AF_INET, &message->peer, detail, INET_ADDRSTRLEN))
        return false;
      strcat(detail, "\tPENDING");
      record_state("PEER", detail);
    }
    return true;
  default:
    return false;
  }
}

static void maybe_probe_backend(struct backend *backend, int64_t now, bool active_tcp_probe) {
  if (backend->child <= 0 || backend->control < 0 || !backend->active || backend->probe_deadline ||
      (backend->probe_sent_at && now - backend->probe_sent_at < 5000))
    return;
  struct control_message message = {.type = CONTROL_PROBE, .peer = active_tcp_probe ? 1U : 0U};
  ssize_t sent;
  do {
    sent = send(backend->control, &message, sizeof(message), MSG_DONTWAIT | MSG_NOSIGNAL);
  } while (sent < 0 && errno == EINTR);
  if (sent == sizeof(message)) {
    backend->probe_sent_at = now;
    backend->probe_deadline = now + 5000;
  }
}

static void drop_backend(struct backend *backend) {
  reap(backend->child);
  backend->child = 0;
  if (backend->listener >= 0)
    close(backend->listener);
  if (backend->control >= 0)
    close(backend->control);
  backend->listener = backend->control = -1;
  clear_backend_peer(backend);
  memset(&backend->vpn, 0, sizeof(backend->vpn));
}

static bool recover_child(struct backend *backend, struct tailadb_recovery *recovery) {
  drop_backend(backend);
  if (!tailadb_child_failed(recovery, tailadb_now_ms())) {
    record_state("ERROR_CRASH_LOOP", "");
    return false;
  }
  record_state("RETRYING", "");
  return true;
}

// 同じ VPN の shell 許可済みホストにだけ状態を返す。遠隔操作や権限変更は受け付けない。
static void health_reply(int listener, struct backend *backend,
                         const struct authorization *allowed) {
  for (int i = 0; i < 4; i++) {
    struct sockaddr_in peer = {0};
    socklen_t length = sizeof(peer);
    int client = accept4(listener, (struct sockaddr *)&peer, &length, SOCK_CLOEXEC | SOCK_NONBLOCK);
    if (client < 0)
      return;
    if (length == sizeof(peer) && peer.sin_family == AF_INET &&
        host_allowed(allowed, peer.sin_addr.s_addr)) {
      if (backend->active)
        maybe_probe_backend(backend, tailadb_now_ms(), true);
      const char *state = !backend->child ? "WAITING"
                          : peer_already_connected(backend, peer.sin_addr.s_addr)
                              ? "CHECK_ADB_SERVER"
                          : backend->peer_count >= MAX_SESSIONS ? "OTHER_HOST"
                                                                : "READY";
      char record[128];
      int size = snprintf(record, sizeof(record), "TAILADB_HEALTH\t1\t%s\t%ld\n", state,
                          (long)backend->child);
      send(client, record, (size_t)size, MSG_DONTWAIT | MSG_NOSIGNAL);
    }
    close(client);
  }
}

static enum wireless_adb_state read_wireless_adb(void) {
  char *args[] = {"/system/bin/settings", "get", "global", "adb_wifi_enabled", NULL};
  char *output = tailadb_capture(args, 16, 1500, &stopped);
  enum wireless_adb_state state = tailadb_wireless_state(output);
  free(output);
  return state;
}

static enum wireless_adb_state set_wireless_adb(bool enable) {
  char *args[] = {"/system/bin/settings", "put", "global", "adb_wifi_enabled",
                  enable ? "1" : "0",     NULL};
  char *output = tailadb_capture(args, 64, 1500, &stopped);
  bool written = output && !*output;
  free(output);
  if (!written)
    return WIRELESS_ERROR;
  enum wireless_adb_state expected = enable ? WIRELESS_ENABLED : WIRELESS_DISABLED;
  return read_wireless_adb() == expected ? expected : WIRELESS_ERROR;
}

static void on_listening(bool *was_listening, bool auto_disable_wifi_adb) {
  // 待受開始の通知前に一度だけ処理する。切断時や停止時には復元しない。
  if (tailadb_enter_listening(was_listening, auto_disable_wifi_adb) &&
      read_wireless_adb() == WIRELESS_ENABLED)
    set_wireless_adb(false);
}

static int wireless_adb_command(const char *operation) {
  enum wireless_adb_state state;
  if (!strcmp(operation, "status"))
    state = read_wireless_adb();
  else if (!strcmp(operation, "on") || !strcmp(operation, "off"))
    state = set_wireless_adb(!strcmp(operation, "on"));
  else {
    record_state("ERROR_ARGUMENT", "");
    return 2;
  }
  const char *label = state == WIRELESS_ENABLED    ? "ENABLED"
                      : state == WIRELESS_DISABLED ? "DISABLED"
                      : state == WIRELESS_ERROR    ? "ERROR"
                                                   : "UNKNOWN";
  record_state("WIRELESS_ADB", label);
  return state == WIRELESS_ERROR ? 1 : 0;
}

int main(int argc, char **argv) {
  setvbuf(stdout, NULL, _IOLBF, 0);
  umask(077);
  if (getuid() != 0) {
    record_state("ERROR_ROOT", "");
    return 1;
  }
  if (argc == 3 && !strcmp(argv[1], "--wireless-adb"))
    return wireless_adb_command(argv[2]);
  if (argc == 3 && !strcmp(argv[1], "--status"))
    return status_backend(argv[2]);
  if (argc == 3 && !strcmp(argv[1], "--stop"))
    return stop_backend(argv[2]);
  if (argc == 3 && (!strcmp(argv[1], "--network-check") || !strcmp(argv[1], "--diagnose"))) {
    char *end = NULL;
    long user = strtol(argv[2], &end, 10);
    if (!*argv[2] || *end || user < 0 || user > 21474) {
      record_state("ERROR_ARGUMENT", "");
      return 2;
    }
    if (!strcmp(argv[1], "--diagnose"))
      report_daemon_check();
    struct vpn current = {0};
    struct vpn_scan scan = {0};
    enum vpn_result result = vpn_info(&current, (unsigned)user, &scan);
    const char *state = result == VPN_READY              ? "READY"
                        : result == VPN_OTHER_USER       ? "OTHER_USER"
                        : result == VPN_AMBIGUOUS        ? "MULTIPLE"
                        : result == VPN_INSPECTION_ERROR ? "INSPECTION_ERROR"
                                                         : "UNAVAILABLE";
    char detail[160];
    snprintf(detail, sizeof(detail), "%s\t%ld\t%u\t%s\t%s", state, user, current.uid, current.iface,
             current.ip);
    record_state("NETWORK_CHECK", detail);
    return 0;
  }
  bool force_compat = argc > 1 && !strcmp(argv[1], "--start-force-compat");
  bool daemonize = force_compat || (argc > 1 && !strcmp(argv[1], "--start"));
  int argument = daemonize ? 2 : 1;
  if (argc != argument + 7 && argc != argument + 8 && argc != argument + 9) {
    record_state("ERROR_ARGUMENT", "");
    return 2;
  }
  const char *shim = argv[argument], *su_source = argv[argument + 1],
             *directory = argv[argument + 2];
  char *end;
  long port = strtol(argv[argument + 3], &end, 10);
  char *user_end;
  long user_id = strtol(argv[argument + 4], &user_end, 10);
  const char *auth_mode = argc >= argument + 8 ? argv[argument + 7] : "host";
  const char *wifi_mode = argc == argument + 9 ? argv[argument + 8] : "keep-wifi-adb";
  bool auto_disable_wifi_adb = !strcmp(wifi_mode, "auto-disable-wifi-adb");
  struct authorization shell_authorization = {0};
  struct authorization root_authorization = {0};
  if (*end || *user_end || port < 1024 || port > 65535 || user_id < 0 || user_id > 21474 ||
      tailadb_auth_mode(auth_mode) == TAILADB_MODE_INVALID ||
      (!auto_disable_wifi_adb && strcmp(wifi_mode, "keep-wifi-adb")) ||
      strcmp(directory, "/data/local/tmp/net.ryuya_dev.tailadb") || strlen(shim) > 500 ||
      strlen(su_source) > 500 || !parse_authorization(argv[argument + 5], &shell_authorization) ||
      !parse_authorization(argv[argument + 6], &root_authorization)) {
    record_state("ERROR_ARGUMENT", "");
    return 2;
  }
  for (size_t i = 0; i < root_authorization.count; i++) {
    if (!host_allowed(&shell_authorization, root_authorization.addresses[i].s_addr)) {
      record_state("ERROR_ARGUMENT", "");
      return 2;
    }
  }
  int startup = -1, null_fd = -1;
  if (daemonize) {
    int channel[2];
    if (pipe2(channel, O_CLOEXEC)) {
      record_state("ERROR_PIPE", "");
      return 1;
    }
    pid_t daemon = fork();
    if (daemon < 0) {
      close(channel[0]);
      close(channel[1]);
      record_state("ERROR_FORK", "");
      return 1;
    }
    if (daemon > 0) {
      close(channel[1]);
      return await_startup(channel[0]);
    }
    daemon_child = true;
    close(channel[0]);
    startup = channel[1];
    if (setsid() < 0 || (null_fd = open("/dev/null", O_RDWR | O_CLOEXEC)) < 0)
      return report_startup(startup, "ERROR_PROCESS", 1);
  }
  if (mkdir(directory, 0711) && errno != EEXIST)
    return report_startup(startup, "ERROR_STORAGE", 3);
  struct stat st;
  if (lstat(directory, &st) || !S_ISDIR(st.st_mode) || st.st_uid != 0 || (st.st_mode & 066) ||
      chmod(directory, 0711))
    return report_startup(startup, "ERROR_STORAGE", 3);
  char lockpath[400];
  snprintf(lockpath, sizeof(lockpath), "%s/lock", directory);
  int lock = open(lockpath, O_CREAT | O_RDWR | O_CLOEXEC | O_NOFOLLOW, 0600);
  if (lock < 0)
    return report_startup(startup, "ERROR_STORAGE", 3);
  if (flock(lock, LOCK_EX | LOCK_NB)) {
    const char *failure = errno == EWOULDBLOCK ? "ERROR_ALREADY_RUNNING" : "ERROR_STORAGE";
    close(lock);
    return report_startup(startup, failure, 3);
  }
  // ロック取得後にだけ状態と接続元を更新し、互換性エラーも保存する。
  snprintf(status_path, sizeof(status_path), "%s/status", directory);
  snprintf(peer_path, sizeof(peer_path), "%s/peer", directory);
  unlink(peer_path);
  int exit_code = 0, route = -1, keys = -1;
  char pidpath[400], binary[400], su_wrapper[400], policy_copy[400];
  snprintf(pidpath, sizeof(pidpath), "%s/pid", directory);
  snprintf(binary, sizeof(binary), "%s/adbd", directory);
  snprintf(su_wrapper, sizeof(su_wrapper), "%s/su", directory);
  snprintf(policy_copy, sizeof(policy_copy), "%s/policy.so", directory);
  signal(SIGTERM, stop_signal);
  signal(SIGINT, stop_signal);
  signal(SIGPIPE, SIG_IGN);
  int pidfile = open(pidpath, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC | O_NOFOLLOW, 0600);
  bool pid_failed = pidfile < 0;
  if (!pid_failed) {
    pid_failed = dprintf(pidfile, "%ld\n", (long)getpid()) < 0 || fsync(pidfile);
    if (close(pidfile))
      pid_failed = true;
  }
  exit_code = pid_failed ? report_startup(startup, "ERROR_STORAGE", 3)
                         : report_startup(startup, "STARTING", 0);
  if (exit_code)
    goto cleanup;
  if (daemonize) {
    if (dup2(null_fd, STDIN_FILENO) < 0 || dup2(null_fd, STDOUT_FILENO) < 0 ||
        dup2(null_fd, STDERR_FILENO) < 0) {
      record_state("ERROR_PROCESS", "");
      exit_code = 1;
      goto cleanup;
    }
    if (null_fd > STDERR_FILENO)
      close(null_fd);
  }
  struct daemon_check compatibility;
  check_daemon(&compatibility);
  const struct tailadb_daemon_profile *daemon_profile =
      tailadb_start_profile(&compatibility, force_compat);
  if (!daemon_profile) {
    record_state("ERROR_COMPAT", compatibility.result);
    exit_code = 1;
    goto cleanup;
  }
  // APK 更新後も復旧できるように、専用ディレクトリへ実行ファイルとポリシーを複製する。
  if (copy_daemon(binary) || copy_helper(su_source, su_wrapper) || copy_helper(shim, policy_copy)) {
    record_state("ERROR_DAEMON", "");
    exit_code = 4;
    goto cleanup;
  }
  route = socket(AF_NETLINK, SOCK_RAW | SOCK_CLOEXEC, NETLINK_ROUTE);
  struct sockaddr_nl nl = {.nl_family = AF_NETLINK,
                           .nl_groups = RTMGRP_LINK | RTMGRP_IPV4_IFADDR | RTMGRP_IPV4_ROUTE};
  if (route < 0 || bind(route, (struct sockaddr *)&nl, sizeof(nl))) {
    record_state("ERROR_NETLINK", "");
    exit_code = 5;
    goto cleanup;
  }
  keys = inotify_init1(IN_CLOEXEC | IN_NONBLOCK);
  if (keys < 0 || inotify_add_watch(keys, "/data/misc/adb",
                                    IN_CLOSE_WRITE | IN_CREATE | IN_DELETE | IN_MOVED_TO |
                                        IN_MOVED_FROM | IN_DELETE_SELF | IN_MOVE_SELF) < 0) {
    record_state("ERROR_KEYS", "");
    exit_code = 6;
    goto cleanup;
  }
  struct backend backend = {.listener = -1, .control = -1};
  int health = -1;
  int health_port = port == 65535 ? 65534 : (int)port + 1;
  struct vpn health_vpn = {0};
  struct tailadb_recovery recovery = {0};
  bool was_listening = false;
  while (!stopped) {
    tailadb_child_stable(&recovery, tailadb_now_ms());
    if (backend.child && waitpid(backend.child, NULL, WNOHANG) == backend.child) {
      backend.child = 0;
      if (!recover_child(&backend, &recovery))
        break;
    }
    // 復旧待ちや鍵の変更で子が終了したときだけ、新たな待受として扱う。
    if (!backend.child)
      was_listening = false;
    if (!tailadb_poll_timeout(&recovery, tailadb_now_ms())) {
      struct vpn next = {0};
      struct vpn_scan scan = {0};
      enum vpn_result vpn_state = vpn_info(&next, (unsigned)user_id, &scan);
      bool available = vpn_state == VPN_READY;
      if (stopped)
        break;
      bool unchanged = available && backend.child && same_vpn(&backend.vpn, &next);
      tailadb_network_checked(&recovery, tailadb_now_ms(), available, unchanged);
      if (health >= 0 && (!available || !same_vpn(&health_vpn, &next))) {
        close(health);
        health = -1;
      }
      if (available && health < 0) {
        health = secure_listener(&next, health_port);
        if (health >= 0) {
          int flags = fcntl(health, F_GETFL);
          if (flags < 0 || fcntl(health, F_SETFL, flags | O_NONBLOCK)) {
            close(health);
            health = -1;
          } else
            health_vpn = next;
        }
      }
      if (backend.child &&
          (!available || strcmp(next.ip, backend.vpn.ip) || next.index != backend.vpn.index ||
           next.handle != backend.vpn.handle || next.uid != backend.vpn.uid)) {
        drop_backend(&backend);
        recovery.child_started = 0;
      }
      if (!available) {
        char detail[768] = {0};
        vpn_detail(&scan, (unsigned)user_id, detail, sizeof(detail));
        const char *state = vpn_state == VPN_OTHER_USER         ? "WAITING_SELECTED_USER"
                            : vpn_state == VPN_AMBIGUOUS        ? "WAITING_MULTIPLE_TAILSCALE"
                            : vpn_state == VPN_INSPECTION_ERROR ? "WAITING_NETWORK_INSPECTION"
                                                                : "WAITING_TAILSCALE";
        record_state(state, detail);
      } else if (!backend.child) {
        backend.listener = secure_listener(&next, port);
        if (backend.listener < 0) {
          if (tailadb_transient_bind_error(errno)) {
            record_state("WAITING_NETWORK_RECOVERY", "");
            tailadb_bind_retry(&recovery, tailadb_now_ms());
            continue;
          }
          record_state("ERROR_BIND", "");
          break;
        }
        int control_pair[2];
        if (socketpair(AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC, 0, control_pair)) {
          close(backend.listener);
          backend.listener = -1;
          record_state("ERROR_PIPE", "");
          break;
        }
        backend.child = fork();
        if (backend.child == 0) {
          close(control_pair[0]);
          pid_t parent = getppid();
          if (prctl(PR_SET_PDEATHSIG, SIGKILL) || getppid() != parent)
            _exit(122);
          int mount_result = enter_clean_mount_namespace();
          if (mount_result) {
            struct control_message failure = {.type = CONTROL_FAILURE,
                                              .peer = ((unsigned)mount_result << 16) |
                                                      (unsigned)(errno & 0xffff)};
            send(control_pair[1], &failure, sizeof(failure), MSG_NOSIGNAL);
            _exit(123);
          }
          if (unshare(CLONE_NEWNET)) {
            struct control_message failure = {.type = CONTROL_FAILURE,
                                              .peer = (6U << 16) | (unsigned)(errno & 0xffff)};
            send(control_pair[1], &failure, sizeof(failure), MSG_NOSIGNAL);
            _exit(124);
          }
          close_unrelated(backend.listener, control_pair[1]);
          int devnull = open("/dev/null", O_RDONLY);
          if (devnull < 0)
            _exit(124);
          if (dup2(devnull, 0) < 0)
            _exit(124);
          if (devnull > 2)
            close(devnull);
          int listener_flags = fcntl(backend.listener, F_GETFD);
          int control_flags = fcntl(control_pair[1], F_GETFD);
          if (listener_flags < 0 || control_flags < 0 ||
              fcntl(backend.listener, F_SETFD, listener_flags & ~FD_CLOEXEC) ||
              fcntl(control_pair[1], F_SETFD, control_flags & ~FD_CLOEXEC) ||
              (fcntl(backend.listener, F_GETFD) & FD_CLOEXEC) ||
              (fcntl(control_pair[1], F_GETFD) & FD_CLOEXEC))
            _exit(124);
          char fd[20], controlfd[20], number[8];
          snprintf(fd, sizeof(fd), "%d", backend.listener);
          snprintf(controlfd, sizeof(controlfd), "%d", control_pair[1]);
          snprintf(number, sizeof(number), "%ld", port);
          setenv("TAILADB_FD", fd, 1);
          setenv("TAILADB_CONTROL_FD", controlfd, 1);
          setenv("TAILADB_IP", next.ip, 1);
          setenv("TAILADB_PORT", number, 1);
          setenv("TAILADB_SU_DIR", directory, 1);
          setenv("TAILADB_ALLOWED_SHELL", argv[argument + 5], 1);
          setenv("TAILADB_AUTH_ABI", daemon_profile->policy_abi, 1);
          setenv("TAILADB_AUTH_MODE", auth_mode, 1);
          setenv("LD_PRELOAD", policy_copy, 1);
          setenv("LD_LIBRARY_PATH", "/apex/com.android.adbd/lib64:/system/lib64", 1);
          unsetenv("ANDROID_SOCKET_adbd");
          setenv("ANDROID_LOG_TAGS", "*:i", 1);
          execl(binary, "tailadb-adbd", NULL);
          _exit(125);
        }
        close(control_pair[1]);
        if (backend.child < 0) {
          close(control_pair[0]);
          close(backend.listener);
          backend.listener = -1;
          record_state("ERROR_FORK", "");
          break;
        }
        backend.control = control_pair[0];
        struct pollfd ready = {.fd = backend.control, .events = POLLIN};
        struct control_message message = {0};
        int ready_result = poll(&ready, 1, 1000);
        ssize_t ready_size =
            ready_result > 0 ? recv(backend.control, &message, sizeof(message), 0) : -1;
        bool verified_ready =
            !ready_result && child_ready(backend.child, getpid(), backend.listener, binary);
        if (!verified_ready &&
            (ready_result <= 0 || ready_size != sizeof(message) || message.type != CONTROL_READY)) {
          int child_status = 0;
          pid_t waited = waitpid(backend.child, &child_status, WNOHANG);
          if (!waited) {
            kill(backend.child, SIGTERM);
            for (int i = 0; i < 20 && !waited; i++) {
              usleep(50000);
              waited = waitpid(backend.child, &child_status, WNOHANG);
            }
          }
          if (!waited) {
            kill(backend.child, SIGKILL);
            do {
              waited = waitpid(backend.child, &child_status, 0);
            } while (waited < 0 && errno == EINTR);
          }
          backend.child = 0;
          close(backend.listener);
          backend.listener = -1;
          close(backend.control);
          backend.control = -1;
          char detail[64] = "control_ready_failed";
          if (ready_size == sizeof(message) && message.type == CONTROL_FAILURE)
            snprintf(detail, sizeof(detail), "stage_%u_errno_%u", message.peer >> 16,
                     message.peer & 0xffff);
          else if (waited > 0 && WIFEXITED(child_status))
            snprintf(detail, sizeof(detail), "child_exit_%d", WEXITSTATUS(child_status));
          else if (waited > 0 && WIFSIGNALED(child_status))
            snprintf(detail, sizeof(detail), "child_signal_%d", WTERMSIG(child_status));
          record_state("ERROR_ISOLATION", detail);
          break;
        }
        backend.vpn = next;
        recovery.child_started = tailadb_now_ms();
        recovery.bind_attempts = 0;
        recovery.retry_at = 0;
      }
      if (available && backend.child) {
        on_listening(&was_listening, auto_disable_wifi_adb);
        if (backend.active)
          maybe_probe_backend(&backend, tailadb_now_ms(), false);
        char info[160];
        snprintf(info, sizeof(info), "%s:%ld\t%s\t%u\t%llu\t%d", next.ip, port, next.iface,
                 next.uid / 100000, (unsigned long long)next.handle, health >= 0 ? health_port : 0);
        record_state("LISTENING", info);
      }
    }
    struct pollfd fds[4] = {{.fd = route, .events = POLLIN},
                            {.fd = keys, .events = POLLIN},
                            {.fd = backend.control, .events = POLLIN | POLLHUP},
                            {.fd = health, .events = POLLIN}};
    // 制御通信が続いても VPN の検査が遅れないよう、絶対時刻を基準にする。
    int64_t now = tailadb_now_ms();
    int timeout = tailadb_poll_timeout(&recovery, now);
    if (backend.probe_deadline && backend.probe_deadline - now < timeout)
      timeout = backend.probe_deadline <= now ? 0 : (int)(backend.probe_deadline - now);
    int result = poll(fds, 4, timeout);
    if (result < 0 && errno != EINTR) {
      record_state("ERROR_POLL", "");
      break;
    }
    if (result < 0)
      continue;
    if (fds[0].revents & (POLLHUP | POLLNVAL)) {
      record_state("ERROR_NETLINK", "");
      break;
    }
    if (fds[0].revents & (POLLIN | POLLERR)) {
      char buffer[16384] __attribute__((aligned(__alignof__(struct nlmsghdr))));
      bool inspect = false;
      for (int i = 0; i < 64; i++) {
        ssize_t count = recv(route, buffer, sizeof(buffer), MSG_DONTWAIT | MSG_TRUNC);
        if (count <= 0) {
          if (count < 0 && errno != EAGAIN && errno != EWOULDBLOCK)
            inspect = true;
          break;
        }
        if ((size_t)count > sizeof(buffer)) {
          inspect = true;
          continue;
        }
        if (tailadb_relevant_network_event(buffer, (int)count,
                                            backend.child ? backend.vpn.index : 0))
          inspect = true;
      }
      if (inspect)
        tailadb_network_event(&recovery, tailadb_now_ms());
    }
    if (fds[1].revents & POLLIN) {
      char changes[8192] __attribute__((aligned(__alignof__(struct inotify_event))));
      ssize_t count;
      bool changed = false, watch_lost = false;
      while ((count = read(keys, changes, sizeof(changes))) > 0)
        for (char *p = changes; p < changes + count;) {
          const struct inotify_event *e = (const struct inotify_event *)p;
          if (e->mask & (IN_DELETE_SELF | IN_MOVE_SELF | IN_IGNORED))
            watch_lost = true;
          if ((e->mask & IN_Q_OVERFLOW) || (e->len && !strcmp(e->name, "adb_keys")))
            changed = true;
          p += sizeof(*e) + e->len;
        }
      if (watch_lost) {
        record_state("ERROR_KEYS", "");
        break;
      }
      if (changed) {
        drop_backend(&backend);
        recovery.inspect_at = recovery.retry_at = 0;
        recovery.child_started = 0;
        record_state("RETRYING", "");
        // 古い子の制御用記述子は再利用され得るため、次の監視に移る。
        continue;
      }
    }
    if (fds[2].revents & POLLIN) {
      struct control_message message;
      ssize_t size;
      do {
        char ancillary[CMSG_SPACE(sizeof(int))] = {0};
        struct iovec iov = {.iov_base = &message, .iov_len = sizeof(message)};
        struct msghdr packet = {.msg_iov = &iov,
                                .msg_iovlen = 1,
                                .msg_control = ancillary,
                                .msg_controllen = sizeof(ancillary)};
        size = recvmsg(backend.control, &packet, MSG_DONTWAIT | MSG_CMSG_CLOEXEC);
        if (size != sizeof(message))
          break;
        int broker_client = -1;
        struct cmsghdr *header = CMSG_FIRSTHDR(&packet);
        bool valid_broker =
            message.type == CONTROL_BROKER && !(packet.msg_flags & (MSG_CTRUNC | MSG_TRUNC)) &&
            header && !CMSG_NXTHDR(&packet, header) && header->cmsg_level == SOL_SOCKET &&
            header->cmsg_type == SCM_RIGHTS && header->cmsg_len == CMSG_LEN(sizeof(broker_client));
        if (valid_broker)
          memcpy(&broker_client, CMSG_DATA(header), sizeof(broker_client));
        if (valid_broker && backend.active &&
            constant_equal(message.token, backend.token, TOKEN_BYTES)) {
          bool root_allowed = broker_root_allowed(&backend, &message, &root_authorization);
          start_broker_session(broker_client, root_allowed, backend.token);
          broker_client = -1;
        } else if (header || (packet.msg_flags & (MSG_CTRUNC | MSG_TRUNC)) ||
                   (message.type != CONTROL_READY &&
                    !handle_peer_message(&backend, &message, &shell_authorization,
                                         &root_authorization))) {
          record_state("ERROR_CONTROL", "");
          stopped = 1;
        } else if (message.type == CONTROL_CONNECTED) {
          tailadb_network_event(&recovery, tailadb_now_ms());
        }
        if (broker_client >= 0)
          close(broker_client);
      } while (size == sizeof(message) && !stopped);
      if (size == 0 || (size < 0 && errno != EAGAIN && errno != EWOULDBLOCK && errno != EINTR)) {
        if (!stopped && !recover_child(&backend, &recovery))
          break;
        continue;
      } else if (size > 0 && size != sizeof(message)) {
        record_state("ERROR_CONTROL", "");
        stopped = 1;
      }
    }
    if (!stopped && (fds[2].revents & (POLLHUP | POLLERR))) {
      if (!recover_child(&backend, &recovery))
        break;
      continue;
    }
    if (fds[2].revents & POLLNVAL) {
      record_state("ERROR_CONTROL", "");
      stopped = 1;
    }
    // VPN 検査中に届いた応答も先に処理してから期限を判定する。
    if (!stopped && backend.probe_deadline && tailadb_now_ms() >= backend.probe_deadline) {
      if (!recover_child(&backend, &recovery))
        break;
      continue;
    }
    if (!stopped && (fds[3].revents & POLLIN))
      health_reply(health, &backend, &shell_authorization);
    if (fds[3].revents & (POLLHUP | POLLERR | POLLNVAL)) {
      close(health);
      health = -1;
    }
  }
  drop_backend(&backend);
  if (health >= 0)
    close(health);
cleanup:
  if (route >= 0)
    close(route);
  if (keys >= 0)
    close(keys);
  unlink(pidpath);
  unlink(binary);
  unlink(su_wrapper);
  unlink(policy_copy);
  if (!terminal_error)
    record_state("STOPPED", "");
  close(lock);
  return exit_code;
}
