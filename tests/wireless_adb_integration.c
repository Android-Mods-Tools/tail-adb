#define _GNU_SOURCE
#include "../native/bounded_command.h"
#include <assert.h>
#include <string.h>

// Android の設定コマンドだけを模擬し、実際の引数と呼び出し回数を確認する。
static const char *setting = "1\n";
static int reads, writes;
static bool ignore_write, fail_write;

static char *capture_settings(char *const args[], size_t limit, int timeout_ms,
                              const volatile sig_atomic_t *cancelled) {
  assert(limit <= 64 && timeout_ms > 0 && timeout_ms <= 2000 && cancelled);
  assert(!strcmp(args[0], "/system/bin/settings"));
  assert(!strcmp(args[2], "global") && !strcmp(args[3], "adb_wifi_enabled"));
  if (!strcmp(args[1], "get")) {
    assert(!args[4]);
    reads++;
    return setting ? strdup(setting) : NULL;
  }
  assert(!strcmp(args[1], "put") && !args[5]);
  assert(!strcmp(args[4], "1") || !strcmp(args[4], "0"));
  writes++;
  if (fail_write)
    return NULL;
  if (!ignore_write)
    setting = args[4];
  return strdup("");
}

#define tailadb_capture capture_settings
#define main supervisor_main
#include "../native/supervisor.c"
#undef main
#undef tailadb_capture

static void request(char *operation, uid_t uid, int expected, const char *message) {
  int output[2];
  assert(!pipe(output));
  pid_t child = fork();
  assert(child >= 0);
  if (!child) {
    close(output[0]);
    assert(dup2(output[1], STDOUT_FILENO) >= 0);
    close(output[1]);
    assert(!setuid(uid));
    char *args[] = {"test", "--wireless-adb", operation, NULL};
    _exit(supervisor_main(3, args));
  }
  close(output[1]);
  int status;
  assert(waitpid(child, &status, 0) == child && WIFEXITED(status) &&
         WEXITSTATUS(status) == expected);
  char text[128] = {0};
  assert(read(output[0], text, sizeof(text) - 1) > 0 && !strcmp(text, message));
  close(output[0]);
}

int main(void) {
  request("status", 0, 0, "TAILADB\tWIRELESS_ADB\tENABLED\n");
  request("off", 0, 0, "TAILADB\tWIRELESS_ADB\tDISABLED\n");
  request("on", 2000, 1, "TAILADB\tERROR_ROOT\t\n");
  request("status", 2000, 1, "TAILADB\tERROR_ROOT\t\n");
  request("toggle", 0, 2, "TAILADB\tERROR_ARGUMENT\t\n");
  setting = "0\n";
  request("on", 0, 0, "TAILADB\tWIRELESS_ADB\tENABLED\n");
  ignore_write = true;
  request("on", 0, 1, "TAILADB\tWIRELESS_ADB\tERROR\n");
  ignore_write = false;
  fail_write = true;
  request("off", 0, 1, "TAILADB\tWIRELESS_ADB\tERROR\n");
  fail_write = false;
  setting = NULL;
  request("status", 0, 0, "TAILADB\tWIRELESS_ADB\tUNKNOWN\n");

  bool was_listening = false;
  on_listening(&was_listening, true);
  assert(reads == 1 && !writes);
  setting = "1";
  on_listening(&was_listening, true);
  assert(reads == 1 && !writes);
  was_listening = false;
  on_listening(&was_listening, false);
  assert(reads == 1 && !writes);
  was_listening = false;
  on_listening(&was_listening, true);
  assert(reads == 3 && writes == 1 && !strcmp(setting, "0"));
  assert(set_wireless_adb(true) == WIRELESS_ENABLED);
  for (int i = 0; i < 20; i++)
    on_listening(&was_listening, true);
  assert(reads == 4 && writes == 2 && !strcmp(setting, "1"));
  was_listening = false;
  on_listening(&was_listening, true);
  assert(reads == 6 && writes == 3 && !strcmp(setting, "0"));
  was_listening = false;
  on_listening(&was_listening, true);
  assert(reads == 7 && writes == 3);
  puts("Wireless ADB integration: PASS");
}
