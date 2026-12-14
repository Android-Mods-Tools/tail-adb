// SPDX-License-Identifier: MIT
#ifndef TAILADB_ANDROID16_ARROWS_M08_PROFILE_H
#define TAILADB_ANDROID16_ARROWS_M08_PROFILE_H

// Galaxy の 373041180 と同一の adbd が adbd_auth_get_max_version をインポートする。
static const struct tailadb_daemon_profile tailadb_android16_arrows_m08 = {
    .label = "Android 16 / FCNT arrows M08",
    .policy_abi = "android17",
    .verified = true,
    .required_sdk = 36,
    .adbd_sha256 = "37498581d2dc6f249120a4a9b01087a87013d7cdc63d05ac3d6ce198470dfefb",
    .auth_sha256 = "e4f44037399afa009aaf8c55a41f2047fdb475d983ee57139b15bfd02c967d2a",
};

#endif
