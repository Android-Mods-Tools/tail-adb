#include "../native/wireless_adb.h"
#include <assert.h>
#include <stdio.h>

int main(void) {
  assert(tailadb_wireless_state("1") == WIRELESS_ENABLED);
  assert(tailadb_wireless_state("1\n") == WIRELESS_ENABLED);
  assert(tailadb_wireless_state("0") == WIRELESS_DISABLED);
  assert(tailadb_wireless_state("0\n") == WIRELESS_DISABLED);
  const char *invalid[] = {NULL, "", "null\n", "2", "01", "1 ", " 0", "1\n0", "0\n\n", "error"};
  for (size_t i = 0; i < sizeof(invalid) / sizeof(invalid[0]); i++)
    assert(tailadb_wireless_state(invalid[i]) == WIRELESS_UNKNOWN);

  bool was_listening = false;
  assert(tailadb_enter_listening(&was_listening, true));
  // 手動で有効にした後も、同じ待受の再確認では設定を読み書きしない。
  for (int i = 0; i < 100; i++)
    assert(!tailadb_enter_listening(&was_listening, true));
  was_listening = false;
  assert(tailadb_enter_listening(&was_listening, true));
  was_listening = false;
  assert(!tailadb_enter_listening(&was_listening, false));
  assert(was_listening);
  puts("Wireless ADB: PASS");
}
