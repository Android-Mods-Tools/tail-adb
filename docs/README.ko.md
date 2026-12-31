# Tail ADB

[日本語](../README.md) · [English](../README.en.md) · 한국어 · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Tail ADB는 루팅된 Android 기기에 **Tailscale을 통해서만 접속할 수 있는 독립된 ADB 리스너**를 생성합니다. Wi-Fi와 모바일 데이터 모두에서 작동하며, Android의 **무선 디버깅**을 꺼 둔 상태에서도 사용할 수 있습니다.

Tail ADB는 선택한 Android 사용자의 Tailscale VPN을 확인하고, 전용 리스너를 해당 인터페이스와 기기의 Tailscale IPv4 주소에 고정합니다. 이 리스너는 LAN에 노출되지 않습니다.

## 지원 환경

- **Android 11(API 30) ~ Android 18+(API 38+), ARM64(`arm64-v8a`) 전용**. 시작 시 기기의 ADB 데몬과 인증 라이브러리의 호환성을 확인합니다.
- 재상승을 방지하는 `su --ksu-no-new-privs`를 지원하는 KernelSU. 실기기 테스트는 버전 코드 `32664`와 `32680`에서 진행되었습니다.
- Android 기기와 PC 모두에 Tailscale이 설치되어 있고, 같은 tailnet 내에서 PC가 기기에 접속할 수 있어야 합니다.
- PC에 Android Platform Tools(`adb`)가 필요합니다.

Xposed, LSPosed, Vector 스코프 설정은 필요하지 않습니다. Tail ADB는 부트로더 잠금 해제, 루팅, Tailscale 로그인을 대신 수행하지 않습니다.

## 설치 및 업데이트

- [GitHub Releases](https://github.com/Android-Mods-Tools/tail-adb/releases)에서 전용 릴리스 키로 서명된 APK를 다운로드해 설치합니다.
- Android 15 이상에서는 [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager)에서도 Tail ADB를 설치하고 업데이트할 수 있습니다.

PC에서 이미 ADB로 연결되어 있다면 아래 명령으로도 설치 및 업데이트할 수 있습니다.

```sh
adb install -r TailAdb-<version>-release.apk
```

처음 실행하면 Tail ADB가 자동으로 root 권한을 요청합니다. 거부한 경우 오류 표시를 탭하면 **세부 정보**에 허용 안내가 나타납니다. root 관리 앱에서 Tail ADB를 허용한 뒤 앱으로 돌아와 **ADB 시작**을 누르세요.

## 처음 연결하기

1. Android 기기와 PC를 Tailscale에 연결합니다.
2. Tail ADB는 기본적으로 현재 Android 사용자를 사용합니다. 직장 프로필 등 다른 사용자에서 Tailscale을 실행 중이라면 **설정 → 사용할 Tailscale VPN**에서 해당 사용자를 선택하세요.
3. **연결** 화면에서 **ADB 시작**을 누릅니다. 기본 포트는 `5555`이며, 중지 상태에서 `1024`~`65535` 범위로 변경할 수 있습니다.
4. **명령 복사**를 눌러 연결 명령을 복사한 뒤 PC에서 실행합니다. 아래는 예시이며, 실제로는 앱에 표시된 주소와 포트를 사용하세요.

```sh
adb connect 100.64.0.10:5555
```

허용되지 않은 호스트의 연결은 즉시 종료됩니다. 다른 호스트가 연결되어 있지 않으면 앱에 PC의 Tailscale IP와 **shell 승인 대기 중**이 표시됩니다. 접속 출처를 확인하고 **ADB shell 연결 허용**을 켠 뒤, 전용 리스너가 재시작되면 명령을 다시 실행하세요. 다른 PC를 새로 등록하려면 먼저 연결 중인 호스트의 연결을 해제하세요.

앱 화면을 닫아도 상주 알림 없이 대기를 유지합니다. 종료하려면 **중지**를 누르세요.

### PC에서 대기 중 배터리 소모 줄이기(권장)

PC에서 네트워크를 통해 ADB에 계속 연결해 두면 명령을 실행하지 않을 때도 연결을 유지하기 위한 통신이 이어질 수 있습니다. 특히 Windows에서 이런 현상이 자주 발생하며, Android 기기가 절전 모드로 전환되지 않아 배터리가 빨리 닳을 수 있습니다.

PC(macOS, Debian, Ubuntu, Windows)에 [ADB Idle Guard](https://github.com/Android-Mods-Tools/adb-idle-guard)를 설치하면 ADB를 사용하지 않을 때만 자동으로 연결을 끊고 다음 `adb` 명령을 실행할 때 다시 연결합니다. 평소처럼 명령을 사용하면서 기기의 배터리를 절약할 수 있습니다.

휴대전화에서 Tail ADB의 **연결 → 링크 복사**를 누르면 GitHub 링크를 복사해 PC로 보낼 수 있습니다.

## 호스트별 권한 및 인증

Tail ADB 자체에 root를 허용하더라도 미승인 호스트에는 shell을 열지 않습니다. root 승격을 허용한 PC를 포함해 모든 ADB 세션은 Android의 `shell`(UID 2000)로 시작합니다.

```text
uid=2000(shell) ... context=u:r:shell:s0
```

ADB shell 내부의 네트워크 작업은 일반 앱 통신과 분리된 별도의 네트워크 네임스페이스에서 실행됩니다.

**설정 → 허용된 호스트**에서 출발지 Tailscale IP별로 권한을 확인하고 변경할 수 있습니다. 최대 32개의 호스트를 등록할 수 있습니다. 동작 중 권한을 변경하면 전용 리스너가 재시작되며 모든 연결이 끊어집니다. **새 shell에서 `su`를 사용할 수 있는 것은 연결된 모든 호스트에 root가 허용된 경우뿐입니다.** shell만 허용된 호스트가 연결을 끊은 후에는 shell을 다시 열어야 변경된 권한이 반영됩니다.

| 작업 | 결과 |
| --- | --- |
| **root 승격 허용**을 켜고 확인 대화상자에서 승인 | shell 접속과 root 승격을 모두 허용합니다. |
| **root 승격 허용**을 끔 | shell 허용 상태는 유지됩니다. |
| **ADB shell 연결 허용**을 끔 | root 허용도 함께 해제됩니다. |

기본 설정에서는 출발지 Tailscale IP로 허용 여부를 판정합니다. Android에 등록된 ADB 키도 함께 요구하려면 리스너를 중지한 뒤 **설정 → Android에서 승인한 ADB 키도 요구**를 켜세요.

코드나 QR 코드로 페어링하려면 **진단 → 개발자 옵션 열기**에서 **무선 디버깅**을 선택합니다. 개발자 옵션이 보이지 않으면 **기기 정보 열기**에서 빌드 번호를 7회 탭하세요. 기본 연결과 권한은 Android가 별도로 관리합니다.

## Android 무선 디버깅

배터리 소모를 줄이기 위해 기본적으로 Tail ADB가 대기를 시작하거나 재개할 때 Android 무선 디버깅을 한 번만 끕니다. **기본 Wi-Fi 경유 ADB 연결은 끊어집니다.** 함께 사용하려면 대기를 시작하기 전에 **설정**에서 자동 비활성화를 끄세요. 동작 중에 이 설정을 바꾸면 리스너가 재시작됩니다. 이전 버전에서 업데이트했다면 기존 리스너를 한 번 중지했다가 다시 시작하세요.

**연결 → 무선 디버깅**에서 상태를 확인하고 켜거나 끌 수 있습니다. 수동으로 켠 상태는 같은 대기 세션 동안 유지되며, 자동 비활성화가 켜져 있으면 Tailscale 재연결로 대기가 복구되거나 Tail ADB가 재시작될 때 다시 꺼집니다. 중지나 연결 해제로 인해 자동으로 다시 켜지지는 않습니다.

Tail ADB에 연결되어 있고 **root 승격이 허용된 PC**에서는 Python 3.10 이상과 함께 제공되는 `tailadb_watch.py`로 아래 명령을 실행할 수 있습니다. 접속 주소는 앱에 표시된 값으로 바꾸세요.

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555 --wireless-adb-status
python3 tailadb_watch.py --device 100.64.0.10:5555 --enable-wireless-adb
python3 tailadb_watch.py --device 100.64.0.10:5555 --disable-wireless-adb
```

자동 복구용 전용 ADB 서버를 사용 중이라면 `--server-port <표시된 포트>`를 추가합니다. 명령은 인증된 ADB 연결을 통해 실행되며 현재 `adb_wifi_enabled` 값과 확인 가능한 경우 Android TLS 포트를 출력합니다. 활성화 시 기기에서 Wi-Fi 네트워크 허용이 필요할 수 있습니다.

## 호환성 확인 및 진단

시작 시 사용 중인 Mainline ADB 또는 기기 기본 ADB 데몬(`adbd`)과 인증 라이브러리(`libadbd_auth.so`)의 조합을 검사합니다. **진단 → 진단 실행**에서는 리스너를 재시작하지 않고 두 파일의 SHA-256, root 권한, 선택한 Tailscale 연결, 리스너 상태와 실패 원인을 확인할 수 있습니다.

### 정상 시작 조건

두 파일의 SHA-256과 기기 API 레벨이 등록 조건과 일치하면 해당 고정 프로필을 우선 사용합니다. 검증된 예로는 Android 16의 [arrows We2 Plus M08](compatibility/arrows-m08.md)(`W1VH36H.80-34-2-2-1-12-4`)과 Android 17 SM-S948Q의 Mainline ADB `373041180`, `373041560`이 있습니다.

조합이 미등록이거나 API 레벨이 프로필과 다르면 API 30 이상(API 38+ 포함)에서 공통으로 다음 두 검사를 수행합니다.

1. **ELF64 동적 인증 ABI 감사** — 두 파일이 기기에 맞는 ELF64 바이너리이며 `adbd`가 `libadbd_auth.so`와 `libc.so`에 의존하는지 확인합니다. 또한 필수 6개 함수를 임포트하고 있으며, 임포트하는 모든 `adbd_auth_*` 함수가 `libtailadb_policy.so`가 가로채는 16개 함수에 포함되어야 합니다.
2. **격리 환경에서의 버전 확인** — 동적 감사를 통과한 경우에만 소켓 생성이 차단된 UID/GID 2000 프로세스에서 `adbd --version`을 실행합니다. 1.5초 이내에 버전을 확인하면 정상 시작을 허용하며 진단 결과는 `ABI_AUDITED`가 됩니다. 화면에는 감사·버전 확인 통과 메시지와 `API 38 / Mainline ABI audited` 같은 프로필 이름이 표시됩니다.

**ELF 감사와 버전 확인만으로는 함수 인자 타입이나 실기기 연결까지 보장할 수 없습니다.** Android 18 Beta 1까지의 대응은 공식 ARM64 이미지 분석에 기반합니다. 리스너 시작 시 프로세스 격리와 인증을 별도로 검증합니다.

### 최신 ADB의 프레임워크 알림

Android 17.2, Canary, Android 18 Beta 1 등의 `libadbd_auth.so`는 `adbd_auth_send_message`를 내보냅니다. `libtailadb_policy.so`는 이 함수의 global 및 weak 참조 모두에 개입하여, 호출 프로세스·인증 컨텍스트·데이터 포인터와 길이의 정합성을 확인한 뒤 프레임워크 대상 단방향 알림을 폐기합니다. 이를 통해 Tail ADB 고유 인증 컨텍스트가 실제 `libadbd_auth.so`로 전달되는 것을 방지합니다. [호환성 및 실기기 검증 범위(일본어)](compatibility/android17.md)

### 경고를 무시하고 시작

호환성 오류로 중지되었거나 진단에서 미검증 조합 경고가 나온 경우 **연결 → 경고를 무시하고 시작**을 시도할 수 있습니다. **인증 오류나 ADB 데몬의 비정상 종료가 발생할 수 있습니다.** 확인 대화상자에서 **위험을 이해하고 시작**을 선택한 경우에만 실행되며, 파일을 읽을 수 없는 경우(`READ_FAILED`)에는 사용할 수 없습니다.

Tailscale 전용 바인딩, UID 2000 shell 격리, 허용 호스트 제한은 그대로 유지됩니다. 승인은 현재 세션에만 적용되며(호스트 권한 변경으로 인한 리스너 재시작 포함), 중지·정상 시작·앱 프로세스 종료 시 해제되고 부팅 자동 시작에는 유지되지 않습니다.

## 자동 시작 및 연결 복구

**설정 → 자동 시작**은 기본값이 켜짐이며 저장된 꺼짐 설정은 유지됩니다. 부팅 횟수가 변경되면 부팅 완료 후 저장된 설정과 권한으로 한 번만 시작을 시도합니다. 같은 부팅 세션에서 수동 중지했거나 강제 중지를 해제한 경우에는 자동으로 시작하지 않습니다. root를 사용할 수 없으면 오류를 표시하고 중지하며 백그라운드에서 반복 요청하지 않습니다.

- **연결 → 선택한 사용자의 Tailscale 연결 확인**으로 다른 사용자만 연결된 상태, 미연결, 확인 실패를 구분할 수 있으며 설정이나 권한은 바뀌지 않습니다.
- 허용된 PC에서 총 8개 세션까지 동시에 연결할 수 있습니다. 상한에 도달하면 빈 슬롯이 생길 때까지 대기하며, 기기 자신의 Tailscale IP에서의 연결은 거부합니다.
- 연결 또는 미연결 상태가 안정되면 정기적인 VPN·상태 확인(`dumpsys`) 주기를 최대 5분까지 단계적으로 늘려 배터리를 절약합니다. 네트워크 변화가 감지되면 VPN 확인을 앞당기며, 같은 Tailscale 연결이 유효한 동안은 회선이 바뀌어도 리스너를 유지합니다.
- 선택한 사용자의 VPN을 확인할 수 없게 되면 리스너를 닫고 간격을 두고 재시도하며, 연결이 다시 확인되면 리스너를 재생성합니다. 통신 끊김 중 실행하던 명령의 지속은 보장되지 않습니다.

### PC 측 자동 복구(선택 사항)

TCP는 연결되는데 ADB가 응답하지 않는 경우 PC에서 `tailadb_watch.py`를 사용할 수 있습니다. Python 3.10 이상과 최신 Android Platform Tools가 필요합니다.

1. 릴리스에 첨부된 `tailadb_watch.py`(또는 소스의 `tools/tailadb_watch.py`)를 PC에 저장합니다.
2. 일반 ADB 서버에서 해당 기기의 연결을 해제합니다.
3. **연결 → PC 측 복구 명령 복사**로 복사한 명령을 스크립트를 저장한 디렉터리에서 실행합니다.

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555
```

스크립트는 전용 로컬 ADB 서버를 시작하고 사용할 `adb -P <port> -s <device>` 접두어를 표시합니다. 기기 상태와 ADB 응답을 대조하여 재연결로도 복구되지 않으면 전용 서버만 재시작합니다. 재시작 후에는 새로 표시된 포트를 사용하세요. 일반 ADB 서버는 중지하지 않으며 Ctrl+C로 종료합니다.

상태 확인용 TCP 포트는 ADB 포트의 다음 번호입니다(`65535`인 경우 `65534`). Tailscale을 통해 shell이 허용된 호스트만 읽을 수 있으며, 이 포트를 열 수 없더라도 ADB는 사용할 수 있지만 PC 복구 명령은 비활성화됩니다.

## 지원 언어 및 테마

Tail ADB는 총 10개 언어를 지원합니다. **앱 내 언어 선택기**(**설정 → 앱 언어**)와 Android 13 이상 **OS 앱 언어 설정**(`android:localeConfig`) 양쪽에서 시스템 언어를 따르거나 Tail ADB 전용 언어를 선택할 수 있습니다.

- 日本語 (`ja`)
- English (`en`)
- 한국어 (`ko`)
- 简体中文 (`zh-CN`)
- 繁體中文 (`zh-TW`)
- Русский (`ru`)
- Português (Brasil) (`pt-BR`)
- Bahasa Indonesia (`id`)
- Türkçe (`tr`)
- Español (`es`)

Material 3 화면에서 **설정 → Material You**를 켜면 배경화면에 맞춘 색상(Dynamic Color)을 사용합니다. 끄거나 미지원 기기에서는 기본 블루 테마를 사용합니다.

## 라이선스 및 개발 자료

Tail ADB는 [MIT License](../LICENSE)로 공개되어 있습니다. Tailscale의 공식 앱이 아닙니다.

**설정 → 라이선스**에서 앱과 오픈 소스 라이브러리를 목록으로 확인하고 이름·라이선스·ID로 검색해 라이선스 본문 및 고지 내용을 복사할 수 있습니다. 의존 라이브러리 정보는 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)에도 수록되어 있습니다.

릴리스 APK는 R8 최적화와 리소스 축소를 적용하고 네이티브 라이브러리를 `arm64-v8a`, 언어 리소스를 지원하는 10개 언어(`en`, `ja`, `ko`, `zh-rCN`, `zh-rTW`, `ru`, `pt-rBR`, `in`, `tr`, `es`)로 한정해 용량을 줄였습니다.

[개발자 가이드(일본어)](development.md) · [빌드 환경](build-environment.md) · [소스 스타일(일본어)](source-style.md)

## 개발 후원하기

이 프로젝트가 도움이 되었다면 [GitHub Sponsors](https://github.com/sponsors/ryuya0124)를 통해 개발을 후원해 주세요.

[![개발 후원하기](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
