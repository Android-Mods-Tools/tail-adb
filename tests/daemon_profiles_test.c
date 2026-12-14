// SPDX-License-Identifier: MIT
#include "../native/daemon_profiles.h"
#include <assert.h>
#include <stdio.h>

static void test_start_profile(void) {
  struct daemon_check check = {.sdk = 38, .result = "READ_FAILED"};
  assert(!tailadb_start_profile(&check, false));
  assert(!tailadb_start_profile(&check, true));

  const char *warnings[] = {"ABI_MISMATCH", "PROBE_OK", "PROBE_FAILED", "PROBE_TIMEOUT"};
  for (size_t i = 0; i < sizeof(warnings) / sizeof(warnings[0]); i++) {
    check.result = warnings[i];
    assert(!tailadb_start_profile(&check, false));
    const struct tailadb_daemon_profile *profile = tailadb_start_profile(&check, true);
    assert(profile == &check.dynamic_profile && !profile->verified && !profile->required_sdk);
    assert(profile->adbd_sha256 == check.adbd && profile->auth_sha256 == check.auth);
    assert(!strcmp(profile->label, "API 38 / Compatibility override"));
    assert(!strcmp(profile->policy_abi, "android17"));
    assert(!tailadb_start_profile(&check, false));
  }
  const int older_sdks[] = {30, 35, 36};
  for (size_t i = 0; i < sizeof(older_sdks) / sizeof(older_sdks[0]); i++) {
    check.sdk = older_sdks[i];
    assert(!tailadb_start_profile(&check, false));
    assert(!strcmp(tailadb_start_profile(&check, true)->policy_abi, "android16"));

    // 旧 OS でも監査済みの Mainline 版があれば、その ABI を優先する。
    struct daemon_check audited = {.sdk = check.sdk, .result = "ABI_AUDITED"};
    audited.profile = tailadb_dynamic_profile(&audited, "Mainline ABI audited", "android17",
                                              audited.sdk);
    assert(tailadb_start_profile(&audited, false) == audited.profile);
    assert(tailadb_start_profile(&audited, true) == audited.profile);
    assert(!strcmp(audited.profile->policy_abi, "android17"));
    assert(audited.profile->required_sdk == audited.sdk);
  }
  check.sdk = 37;
  assert(!strcmp(tailadb_start_profile(&check, true)->policy_abi, "android17"));

  // 監査で選んだ旧 ABI は強制開始を指定されても上書きしない。
  check.result = "ABI_AUDITED";
  check.profile = tailadb_dynamic_profile(&check, "Mainline ABI audited", "android16", check.sdk);
  assert(tailadb_start_profile(&check, false) == check.profile);
  assert(tailadb_start_profile(&check, true) == check.profile);
  assert(!strcmp(check.profile->policy_abi, "android16"));
  assert(!strcmp(check.profile->label, "API 37 / Mainline ABI audited"));
  assert(check.profile->required_sdk == 37);
}

int main(void) {
  test_start_profile();
  const char *adbd = tailadb_android16.adbd_sha256;
  const char *auth = tailadb_android16.auth_sha256;
  assert(tailadb_daemon_profile(adbd, auth) == &tailadb_android16);
  assert(!tailadb_daemon_profile(auth, adbd));
  assert(!tailadb_daemon_profile(adbd, "unrecognized-auth"));
  assert(!tailadb_daemon_profile("unrecognized-adbd", auth));
  assert(!tailadb_daemon_profile("", ""));
  assert(!tailadb_daemon_profile(NULL, auth));
  assert(!tailadb_daemon_sdk_supported(NULL, 37));
  assert(tailadb_daemon_sdk_supported(&tailadb_android16, 36));
  assert(!tailadb_daemon_sdk_supported(&tailadb_android16, 35));
  assert(!tailadb_daemon_sdk_supported(&tailadb_android16, 38));

  const struct tailadb_daemon_profile *factory =
      tailadb_daemon_profile(tailadb_android17.adbd_sha256, tailadb_android17.auth_sha256);
  assert(factory == &tailadb_android17 && !factory->verified);
  assert(tailadb_daemon_sdk_supported(factory, 37));
  assert(!tailadb_daemon_sdk_supported(factory, 36));
  assert(!tailadb_daemon_sdk_supported(factory, 38));
  assert(!tailadb_daemon_profile(tailadb_android17.adbd_sha256, auth));

  const struct tailadb_daemon_profile *retained =
      tailadb_daemon_profile(adbd, tailadb_android17.auth_sha256);
  assert(retained == &tailadb_android17_legacy_adbd && retained->verified);
  assert(!strcmp(retained->policy_abi, "android16"));
  assert(tailadb_daemon_sdk_supported(retained, 37));
  assert(!tailadb_daemon_sdk_supported(retained, 38));

  const struct tailadb_daemon_profile *mainline = &tailadb_android17_mainline_373041180;
  assert(tailadb_daemon_profile(mainline->adbd_sha256, mainline->auth_sha256) == mainline);
  assert(mainline->verified && tailadb_daemon_sdk_supported(mainline, 37));
  assert(!tailadb_daemon_sdk_supported(mainline, 38));
  assert(!tailadb_daemon_profile(mainline->adbd_sha256, auth));
  assert(!tailadb_daemon_profile(mainline->auth_sha256, mainline->adbd_sha256));
  const struct tailadb_daemon_profile *updated = tailadb_daemon_profile(
      "109f621d3402cf61c5af19eed597ee8392b8f35672fb3c3537e6330db862dbc7",
      "46bff7ced0447286293b5597b43a660db0ae3a954dd9a5db9725bf6bb6cb6a6e");
  assert(updated == &tailadb_android17_mainline_373041560 && updated->verified);
  assert(!strcmp(updated->label, "Android 17 / SM-S948Q / Mainline ADB 373041560"));
  assert(!strcmp(updated->policy_abi, "android17"));
  assert(tailadb_daemon_sdk_supported(updated, 37));
  assert(!tailadb_daemon_sdk_supported(updated, 36));
  assert(!tailadb_daemon_sdk_supported(updated, 38));
  assert(!tailadb_daemon_profile(updated->adbd_sha256, auth));
  assert(!tailadb_daemon_profile(updated->auth_sha256, updated->adbd_sha256));

  const struct tailadb_daemon_profile *m08 = &tailadb_android16_arrows_m08;
  assert(tailadb_daemon_profile(m08->adbd_sha256, m08->auth_sha256) == m08);
  assert(!strcmp(m08->adbd_sha256, mainline->adbd_sha256));
  assert(!strcmp(m08->policy_abi, "android17"));
  assert(tailadb_daemon_sdk_supported(m08, 36));
  assert(!tailadb_daemon_sdk_supported(m08, 37));
  assert(!tailadb_daemon_profile(adbd, m08->auth_sha256));
  puts("Daemon profiles: PASS (factory 17 selectable, reviewed pairs preserved, other pairs rejected)");
  return 0;
}
