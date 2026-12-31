# Tail ADB

日本語 · [English](README.en.md) · [한국어](docs/README.ko.md) · [简体中文](docs/README.zh-CN.md) · [繁體中文](docs/README.zh-TW.md) · [Русский](docs/README.ru.md) · [Português (Brasil)](docs/README.pt-BR.md) · [Bahasa Indonesia](docs/README.id.md) · [Türkçe](docs/README.tr.md) · [Español](docs/README.es.md)

Tail ADB は、root 化した Android 端末に **Tailscale 経由でのみ接続できる独立した ADB 待受**を作ります。Wi-Fi とモバイルデータのどちらでも使え、Android の「ワイヤレスデバッグ」はオフのままで構いません。

Tail ADB は選択した Android ユーザーの Tailscale VPN を確認し、専用の待受をそのインターフェースと端末の Tailscale IPv4 アドレスに固定します。この待受は LAN に公開されません。

## 対応環境

- **Android 11（API 30）〜 Android 18+（API 38+）、ARM64（`arm64-v8a`）専用**。起動時に端末の ADB 本体と認証ライブラリの互換性を確認します。
- 再昇格を防ぐ `su --ksu-no-new-privs` に対応した KernelSU。実機で確認したバージョンコードは `32664` と `32680` です。
- Android 端末と PC の両方に Tailscale をインストールし、同じ tailnet 内で PC から端末へ接続できること。
- PC に Android Platform Tools（`adb`）が必要です。

Xposed、LSPosed、Vector のスコープ設定は不要です。ブートローダーの解除、root 化、Tailscale へのログインは Tail ADB では行えません。

## インストールと更新

- [GitHub Releases](https://github.com/Android-Mods-Tools/tail-adb/releases) から専用のリリース鍵で署名した APK をダウンロードしてインストールします。
- Android 15 以降では [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager) からも Tail ADB をインストール・更新できます。

すでに PC から ADB 接続できる場合は、次のコマンドでもインストール・更新できます。

```sh
adb install -r TailAdb-<version>-release.apk
```

初回起動時に Tail ADB が root 権限を自動で要求します。拒否した場合は、エラー表示をタップすると「詳細」に許可手順が表示されます。root 管理アプリで Tail ADB を許可し、アプリに戻って「ADBを開始」を押してください。

## 初めて接続する

1. Android 端末と PC を Tailscale に接続します。
2. Tail ADB は初期状態で現在の Android ユーザーを使います。仕事用プロファイルなどで Tailscale を使っている場合は、「設定」→「使用するTailscale VPN」でそのユーザーを選びます。
3. 「接続」で「ADBを開始」を押します。ポートの初期値は `5555` で、停止中に `1024`〜`65535` の範囲で変更できます。
4. 「コマンドをコピー」で接続コマンドをコピーし、PC で実行します。以下は例です。実際にはアプリに表示されたアドレスとポートを使ってください。

```sh
adb connect 100.64.0.10:5555
```

未許可の接続はすぐに切断されます。他のホストが接続していないときは、アプリに PC の Tailscale IP と「shell許可待ち」が表示されます。接続元を確認して「ADB shell接続を許可」をオンにし、専用待受の再起動後にもう一度コマンドを実行してください。別の PC を新たに登録するときは、接続中のホストをいったん切断してから操作してください。

アプリの画面を閉じても、常駐通知を出さずに待受を続けます。終了するときは「停止」を押します。

### PC 側で待機中の電池消費を抑える（推奨）

PC からネットワーク経由で ADB に接続したままにすると、特に Windows では、操作していない間も接続を維持するための通信が続くことがあります。Android 端末がスリープしにくくなり、電池が早く減る原因になります。

PC（macOS / Debian / Ubuntu / Windows）に [ADB Idle Guard](https://github.com/Android-Mods-Tools/adb-idle-guard) を入れると、ADB を使っていない間だけ自動で切断し、次に `adb` コマンドを実行すると自動で再接続します。普段のコマンドを変えずに、端末の電池持ちを改善できます。

スマートフォンで案内を見ている場合は、Tail ADB の「接続」→「リンクをコピー」で GitHub のリンクをコピーして PC に送れます。

## ホストごとの権限と認証

Tail ADB 自体に root を許可しても、未許可の接続元には shell を開きません。すべての ADB セッションは、root 昇格を許可した PC も含め、Android の `shell`（UID 2000）で始まります。

```text
uid=2000(shell) ... context=u:r:shell:s0
```

ADB shell 内のネットワーク操作は、通常のアプリの通信から隔離したネットワーク名前空間で行われます。

「設定」→「許可済みホスト」で、接続元の Tailscale IP ごとに権限を確認・変更できます。登録できるホストは最大 32 件です。動作中に権限を変更すると専用待受が再起動し、すべての接続が切れます。**新しい shell で `su` を使えるのは、接続中の全ホストに root を許可した場合だけです。** shell のみ許可したホストを切断した後は、shell を開き直すと新しい権限が反映されます。

| 操作 | 結果 |
| --- | --- |
| 「root昇格を許可」をオンにして確認ダイアログで許可 | shell 接続と root 昇格の両方を許可します。 |
| 「root昇格を許可」をオフ | shell の許可は維持されます。 |
| 「ADB shell接続を許可」をオフ | root の許可も失効します。 |

初期設定では接続元の Tailscale IP で許可を判定します。Android に登録済みの ADB 鍵も必須にするには、待受を停止して「設定」→「Androidで許可したADB鍵も要求する」をオンにします。

コードや QR コードでペア設定するには、「診断」→「開発者向けオプションを開く」から「ワイヤレスデバッグ」を選びます。開発者向けオプションが表示されない場合は、「端末情報を開く」からビルド番号を 7 回タップしてください。標準の接続と権限は Android が独立して管理します。

## Android のワイヤレスデバッグ

初期設定では、電池消費を抑えるため、Tail ADB が待受を開始・再開したときに Android のワイヤレスデバッグを一度だけオフにします。**標準の Wi-Fi 経由の ADB 接続は切断されます。** 併用する場合は、待受を開始する前に「設定」で自動無効化をオフにしてください。動作中にこの設定を変更すると待受が再起動します。旧版から更新した場合は、既存の待受を一度停止して再開してください。

「接続」→「ワイヤレスデバッグ」で状態を確認し、オン・オフを切り替えられます。手動でオンにした設定は同じ待受中は維持され、Tailscale の再接続で待受が復帰したときや Tail ADB の再起動時に再び自動無効化されます。停止や切断で自動的にオンに戻ることはありません。

PC からは Tail ADB 接続済みで **root 昇格を許可したホスト**で、次のうち必要なコマンドを実行します。Python 3.10 以降と同梱の `tailadb_watch.py` を使い、接続先はアプリに表示された値に置き換えてください。

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555 --wireless-adb-status
python3 tailadb_watch.py --device 100.64.0.10:5555 --enable-wireless-adb
python3 tailadb_watch.py --device 100.64.0.10:5555 --disable-wireless-adb
```

自動復旧用の専用 ADB サーバーを使用中は `--server-port <表示されたポート>` を追加します。コマンドは認証済みの ADB 接続で実行され、`adb_wifi_enabled` の現在値と、取得できた場合は Android の TLS 待受ポートを表示します。有効化には端末で Wi-Fi ネットワークの許可が必要な場合があります。

## 互換性の確認と診断

起動時に、使用中の Mainline ADB または端末付属の ADB 本体（`adbd`）と認証ライブラリ（`libadbd_auth.so`）の組み合わせを確認します。「診断」→「診断を実行」では、待受を再起動せずに両ファイルの SHA-256、root 権限、選択中の Tailscale 接続、待受の状態や失敗理由を確認できます。

### 通常起動の条件

両ファイルの SHA-256 と端末の API レベルが登録条件に一致すれば、該当する固定プロファイルを優先します。確認済みの例には Android 16 の [arrows We2 Plus M08](docs/compatibility/arrows-m08.md)（`W1VH36H.80-34-2-2-1-12-4`）と、Android 17 の SM-S948Q で使われる Mainline ADB `373041180`、`373041560` があります。

組み合わせが未登録の場合や、端末の API レベルが登録条件と異なる場合は、次の確認を行います。API 30 以降で共通の手順を使い、API 38 以降にも適用します。

1. **ELF64 動的認証 ABI 監査** — 両ファイルが端末に合う ELF64 形式で、`adbd` が `libadbd_auth.so` と `libc.so` に依存することを確認します。さらに、必須の 6 関数をインポートしており、インポートするすべての `adbd_auth_*` 関数が `libtailadb_policy.so` の介入対象 16 関数に含まれている必要があります。
2. **隔離環境でのバージョン確認** — 動的監査に通った場合のみ、ソケット作成を禁止した UID/GID 2000 のプロセスで `adbd --version` を実行します。1.5 秒以内にバージョンを取得できれば通常起動を許可します。診断結果は `ABI_AUDITED` となり、画面に監査とバージョン確認の合格メッセージと `API 38 / Mainline ABI audited` のようなプロファイル名が表示されます。

**ELF 監査とバージョン確認だけでは、関数の引数型や実機での接続までは保証できません。** Android 18 Beta 1 までの対応は公式 ARM64 イメージの解析に基づきます。待受を開始するときには、別途プロセスの分離と認証を確認します。

### 新しい ADB のフレームワーク通知

Android 17.2、Canary、Android 18 Beta 1 などの `libadbd_auth.so` は `adbd_auth_send_message` を公開しています。`libtailadb_policy.so` はこの関数への global・weak 双方の参照に介入します。隔離した待受では、呼び出し元プロセス、認証コンテキスト、データの有無と長さの整合性を確認し、フレームワーク宛ての一方向通知を破棄します。これにより Tail ADB 独自の認証コンテキストが実際の `libadbd_auth.so` に渡るのを防ぎます。[互換性と実機検証の範囲](docs/compatibility/android17.md)

### 警告を無視して開始

互換性エラーで停止した場合や、診断で未検証の組み合わせなどの警告が出た場合は、「接続」→「警告を無視して開始」から起動を試せます。**認証エラーや ADB 本体の異常終了が起こる可能性があります。** 確認ダイアログで「リスクを理解して開始」を選んだ場合だけ実行します。どちらかのファイルを読み取れない場合（`READ_FAILED`）は利用できません。

Tailscale 専用のバインド、UID 2000 での shell 分離、許可ホストの制限は維持されます。承諾は今回のセッションに限り、稼働中のホスト権限変更に伴う待受の再起動にも適用されます。停止、通常起動、アプリプロセスの終了で解除され、端末起動時の自動起動には引き継がれません。

## 自動起動と接続の復旧

「設定」→「自動起動」は初期状態でオンです。保存済みのオフ設定は維持されます。Android の起動回数が変わると、起動完了後に保存した設定と権限で一度だけ開始を試みます。同じ起動中に手動で停止した場合や強制停止を解除した場合は自動で開始しません。起動回数を取得できない端末では手動で開始してください。root が使えない場合はエラーを表示して停止し、バックグラウンドで要求を繰り返しません。

- 「接続」→「選択したユーザーのTailscale接続を確認」で、別ユーザーだけの接続、未接続、確認失敗を区別できます。確認操作で接続先や権限は変わりません。複数の VPN 候補が表示された場合は使用するユーザーを確認し、同一ユーザーに複数ある場合は余分な VPN を切断してください。
- 許可済みの PC から合計 8 セッションまで同時に接続できます。上限に達すると、次の接続は空きができるまで待機します。端末自身の Tailscale IP からの接続は拒否します。
- 状態が安定している接続中・未接続時は、定期的な VPN・状態確認（`dumpsys`）の間隔を最大 5 分まで段階的に延ばして電池消費を抑えます。回線の変化を検出すると VPN の確認を早めます。同じ Tailscale 接続が有効なら、回線が切り替わっても待受を維持します。
- 選択したユーザーの VPN を確認できなくなると待受を閉じ、間隔を空けて再試行します。接続を再確認できると待受を作り直します。通信断中に実行していたコマンドの継続は保証できません。

### PC 側の自動復旧（任意）

TCP は通るのに ADB が応答しない場合は、PC で `tailadb_watch.py` を使えます。Python 3.10 以降と新しい Android Platform Tools が必要です。

1. リリースに添付された `tailadb_watch.py` を PC に保存します。ソース内の `tools/tailadb_watch.py` も使えます。
2. 通常の ADB サーバーから同じ端末への接続を切ります。
3. 「接続」→「PC側の復旧コマンドをコピー」でコピーしたコマンドを、スクリプトを保存したディレクトリで実行します。

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555
```

スクリプトは専用のローカル ADB サーバーを起動し、接続用の `adb -P <port> -s <device>` を表示します。端末の状態と ADB の応答を照合し、再接続でも復旧しない場合に専用サーバーだけを再起動します。再起動後は新しく表示されたポートを使ってください。通常の ADB サーバーは停止しません。終了は Ctrl+C です。

状態確認用の TCP ポートは ADB ポートの次の番号です（`65535` の場合は `65534`）。Tailscale 経由で shell 許可済みのホストだけが読み取れます。このポートを開けなくても ADB は使えますが、PC 側の復旧コマンドは無効になります。

## 対応言語と外観

Tail ADB は全 10 言語に対応しています。**アプリ内の言語ピッカー**（「設定」→「アプリの言語」）と、Android 13 以降の **OS「アプリの言語」設定**（`android:localeConfig`）の両方から、端末の言語に従うか Tail ADB 単体の表示言語を切り替えられます。

- 日本語（`ja`）
- English（`en`）
- 한국어（`ko`）
- 简体中文（`zh-CN`）
- 繁體中文（`zh-TW`）
- Русский（`ru`）
- Português (Brasil)（`pt-BR`）
- Bahasa Indonesia（`id`）
- Türkçe（`tr`）
- Español（`es`）

Material 3 の画面で「設定」→「Material You」をオンにすると、壁紙に合わせた配色（Dynamic Color）を使います。オフの場合や非対応端末では標準のブルーテーマになります。

## ライセンスと開発資料

Tail ADB は [MIT License](LICENSE) で公開しています。Tailscale 社の公式アプリではありません。

「設定」→「ライセンス」では、このアプリとオープンソースライブラリを一覧で確認し、名前・ライセンス・ID で検索できます。各項目のライセンス本文と、該当する場合は帰属・通知を表示してコピーできます。依存ライブラリの情報は [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) にも掲載しています。

リリース APK は R8 による最適化とリソース縮小を行い、ネイティブライブラリを `arm64-v8a`、言語リソースを対応 10 言語（`en`, `ja`, `ko`, `zh-rCN`, `zh-rTW`, `ru`, `pt-rBR`, `in`, `tr`, `es`）に限定してサイズを抑えています。

[開発者向けガイド](docs/development.md) · [ビルド環境](docs/build-environment.md) · [ソースの書式](docs/source-style.md)

## 開発を応援する

このプロジェクトが役に立ったら、[GitHub Sponsors](https://github.com/sponsors/ryuya0124) で開発を応援していただけるとうれしいです。

[![開発を応援する](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
