# 配布用ビルド

JDK 27 / SDK 37.2 / NDK 30.0.16248370で`python3 tools/package_release.py --source-ref HEAD`を実行する。
アプリとnativeソースは先にコミットする。署名propertiesは`TAILADB_SIGNING_PROPERTIES`で指定し、未指定時は既存の`~/.android/keystores/tail-adb-signing.properties`を使う。鍵・パスワード・propertiesはGitとログへ含めない。

release variant、SDK 37.2、非debuggable、検証Activity非混入、16 KiB alignment、既存配布証明書を検証する。依存ライセンスはGradleの実runtime依存照合を使う。Android 17 validationビルドは配布しない。

配布 ABI は `arm64-v8a` のみ。CI と配布時に `lib/arm64-v8a/` の `libtailadb_exec.so`、`libtailadb_policy.so`、`libtailadb_su.so` の存在と、他 ABI の不混入を検証する。既存 APK の構成だけを確認するには `python3 tools/package_release.py --verify-native-only <APK>` を使う。開発時に限り `TAILADB_ABIS="arm64-v8a x86_64"` で追加のネイティブビルドを指定できる。APK の ABI フィルターは変わらない。

配布物は`artifacts/release/TailAdb-<version>-release.apk`、対応するsource ZIP、`tailadb_watch.py`、SHA256SUMS。リリース文は外部向けに使い勝手・対応環境・更新手順・既知の制限を書く。実機ログ・個人のIP・内部経緯は開発文書とGit管理外のartifactsへ分ける。公開済みタグと添付APKは移動・差し替えしない。
