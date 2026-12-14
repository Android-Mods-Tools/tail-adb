# Android 11 以降の Mainline ADB と ADB Wi-Fi 2.0 の互換性

## 対応方針と現在の状態

アプリとネイティブバイナリの最低要件は Android 11（API 30）です。Google 公式 ARM64 イメージの解析に基づき、Android 11 から Android 18 Beta 1（API 38.0）までの認証 ABI に対応します。API 38 より後の世代にも同じ監査を適用します。接続は引き続き Tailscale 専用です。

Android 11〜16.0 の `adbd` は共通の 9 関数をインポートし、V1 コールバック（`version = 1`、`key_authorized`、`key_removed`）を使います。新しい Mainline ADB でも V1 を選択します。

2026-10-20にSM-S948Qの実機で、稼働中のMainline ADB本体と17の認証ライブラリの組み合わせを検証しました。0.2.15からは、静的照合済みの BZI9 factory ペアも通常版で起動を試みます。接続開始には従来と同じプロセス分離と認証の検査が必要です。factory ペアでの実機接続は検証対象として残っています。

公式の[ADB Wi-Fi 2.0説明](https://developer.android.com/tools/adb#connect-to-a-device-over-wi-fi)はAndroid 17とADB 37.0.0以降を対象にしています。TailADBでは、その世代のadbdを既存のTailscale専用listenerへ接続する互換処理を扱います。

## ROMの基準

SM-S948Q / BZI9、SDK 37、One UI 90000、ビルド表示`CP2A.260605.016.S948QOPU1BZI9`を確認しました。圧縮APEXの`original_apex`から`apex_payload.img`を開いてADB本体を抽出しています。元のROMは変更していません。

| ファイル | SHA-256 |
| --- | --- |
| `adbd` | `d4d3141261f2f6c68d3effcf2c2aaf7a8167a3d882011fe51cd8248b5fa8a501` |
| `libadbd_auth.so` | `46bff7ced0447286293b5597b43a660db0ae3a954dd9a5db9725bf6bb6cb6a6e` |

実機ではfactory APEXではなく、更新されたMainline APEX（versionCode `372038020`）が有効でした。稼働中のADB本体は次のハッシュで、16で監査した本体と同一です。モジュール自体をAndroid 16版と判断しているわけではありません。

| 実機で有効なファイル | SHA-256 | 選択するpolicy ABI |
| --- | --- | --- |
| `adbd` | `459d1f67760789bdf8eb5a7a5c1bbe409d5dd3837d408ce4d7d14e496fcb8cbb` | `android16` |
| `libadbd_auth.so` | `46bff7ced0447286293b5597b43a660db0ae3a954dd9a5db9725bf6bb6cb6a6e` | 同上の明示ペア |

`android17_legacy_adbd.h`へこのペアを独立して記録しました。認証ライブラリとADB本体の組み合わせから16用または17用の処理を選びます。未知の組み合わせでは「診断」タブに有効なファイルのハッシュと詳細を表示します。16の元ソースと許可ペアは[android16.md](android16.md)を参照してください。

## 認証APIと接続管理

[Android 17の認証初期化](https://android.googlesource.com/platform/packages/modules/adb/+/refs/heads/android17-release/daemon/auth.cpp)は、`adbd_auth_get_max_version()`が1ならV1のコールバック構造を使います。TailADBはどちらの認証ABIでも1を返します。V2/V3の開始・停止通知を受けるために、標準Wi-Fi TLSサーバーやsystem_serverとの接続を作る必要はありません。

supervisorは既知ペアの照合または未登録ペアの監査で選んだ`android16`または`android17`のABI名を追加adbdへ渡します。policyは不明なABI名を拒否し、環境変数を消去します。V1の構造体配置、必須コールバック、許可済み接続元と有効なセッションによる承認を検査します。

ROMのELFでADB本体が必要とする認証関数は13個です。以前のpolicyにはなかった`adbd_auth_register_service`と`adbd_auth_unregister_service`を追加しました。これにより、ローカルcontextが実ライブラリのC++オブジェクトとして扱われる経路を防ぎます。名称不正はAPI定義に合わせたエラーを返し、Tailscale専用listenerで想定外のサービス登録へ入った場合は明示的に停止します。成功を返すだけのダミー登録ではありません。

ヘッダー・引数型は[17の認証API](https://android.googlesource.com/platform/frameworks/native/+/refs/heads/android17-release/libs/adbd_auth/include/adbd_auth.h)と照合しました。Android 17の[Wi-Fi側](https://android.googlesource.com/platform/packages/modules/adb/+/refs/heads/android17-release/daemon/adb_wifi.cpp)、[mDNS側](https://android.googlesource.com/platform/packages/modules/adb/+/refs/heads/android17-release/daemon/mdns.cpp)、`acceptfd`、権限降格の呼び出しも読みました。新旧のlifecycleフラグ経路があるため、実機ではフラグと従来のmDNS経路も確認します。

静的なシンボル照合は次で再現できます。必要な13関数がすべて自作policyのexportにあることを確認しました。名前の一致だけで引数ABIや実行時の安全性が保証されるわけではありません。

```sh
python3 tools/check-auth-abi.py \
  --readelf /path/to/llvm-readelf \
  --adbd /path/to/audited/adbd \
  --policy app/build/generated/nativeLibs/arm64-v8a/libtailadb_policy.so \
  --reference docs/compatibility/android17-auth-symbols.json \
  --output /path/to/auth-coverage.json
```

`android17-auth-symbols.json`の未介入関数の一覧は、修正前の調査基準です。現在の検査結果は実行時の出力先へ保存します。

## 起動失敗後の古い表示を修正

従来は、互換性エラーが永続statusへ書き込まれる前に終了し、定期取得が古い「接続待ち」と接続元を再表示する可能性がありました。次のように変更しています。

- lockの所有を確保した開始要求だけがstatus/peerを書き換えます。競合する開始要求は稼働中の状態を壊しません。
- `ERROR_COMPAT`も永続化し、Java側で汎用的な起動エラーへ上書きしません。
- 「接続待ち」「待受中」を返すには、root PID、実際に開いているlockのinode、排他lock、プロセスの生存を確認します。
- 接続元を返すのは実際に待受中のときだけです。VPN接続待ちや停止後の古いPID・接続元は表示しません。終了理由のエラーは保持します。シンボリックリンクや不正な状態レコードは読みません。

## ビルドと検証

「診断」タブではroot経由でファイルを読み、ADBの組み合わせ、選択ユーザーのTailscale接続、待受の状態を確認できます。診断操作は待受を再起動しません。

動的監査の対象では、ELF監査に合格した場合だけ開始時と診断時に `adbd --version` を試します。試験プロセスをUID/GID 2000へ落とし、ソケット作成を禁止した上で、結果を1.5秒で打ち切ります。バージョンを取得できない場合は通常起動と自動起動を中止します。実際に待受を開始する際は、従来どおりプロセスの分離と認証を検査します。[AOSPのADB起動処理](https://android.googlesource.com/platform/packages/modules/adb/+/refs/heads/main/daemon/main.cpp)

```sh
python3 tools/test-native.py
./gradlew :app:lintRelease :app:assembleRelease
```

`tools/test-native.py` は ASan/UBSan で API 29 の拒否、API 30〜39 の ABI 選択、未知の認証関数の拒否などを検査します。Linux の統合テストでは実際の `policy.c` と `supervisor.c` を使います。

- 認証: 両ABIのV1初期化、未許可ホスト拒否、有効なセッションと許可ホストがそろった場合だけの承認、失効後の拒否、追加APIの停止と不明ABIの拒否。
- 状態: 実際の起動失敗の永続化、lock所有者の確認、競合開始、無関係なPID、終了後の状態・peer除外、symlink拒否。

Linuxの統合試験は、Androidでも実運用backendのあるホストでもなく、使い捨てのLinux環境で行ってください。Androidのヘッダー代用品は`tests/host_include`にあり、APKのコンパイルには含まれません。

```sh
# Disposable Linux only; requires root within that environment.
bash tools/test-linux-integration.sh
```

## Android 17実機の確認（2026-10-20）

署名済みrelease検証版で確認後、通常版0.2.2（code 4）を上書きしました。通常版でも既存設定を維持し、shell・root接続が復帰することを確認しました。専用backendだけを停止・再開しました。端末、SystemUI、One UIホームは再起動していません。

- 実際のADB本体と認証ライブラリのSHA-256が上記ペアと一致。
- Tailscale専用IPv4・VPNインターフェースだけで待受。LANアドレスの同ポートへは接続できない。
- ADB shellはUID/GID 2000、SELinux `u:r:shell:s0`、SELinux全体はEnforcing。
- root許可時は同梱`su`がUID 0、`u:r:ksu:s0`。root未許可で開始したbackendでは同梱`su`が拒否し、絶対パスの`/system/bin/su`でもUID 2000のまま。
- shell未許可ではADB接続がunauthorizedとなり、アプリへ承認待ちの接続元を通知。
- 停止後のstatusはSTOPPEDで、古いpeerを再表示しない。許可済み設定で再開するとshell・root接続が復帰。
- ADB syncでpushしたバイト列を取得し、一致を確認。
- 標準ADBのUSB・TLS接続と共存し、システムADBのTCPポート設定は変更なし。

一時的なテスト用権限はbackendの引数にだけ渡し、保存されたshell/rootホスト設定を変更せず復帰しました。生の接続元アドレス、シリアル、設定バックアップ、セッション情報はGitへ含めません。

## rootコマンドのmount namespace（2026-10-20）

Android 17実機で、アプリから起動したbrokerがアプリのデータ隔離mountを継承し、許可済みrootコマンドでも他アプリのデータが見えない問題を確認しました。認可を済ませたrootコマンドの子プロセスだけがPID 1のmount namespaceを基準に専用namespaceを作るよう変更しました。broker、UID 2000のshell、ほかのプロセスのmountは変更しません。切り替えが失敗した場合はコマンドを実行せず終了します。

修正版の署名済み通常releaseを実機へ更新し、rootで他アプリのデータディレクトリを参照できること、専用mount namespaceであることを確認しました。端末の再起動は不要です。

## Mainline ADB 373041180（2026-11-15）

同じBZI9のOSでも、Mainline ADBが更新されるとADB本体のハッシュが変わります。
0.2.10では、次の完全一致ペアを独立したプロファイルとして追加しました。
旧Android 16・17の確認済みプロファイルや、未検証factory 17の制限は変更しません。

| ファイル | SHA-256 |
| --- | --- |
| `adbd` | `37498581d2dc6f249120a4a9b01087a87013d7cdc63d05ac3d6ce198470dfefb` |
| `libadbd_auth.so` | `46bff7ced0447286293b5597b43a660db0ae3a954dd9a5db9725bf6bb6cb6a6e` |

実機から回収したELFの認証APIは、既存の13関数に加えてweak importの
`adbd_auth_send_message`を持ちます。後者の呼び出しにはAPI 38以上の条件分岐があり、
検証したAPI 37では使いません。既存policyのV1認証処理を維持しています。
このプロファイルをハッシュ照合だけで採用するのはAPI 37に限ります。ほかのSDKでは下記の動的監査に進みます。

通常版へ追加する前に検証用nativeで次を実機確認しました。

- shellはUID 2000と`u:r:shell:s0`、SELinuxはEnforcing。
- root未許可では同梱suを拒否し、絶対パスのsuでもrootに昇格できない。
- 保存済みroot許可を与えた接続元だけがUID 0・`u:r:ksu:s0`を使える。
- Tailscaleのみに待受し、LANの同ポートでは接続できない。
- ADB syncの送受信がバイト単位で一致する。
- 保存済み設定、boot ID、system_serverとSystemUIのPIDは変わらない。

画面操作・OS/SystemUIの再起動は行っていません。通信不能時の互換性エラーは
取り除かず、未対応のADBと認証ライブラリの組み合わせを示す文面へ修正しました。

## Mainline ADB 373041560 と API 30 以降の動的監査

SM-S948Q の 373041560 を SDK 37 専用の完全一致プロファイルに追加しました。
`adbd` の SHA-256 は `109f621d3402cf61c5af19eed597ee8392b8f35672fb3c3537e6330db862dbc7` です。
認証ライブラリと認証関数のインポート（13 関数と weak 参照 1 件）は 373041180 と同じです。

既知のペアと対象 SDK が一致すれば、そのプロファイルを優先します。未登録のペアや対象 SDK が異なるペアには、API 30 以降で共通の ELF64 動的 ABI 監査を行います。

次の条件をすべて満たすと通常起動を許可し、診断に `ABI_AUDITED` と `API 30 / Mainline ABI audited` のような端末の API レベルを含む名前を表示します。

- `adbd` と `libadbd_auth.so` がサイズ上限内の有効な ELF64 で、端末のアーキテクチャに一致する。
- `adbd` が `libadbd_auth.so` と `libc.so` に依存し、必須 6 関数をインポートする。`adbd_auth_*` のインポートはすべて policy が介入する 16 関数に含まれる。
- 隔離環境で `adbd --version` に成功する。

未知の認証関数は global・weak のどちらでもプローブ前に拒否します。動的監査では SDK にかかわらず、`adbd` が `adbd_auth_get_max_version` をインポートすれば `android17`、それ以外は `android16` を選びます。API 36 の arrows M08 の固定プロファイルも、同じ `adbd` を使う 373041180 と同様に `android17` を選びます。

### Android 17.2 / Canary / Android 18 Beta 1 のフレームワーク通知

これらの世代では `libadbd_auth.so` が `adbd_auth_send_message@@LIBADBD_AUTH` をエクスポートします。Mainline `com.google.android.adbd` の global・weak の両方の参照に `libtailadb_policy.so` が介入します。隔離リスナーでは呼び出し元のプロセス、認証コンテキスト、データの有無と長さの整合性を確認し、一方向通知を破棄します。実際の認証ライブラリに独自のコンテキストは渡しません。

ELF 監査とバージョン取得だけでは、関数の引数型や実機での接続までは確認できません。

## 警告を無視して開始

互換性エラーで停止した場合、または診断結果が `ABI_MISMATCH`、`PROBE_OK`、`PROBE_FAILED`、`PROBE_TIMEOUT` の場合は、接続画面の「警告を無視して開始」から起動を試せます。認証エラーや異常終了のリスクを確認し、ダイアログで承諾した場合だけ実行します。`adbd` または `libadbd_auth.so` を読み取れない場合（`READ_FAILED`）はボタンを表示せず、CLI の `--start-force-compat` でも起動を拒否します。

強制開始でも通常の互換性チェックを行い、プロファイルを選べなかった場合だけ SDK 37 以上で `android17`、それ以外で `android16` を指定します。`LD_PRELOAD` によるポリシーの適用、Tailscale IPv4 への固定バインド、UID 2000 への降格、adbd の SELinux コンテキスト `u:r:adbd:s0`、`--ksu-no-new-privs`、許可ホストの制限は通常起動と共通です。

確認結果はアプリのメモリだけに保持し、稼働中のホスト許可変更と待受の再起動に限って引き継ぎます。停止、通常の開始、アプリプロセスの終了で解除されます。通常の `--start` と端末起動時の自動起動には適用しません。

## 残る確認

- ROM内のfactory 17本体（`d4d314…`）での認証・隔離・lifecycle・mDNS動作。通常版で起動を試みる対象ですが、実機接続は未検証です。
- Android 11〜16 の実機での起動と接続、Android 17.2 / Canary / Android 18 Beta 1 での通知処理の確認。
- VPN変更、別プロファイル、別ホスト同時競合、長時間Doze、通常起動・ソフトリブート後の復帰。

システム再起動を伴う確認は、再起動不要な試験を終えてから最後に行います。
