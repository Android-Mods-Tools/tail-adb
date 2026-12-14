// SPDX-License-Identifier: MIT
#ifndef TAILADB_DAEMON_PROFILES_H
#define TAILADB_DAEMON_PROFILES_H

#include <stdbool.h>
#include <stddef.h>
#include <stdio.h>
#include <string.h>

struct tailadb_daemon_profile {
  const char *label;
  const char *policy_abi;
  bool verified;
  int required_sdk;
  const char *adbd_sha256;
  const char *auth_sha256;
};

#include "profiles/android16.h"
#include "profiles/android16_arrows_m08.h"
#include "profiles/android17.h"
#include "profiles/android17_legacy_adbd.h"
#include "profiles/android17_mainline_373041180.h"
#include "profiles/android17_mainline_373041560.h"

static inline const struct tailadb_daemon_profile *tailadb_daemon_profile(const char *adbd,
                                                                          const char *auth) {
  if (!adbd || !auth)
    return NULL;
  const struct tailadb_daemon_profile *profiles[] = {&tailadb_android16, &tailadb_android17,
                                                     &tailadb_android16_arrows_m08,
                                                     &tailadb_android17_legacy_adbd,
                                                     &tailadb_android17_mainline_373041180,
                                                     &tailadb_android17_mainline_373041560};
  for (size_t i = 0; i < sizeof(profiles) / sizeof(profiles[0]); i++) {
    const struct tailadb_daemon_profile *profile = profiles[i];
    if (!strcmp(adbd, profile->adbd_sha256) && !strcmp(auth, profile->auth_sha256))
      return profile;
  }
  return NULL;
}

static inline bool tailadb_daemon_sdk_supported(const struct tailadb_daemon_profile *profile,
                                                int sdk) {
  if (!profile)
    return false;
  if (profile->required_sdk)
    return sdk == profile->required_sdk;
  // SDK 指定のない旧プロファイルも、照合だけで採用するのは従来の 2 世代に限る。
  return sdk == 36 || sdk == 37;
}

struct daemon_check {
  char adbd[65], auth[65];
  char version[40];
  int sdk;
  const char *result;
  const struct tailadb_daemon_profile *profile;
  struct tailadb_daemon_profile dynamic_profile;
  char dynamic_label[96];
};

// ラベルとハッシュは呼び出し元の領域を参照するため、構築後に構造体をコピーしない。
static inline const struct tailadb_daemon_profile *
tailadb_dynamic_profile(struct daemon_check *check, const char *label, const char *abi,
                        int required_sdk) {
  snprintf(check->dynamic_label, sizeof(check->dynamic_label), "API %d / %s", check->sdk, label);
  check->dynamic_profile = (struct tailadb_daemon_profile){
      .label = check->dynamic_label,
      .policy_abi = abi,
      .verified = false,
      .required_sdk = required_sdk,
      .adbd_sha256 = check->adbd,
      .auth_sha256 = check->auth,
  };
  return &check->dynamic_profile;
}

static inline const struct tailadb_daemon_profile *
tailadb_start_profile(struct daemon_check *check, bool force_compat) {
  if (!strcmp(check->result, "READ_FAILED"))
    return NULL;
  if (check->profile || !force_compat)
    return check->profile;
  return tailadb_dynamic_profile(check, "Compatibility override",
                                 check->sdk >= 37 ? "android17" : "android16", 0);
}

#endif
