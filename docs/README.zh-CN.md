# Tail ADB

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · 简体中文 · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Tail ADB 在已 root 的 Android 设备上创建**仅可通过 Tailscale 访问的独立 ADB 监听服务**。无论使用 Wi-Fi 还是移动数据均可工作，且无需开启 Android 原生的“无线调试”。

Tail ADB 会校验所选 Android 用户的 Tailscale VPN，并将专用监听绑定到该接口及设备的 Tailscale IPv4 地址，不会暴露到局域网中。

## 运行要求

- **Android 11（API 30）至 Android 18+（API 38+），仅限 ARM64（`arm64-v8a`）**。启动时会检测设备上的 ADB 守护进程与认证库兼容性。
- 支持 `su --ksu-no-new-privs`（防再次提权）的 KernelSU。实机验证版本代码为 `32664` 与 `32680`。
- Android 设备与 PC 均已安装 Tailscale，且同一 tailnet 内 PC 可访问该设备。
- PC 上已安装 Android Platform Tools（`adb`）。

无需配置 Xposed、LSPosed 或 Vector 作用域。Tail ADB 不提供解锁 Bootloader、获取 root 或登录 Tailscale 的功能。

## 安装与更新

- 从 [GitHub Releases](https://github.com/Android-Mods-Tools/tail-adb/releases) 下载使用专用发布密钥签名的 APK 并安装。
- 在 Android 15 及以上系统中，也可通过 [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager) 安装与更新 Tail ADB。

若 PC 当前已建立 ADB 连接，也可以执行以下命令安装或更新：

```sh
adb install -r TailAdb-<version>-release.apk
```

首次启动时 Tail ADB 会自动请求 root 权限。若被拒绝，点击错误提示即可在 **详情** 中查看授权步骤；在 root 管理器中允许 Tail ADB 后返回应用并点击 **启动 ADB**。

## 首次连接

1. 将 Android 设备与 PC 连接到 Tailscale。
2. Tail ADB 默认使用当前 Android 用户。如果 Tailscale 运行在工作资料等其他用户下，请在 **设置 → 使用的 Tailscale VPN** 中选择对应用户。
3. 在 **连接** 页面点击 **启动 ADB**。默认端口为 `5555`，可在停止状态下修改为 `1024`–`65535`。
4. 点击 **复制命令** 并在 PC 上执行。下面仅为示例，请以应用内显示的地址和端口为准：

```sh
adb connect 100.64.0.10:5555
```

未获授权的连接会被立即断开。若当前没有其他已连接主机，应用会显示 PC 的 Tailscale IP 与 **等待 shell 授权**。确认来源无误后开启 **允许 ADB shell 连接**，待专用监听重启后重新执行命令即可。添加另一台 PC 时，请先断开当前已连接的主机。

关闭应用界面后监听仍会在后台持续运行，且不显示常驻通知。需要结束时请点击 **停止**。

### 在电脑上减少设备的待机耗电（推荐）

如果电脑一直通过网络连接 ADB，即使没有执行命令，电脑也可能持续发送数据以维持连接，尤其是在 Windows 上。这可能会使 Android 设备难以进入休眠状态，导致耗电加快。

在电脑（macOS、Debian、Ubuntu 或 Windows）上安装 [ADB Idle Guard](https://github.com/Android-Mods-Tools/adb-idle-guard) 后，它只会在 ADB 空闲时自动断开连接，下次执行 `adb` 命令时会自动重连。您可以照常使用原来的命令，同时延长设备的续航时间。

在手机上打开 Tail ADB，点击 **连接 → 复制链接**，即可复制 GitHub 链接并将其发送到电脑。

## 按主机划分的权限与认证

即使授予 Tail ADB root 权限，未授权来源也无法打开 shell。所有 ADB 会话（包括已授权 root 提权的 PC）均以 Android 的 `shell`（UID 2000）身份启动：

```text
uid=2000(shell) ... context=u:r:shell:s0
```

ADB shell 内的网络操作运行在独立网络命名空间中，与普通应用流量隔离。

在 **设置 → 已授权主机** 中可按来源 Tailscale IP 查看或修改权限，最多支持 32 台主机。运行期间修改权限会重启专用监听并断开全部连接。**仅当所有当前已连接主机均具备 root 权限时，新打开的 shell 才能使用 `su`。** 当仅限 shell 的主机断开后，重新打开 shell 即可生效。

| 操作 | 结果 |
| --- | --- |
| 开启 **允许 root 提权** 并在确认弹窗中允许 | 同时允许 shell 连接与 root 提权。 |
| 关闭 **允许 root 提权** | 保留 shell 连接权限。 |
| 关闭 **允许 ADB shell 连接** | 同时撤销 root 权限。 |

默认依据来源 Tailscale IP 判定权限。如需同时要求已在 Android 中注册的 ADB 密钥，请先停止监听并开启 **设置 → 同时要求 Android 已授权的 ADB 密钥**。

若需使用配对码或二维码配对，可通过 **诊断 → 打开开发者选项** 进入 **无线调试**；若未显示开发者选项，请通过 **打开设备信息** 连续点击版本号 7 次。系统原生连接与权限由 Android 独立管理。

## Android 无线调试

为节省电量，默认情况下 Tail ADB 在启动或恢复监听时会一次性关闭 Android 无线调试。**这会断开系统原生的 Wi-Fi ADB 连接。** 如需同时使用，请在启动监听前于 **设置** 中关闭自动禁用选项。运行中修改该设置将重启监听；从旧版升级后请先手动停止再重新启动一次。

可在 **连接 → 无线调试** 查看状态或手动开关。手动开启后会维持至本次监听结束；若启用了自动禁用，在 Tailscale 重连恢复监听或重启 Tail ADB 时会再次自动关闭。停止或断开 Tail ADB 不会自动重新开启无线调试。

在已连接 Tail ADB 且**已允许 root 提权的主机**上，可使用 Python 3.10+ 与附带的 `tailadb_watch.py` 执行以下命令（请替换为应用显示的连接地址）：

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555 --wireless-adb-status
python3 tailadb_watch.py --device 100.64.0.10:5555 --enable-wireless-adb
python3 tailadb_watch.py --device 100.64.0.10:5555 --disable-wireless-adb
```

若正在使用自动恢复专用 ADB 服务器，请追加 `--server-port <显示的端口>`。命令通过已认证的 ADB 连接执行，输出当前 `adb_wifi_enabled` 值及（如可获取）Android TLS 监听端口。启用时设备端可能需要确认允许当前 Wi-Fi 网络。

## 兼容性检查与诊断

启动时会校验当前生效的 Mainline ADB 或系统自带 ADB 守护进程（`adbd`）与认证库（`libadbd_auth.so`）组合。**诊断 → 运行诊断** 可在不重启监听的情况下检查两者的 SHA-256、root 权限、所选 Tailscale 连接、监听状态及失败原因。

### 正常启动条件

若两个文件的 SHA-256 与设备 API 级别匹配已注册条目，将优先采用对应的固定配置。已实机验证的示例包括 Android 16 的 [arrows We2 Plus M08](compatibility/arrows-m08.md)（`W1VH36H.80-34-2-2-1-12-4`）以及 Android 17 SM-S948Q 上的 Mainline ADB `373041180`、`373041560`。

当组合未注册或 API 级别超出配置范围时，API 30 及以上（含 API 38+）均执行以下两步检测：

1. **ELF64 动态认证 ABI 审计** — 校验两个文件均为匹配设备的有效 ELF64 二进制，且 `adbd` 依赖 `libadbd_auth.so` 与 `libc.so`；必须导入 6 个必需函数，且所有导入的 `adbd_auth_*` 函数均在 `libtailadb_policy.so` 拦截的 16 个函数之内。
2. **隔离环境版本探测** — 仅当动态审计通过后，在禁止创建套接字的 UID/GID 2000 进程中运行 `adbd --version`；1.5 秒内成功获取版本即可正常启动，诊断结果为 `ABI_AUDITED`，并显示如 `API 38 / Mainline ABI audited` 的配置名。

**仅靠 ELF 审计与版本探测无法保证函数参数类型或实机连接绝对无误。** Android 18 Beta 1 之前的支持基于官方 ARM64 镜像分析；启动监听时会另行校验进程隔离与认证流程。

### 新版 ADB 的框架通知

在 Android 17.2、Canary、Android 18 Beta 1 等版本中，`libadbd_auth.so` 导出了 `adbd_auth_send_message`。`libtailadb_policy.so` 会同时拦截对该函数的 global 与 weak 引用，在隔离监听中校验调用进程、认证上下文以及数据指针与长度一致性后丢弃发往框架的单向通知，防止 Tail ADB 的自定义认证上下文传入真实的 `libadbd_auth.so`。[兼容性与实机验证范围（日语）](compatibility/android17.md)

### 忽略警告启动

因兼容性错误停止或诊断提示未验证组合警告时，可尝试 **连接 → 忽略警告启动**。**这可能导致认证失败或守护进程异常退出。** 仅在确认弹窗选择 **了解风险并启动** 后执行；若任一文件无法读取（`READ_FAILED`）则不可用。

Tailscale 专用绑定、UID 2000 shell 隔离和授权主机限制依然生效。该确认仅限当前会话（包含因修改主机权限触发的监听重启），停止、正常启动或应用进程结束即失效，不会继承到开机自启。

## 开机自启与连接恢复

**设置 → 自动启动** 默认开启并保留用户关闭的选择。系统重启次数变化后，应用会在启动完成后使用已保存的设置与权限尝试启动一次。同一次开机内手动停止或解除强行停止后不会再次自动启动；若无 root 权限则报错停止，不会在后台反复请求。

- **连接 → 检查所选用户的 Tailscale 连接** 可区分“仅其他用户已连接”“未连接”“检查失败”，不会改动连接目标或权限。
- 已授权 PC 最多可同时建立 8 个并发 ADB 会话，超出后新连接需等待空闲槽位；来自设备自身 Tailscale IP 的连接会被拒绝。
- 处于稳定已连接或未连接状态时，应用会将定期 VPN 与状态检查（`dumpsys`）的退避间隔逐步延长至最长 5 分钟以节省电量；检测到网络切换时会提前检查 VPN，同一 Tailscale 连接有效时切换网络仍保持监听不断。
- 若无法再确认所选用户的 VPN，将关闭监听并按递增间隔重试，确认恢复后重新建立监听；断网期间正在执行的命令无法保证继续。

### PC 端自动恢复（可选）

若 TCP 可达但 ADB 无响应，可在 PC 上运行 `tailadb_watch.py`（需 Python 3.10+ 及较新版 Android Platform Tools）：

1. 从发布附件或源码 `tools/tailadb_watch.py` 保存 `tailadb_watch.py` 到 PC。
2. 从常规 ADB 服务器断开该设备。
3. 点击 **连接 → 复制 PC 端恢复命令**，在脚本所在目录执行：

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555
```

脚本会启动专用本地 ADB 服务器并输出应使用的 `adb -P <port> -s <device>` 前缀，对照设备上报状态与 ADB 响应，在重连无效时仅重启该专用服务器（重启后请改用新显示的端口）。常规 ADB 服务器不受影响，按 Ctrl+C 退出。

状态查询 TCP 端口为 ADB 端口号加 1（ADB 为 `65535` 时为 `65534`），仅允许经 Tailscale 获准 shell 权限的主机读取。即使该端口无法打开，ADB 仍可使用，但 PC 恢复命令会被禁用。

## 支持语言与外观

Tail ADB 支持全部 10 种语言。您可以通过**应用内语言选择器**（**设置 → 应用语言**）以及 Android 13 及以上系统的 **OS“应用语言”设置**（`android:localeConfig`）两种方式，选择跟随系统语言或为 Tail ADB 单独指定语言：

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

在 Material 3 界面中开启 **设置 → Material You** 可启用随壁纸取色的 Dynamic Color；关闭或设备不支持时使用标准蓝色主题。

## 许可证与开发资料

Tail ADB 基于 [MIT License](../LICENSE) 发布，并非 Tailscale 官方应用。

在 **设置 → 许可证** 中可查看本应用与开源依赖列表，按名称、许可证或 ID 搜索并复制许可证正文与归属声明。依赖信息同时收录于 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)。

发布版 APK 启用 R8 优化与资源缩减，仅包含 `arm64-v8a` 原生库，并仅保留支持的 10 种语言资源（`en`、`ja`、`ko`、`zh-rCN`、`zh-rTW`、`ru`、`pt-rBR`、`in`、`tr`、`es`）以减小体积。

[开发者指南（日语）](development.md) · [构建环境](build-environment.md) · [代码规范（日语）](source-style.md)

## 支持开发

如果这个项目对你有帮助，欢迎通过 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的开发工作。

[![支持开发](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
