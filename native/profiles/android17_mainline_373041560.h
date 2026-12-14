// SPDX-License-Identifier: MIT
#ifndef TAILADB_ANDROID17_MAINLINE_373041560_PROFILE_H
#define TAILADB_ANDROID17_MAINLINE_373041560_PROFILE_H

// 373041180 と同じ認証 API を使う SM-S948Q の更新版。SDK 37 に限定する。
static const struct tailadb_daemon_profile tailadb_android17_mainline_373041560 = {
    .label = "Android 17 / SM-S948Q / Mainline ADB 373041560",
    .policy_abi = "android17",
    .verified = true,
    .required_sdk = 37,
    .adbd_sha256 = "109f621d3402cf61c5af19eed597ee8392b8f35672fb3c3537e6330db862dbc7",
    .auth_sha256 = "46bff7ced0447286293b5597b43a660db0ae3a954dd9a5db9725bf6bb6cb6a6e",
};

#endif
