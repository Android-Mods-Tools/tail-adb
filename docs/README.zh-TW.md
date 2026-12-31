# Tail ADB

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · 繁體中文 · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Tail ADB 會在已 root 的 Android 裝置上建立**僅能透過 Tailscale 連線的獨立 ADB 監聽服務**。無論使用 Wi-Fi 或行動數據皆可運作，Android 原生的「無線偵錯」可維持關閉。

Tail ADB 會確認所選 Android 使用者的 Tailscale VPN，並將專用監聽固定繫結至該介面與裝置的 Tailscale IPv4 位址，不會暴露於區域網路。

## 系統需求

- **Android 11（API 30）至 Android 18+（API 38+），僅支援 ARM64（`arm64-v8a`）**。啟動時會檢查裝置上的 ADB 服務與驗證程式庫相容性。
- 支援防止再次提權 `su --ksu-no-new-privs` 的 KernelSU。實機驗證版本代碼為 `32664` 與 `32680`。
- Android 裝置與 PC 均已安裝 Tailscale，且於同一 tailnet 內可由 PC 連線至裝置。
- PC 端須安裝 Android Platform Tools（`adb`）。

不需要設定 Xposed、LSPosed 或 Vector 作用域。Tail ADB 不負責解鎖 Bootloader、取得 root 或登入 Tailscale。

## 安裝與更新

- 從 [GitHub Releases](https://github.com/Android-Mods-Tools/tail-adb/releases) 下載以專用釋出金鑰簽署的 APK 進行安裝。
- Android 15 以上亦可透過 [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager) 安裝與更新 Tail ADB。

若 PC 已與裝置建立 ADB 連線，亦可使用以下指令安裝或更新：

```sh
adb install -r TailAdb-<version>-release.apk
```

首次啟動時 Tail ADB 會自動要求 root 權限。若遭到拒絕，點選錯誤提示即可於 **詳細資訊** 查看授權步驟；在 root 管理應用程式允許 Tail ADB 後，返回並點選 **啟動 ADB**。

## 首次連線

1. 將 Android 裝置與 PC 連線至 Tailscale。
2. Tail ADB 預設使用目前的 Android 使用者。若 Tailscale 執行於工作設定檔等其他使用者，請至 **設定 → 使用的 Tailscale VPN** 選擇該使用者。
3. 在 **連線** 頁面點選 **啟動 ADB**。預設連接埠為 `5555`，停止狀態下可調整為 `1024`–`65535`。
4. 點選 **複製指令** 並在 PC 執行。以下為範例，請使用應用程式實際顯示的位址與連接埠：

```sh
adb connect 100.64.0.10:5555
```

未核准主機的連線會立即中斷。若無其他主機連線中，應用程式會顯示 PC 的 Tailscale IP 與 **等待 shell 核准**。確認來源無誤後開啟 **允許 ADB shell 連線**，待專用監聽重新啟動後再次執行指令。欲新增其他 PC 時，請先中斷目前連線中的主機。

關閉應用程式畫面後監聽仍會持續運作，且不顯示常駐通知。欲結束時請點選 **停止**。

### 在電腦上減少裝置的待機耗電（建議）

如果電腦一直透過網路連線至 ADB，即使沒有執行指令，電腦也可能持續傳送資料以維持連線，尤其是在 Windows 上。這可能會讓 Android 裝置難以進入休眠狀態，增加待機時的耗電量。

在電腦（macOS、Debian、Ubuntu 或 Windows）上安裝 [ADB Idle Guard](https://github.com/Android-Mods-Tools/adb-idle-guard) 後，它只會在 ADB 閒置時自動中斷連線，下次執行 `adb` 指令時會自動重新連線。您可以照常使用原本的指令，並延長裝置的續航時間。

在手機上開啟 Tail ADB，點選 **連線 → 複製連結**，即可複製 GitHub 連結並傳送到電腦。

## 各主機權限與驗證

即使允許 Tail ADB 使用 root，未授權來源仍無法開啟 shell。所有 ADB 工作階段（包含核准 root 提權的 PC）皆以 Android 的 `shell`（UID 2000）身分啟動：

```text
uid=2000(shell) ... context=u:r:shell:s0
```

ADB shell 內的網路操作皆在獨立的網路命名空間中執行，與一般應用程式流量隔離。

可在 **設定 → 已授權主機** 依來源 Tailscale IP 檢視與調整權限，最多登錄 32 台主機。運作期間變更權限會重新啟動專用監聽並中斷所有連線。**唯有目前連線中的所有主機都獲准 root 權限時，新開啟的 shell 才能使用 `su`。** 僅限 shell 的主機斷線後，重新開啟 shell 即可套用最新權限。

| 操作 | 結果 |
| --- | --- |
| 開啟 **允許 root 提權** 並於確認對話框核准 | 同時允許 shell 連線與 root 提權。 |
| 關閉 **允許 root 提權** | 維持 shell 連線權限。 |
| 關閉 **允許 ADB shell 連線** | 一併撤銷 root 權限。 |

預設依來源 Tailscale IP 判定權限。若要同時要求 Android 已註冊的 ADB 金鑰，請先停止監聽並開啟 **設定 → 同時要求 Android 已授權的 ADB 金鑰**。

若需以配對碼或 QR Code 配對，請由 **診斷 → 開啟開發人員選項** 選擇 **無線偵錯**；未顯示開發人員選項時，請由 **開啟裝置資訊** 連續點擊版本號碼 7 次。原生連線與權限由 Android 獨立管理。

## Android 無線偵錯

為節省電力，預設會在 Tail ADB 啟動或恢復監聽時關閉一次 Android 無線偵錯。**這會中斷系統原生的 Wi-Fi ADB 連線。** 若須併用，請在啟動監聽前於 **設定** 關閉自動停用。運作中變更此設定將重新啟動監聽；自舊版更新後請先停止再重新啟動一次。

可在 **連線 → 無線偵錯** 檢視狀態並手動切換。手動開啟的狀態會保留至該次監聽結束；若啟用自動停用，於 Tailscale 重連恢復監聽或重啟 Tail ADB 時會再次關閉。停止或中斷 Tail ADB 不會自動重新開啟無線偵錯。

於已連線 Tail ADB 且**允許 root 提權的主機**上，可使用 Python 3.10 以上與隨附的 `tailadb_watch.py` 執行以下指令（請替換為應用程式顯示的位址）：

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555 --wireless-adb-status
python3 tailadb_watch.py --device 100.64.0.10:5555 --enable-wireless-adb
python3 tailadb_watch.py --device 100.64.0.10:5555 --disable-wireless-adb
```

若使用自動復原專用 ADB 伺服器，請加上 `--server-port <顯示的連接埠>`。指令透過已驗證的 ADB 連線執行，回報目前 `adb_wifi_enabled` 值及（若可取得）Android TLS 連接埠。啟用時裝置可能需要核准目前的 Wi-Fi 網路。

## 相容性檢查與診斷

啟動時會檢查使用中的 Mainline ADB 或裝置內建 ADB 服務（`adbd`）與驗證程式庫（`libadbd_auth.so`）組合。**診斷 → 執行診斷** 可在不重啟監聽的情況下檢視兩者 SHA-256、root 權限、所選 Tailscale 連線、監聽狀態與失敗原因。

### 正常啟動條件

當兩檔案的 SHA-256 與裝置 API 等級符合已登錄條件時，會優先採用對應的固定設定檔。已驗證範例包含 Android 16 的 [arrows We2 Plus M08](compatibility/arrows-m08.md)（`W1VH36H.80-34-2-2-1-12-4`）以及 Android 17 SM-S948Q 上的 Mainline ADB `373041180`、`373041560`。

若組合未登錄或 API 等級不同，API 30 以上（含 API 38+）均採行以下兩項檢查：

1. **ELF64 動態驗證 ABI 稽核** — 確認兩檔案皆為符合裝置的 ELF64 執行檔，且 `adbd` 相依於 `libadbd_auth.so` 與 `libc.so`；須匯入 6 個必要函式，且所有匯入的 `adbd_auth_*` 函式皆涵蓋於 `libtailadb_policy.so` 介入的 16 個函式中。
2. **隔離環境版本檢查** — 僅在動態稽核通過後，於禁止建立 Socket 的 UID/GID 2000 程序執行 `adbd --version`；1.5 秒內取得版本即允許正常啟動，診斷結果為 `ABI_AUDITED`，並顯示如 `API 38 / Mainline ABI audited` 的設定檔名稱。

**僅憑 ELF 稽核與版本檢查無法保證函式參數型別或實機連線。** Android 18 Beta 1 以前的支援係依據官方 ARM64 映像檔分析；啟動監聽時會另行確認程序隔離與驗證機制。

### 新版 ADB 的框架通知

Android 17.2、Canary、Android 18 Beta 1 等版本的 `libadbd_auth.so` 匯出了 `adbd_auth_send_message`。`libtailadb_policy.so` 會同時介入 global 與 weak 參照，在隔離監聽中檢查呼叫程序、驗證環境與資料指標及長度一致性後捨棄單向框架通知，避免 Tail ADB 自訂驗證環境傳入真實的 `libadbd_auth.so`。[相容性與實機驗證範圍（日文）](compatibility/android17.md)

### 忽略警告啟動

若因相容性錯誤停止或診斷顯示未驗證組合警告，可嘗試 **連線 → 忽略警告啟動**。**可能發生驗證失敗或 ADB 服務異常中止。** 僅於確認對話框選擇 **了解風險並啟動** 後執行；無法讀取任一檔案（`READ_FAILED`）時不可使用。

Tailscale 專用繫結、UID 2000 shell 隔離與主機權限限制仍維持有效。此核准僅限本次工作階段（含因變更主機權限觸發的監聽重啟），停止、正常啟動或應用程式結束後即解除，不會延續至開機自動啟動。

## 自動啟動與連線復原

**設定 → 自動啟動** 預設開啟並保留已儲存的關閉設定。當開機次數變更時，應用程式會在開機完成後以既有設定與權限嘗試啟動一次。同一次開機中手動停止或解除強制停止後不會再次自動啟動；若無法取得 root 則顯示錯誤並停止，不會於背景重複要求。

- **連線 → 檢查所選使用者的 Tailscale 連線** 可區分僅其他使用者已連線、未連線或檢查失敗，不會變更目標或權限。
- 已授權 PC 最多可同時建立 8 個 ADB 工作階段，達上限時新連線將等待空位；來自裝置自身 Tailscale IP 的連線會被拒絕。
- 於穩定連線或未連線狀態下，定期 VPN 與狀態檢查（`dumpsys`）的退避間隔會逐步拉長至最長 5 分鐘以節省電力；偵測到網路切換時會提前檢查 VPN，同一 Tailscale 連線仍有效時切換網路不中斷監聽。
- 無法再確認所選使用者的 VPN 時會關閉監聽並拉長間隔重試，重新確認連線後重建監聽；斷線期間執行的指令不保證持續。

### PC 端自動復原（選用）

若 TCP 可通但 ADB 無回應，可在 PC 執行 `tailadb_watch.py`（需 Python 3.10 以上與新版 Android Platform Tools）：

1. 從釋出附件或原始碼 `tools/tailadb_watch.py` 儲存 `tailadb_watch.py` 至 PC。
2. 從一般 ADB 伺服器中斷此裝置。
3. 選擇 **連線 → 複製 PC 端復原指令**，於腳本所在目錄執行：

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555
```

腳本會啟動專用本機 ADB 伺服器並顯示 `adb -P <port> -s <device>` 前綴，比對裝置狀態與 ADB 回應，重連無效時僅重啟該專用伺服器（重啟後請使用新連接埠）。一般 ADB 伺服器不受影響，按 Ctrl+C 結束。

狀態查詢 TCP 連接埠為 ADB 連接埠加 1（ADB 為 `65535` 時為 `65534`），僅限透過 Tailscale 獲准 shell 權限的主機讀取。若該埠無法開啟，ADB 仍可用，但 PC 復原指令會停用。

## 支援語言與外觀

Tail ADB 支援全部 10 種語言。您可同時透過**應用程式內語言選擇器**（**設定 → 應用程式語言**）與 Android 13 以上 **OS「應用程式語言」設定**（`android:localeConfig`），選擇跟隨系統語言或僅為 Tail ADB 指定顯示語言：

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

於 Material 3 介面開啟 **設定 → Material You** 可依桌布套用 Dynamic Color；關閉或裝置不支援時則使用標準藍色主題。

## 授權與開發資料

Tail ADB 採 [MIT License](../LICENSE) 釋出，非 Tailscale 官方應用程式。

於 **設定 → 授權** 可檢視本應用程式與開放原始碼程式庫清單，依名稱、授權或 ID 搜尋並複製授權本文與歸屬聲明。相依程式庫資訊亦列於 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)。

釋出版 APK 採用 R8 最佳化與資源縮減，原生程式庫僅含 `arm64-v8a`，語系資源僅保留支援的 10 種語言（`en`、`ja`、`ko`、`zh-rCN`、`zh-rTW`、`ru`、`pt-rBR`、`in`、`tr`、`es`）以縮減體積。

[開發者指南（日文）](development.md) · [建置環境](build-environment.md) · [程式碼風格（日文）](source-style.md)

## 支持開發

如果這個專案對你有幫助，歡迎透過 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的開發工作。

[![支持開發](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
