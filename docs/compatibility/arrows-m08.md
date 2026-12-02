# arrows We2 Plus M08

- Android 16 / SDK 36、ビルド `W1VH36H.80-34-2-2-1-12-4`、SELinux Enforcing。
- KernelSU v3.3.1（32680）の再昇格防止フラグを使用。
- Mainline ADB本体はGalaxyの373041180と同一。FCNTの認証ライブラリとの組み合わせだけをSDK 36の対応プロファイルに追加した。ADB本体と認証ライブラリのSHA-256はプロファイルに記録している。

実機でTailscale専用の待受、ホスト未許可時の拒否、許可後のUID 2000と `shell` SELinuxコンテキスト、rootを許可する前後の動作を確認した。shellのみの状態では同梱の `su` とシステムの `su` はどちらも昇格せず、root許可後に同梱の `su` がUID 0で実行できた。検証後は保存済みのホスト設定に戻した。
