// SPDX-License-Identifier: MIT
#include "../native/daemon_profiles.h"
#include <assert.h>
#include <stdio.h>

int main(void) {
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
  assert(tailadb_daemon_sdk_supported(m08, 36));
  assert(!tailadb_daemon_sdk_supported(m08, 37));
  assert(!tailadb_daemon_profile(adbd, m08->auth_sha256));
  puts("Daemon profiles: PASS (factory 17 selectable, reviewed pairs preserved, other pairs rejected)");
  return 0;
}
