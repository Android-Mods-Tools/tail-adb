#ifndef TAILADB_WIRELESS_ADB_H
#define TAILADB_WIRELESS_ADB_H

#include <stdbool.h>
#include <string.h>

enum wireless_adb_state { WIRELESS_UNKNOWN, WIRELESS_DISABLED, WIRELESS_ENABLED, WIRELESS_ERROR };

// settings の出力は値が一つのときだけ採用する。末尾の改行は一つだけ許す。
static inline enum wireless_adb_state tailadb_wireless_state(const char *text) {
  if (text && (!strcmp(text, "1") || !strcmp(text, "1\n")))
    return WIRELESS_ENABLED;
  if (text && (!strcmp(text, "0") || !strcmp(text, "0\n")))
    return WIRELESS_DISABLED;
  return WIRELESS_UNKNOWN;
}

// 確認や変更に失敗しても同じ待受中に再試行せず、手動の有効化を優先する。
static inline bool tailadb_enter_listening(bool *was_listening, bool auto_disable_wifi_adb) {
  bool check = auto_disable_wifi_adb && !*was_listening;
  *was_listening = true;
  return check;
}

#endif
