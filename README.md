# PC 원격 전원 (안드로이드 앱)

폰(갤럭시 S24 울트라 등)에 `.apk`로 직접 설치해 쓰는 **Wake-on-LAN(WOL) 원격 전원 앱**입니다.
피클 미니앱 없이 폰에서 단독으로 실행되며, 같은 기능을 안드로이드 네이티브(Kotlin + Material 3, View/XML)로 구현했습니다.

- 패키지명: `kr.jongsu.pcremotepower`
- 앱 이름: **PC 원격 전원**
- 최소 지원: Android 8.0 (API 26) / 대상: Android 15 (API 35)

## 기능

1. **PC 프로필 관리** — 추가·수정·삭제, `SharedPreferences`에 JSON으로 저장
   - 기본 프리셋 2개: `집 데스크톱 (유선 LAN · WOL)`, `회사 노트북 (유선 젠더 · WOL)`
   - 입력 항목: PC 이름, 호스트(ipTIME DDNS 예 `myhome.iptime.org` 또는 IP `192.168.0.255`), MAC 주소(`AA:BB:CC:DD:EE:FF` 형식 검증), UDP 포트(기본 `9`)
2. **지금 전원 켜기** — 백그라운드 스레드에서 102바이트 WOL 매직 패킷(`0xFF` × 6 + MAC 16회 반복)을 UDP로 전송. 성공/실패, 대상 IP:포트, 시각을 화면과 최근 실행 기록(최대 20건)에 표시
3. **요일·시각 예약 켜기** — PC별 예약 스위치, 시각(`TimePickerDialog`), 요일(월~일) 선택. `AlarmManager`로 예약 시각에 백그라운드 WOL 전송
   - 부팅 후 재등록: `BootReceiver` (`BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`)
   - 시각/시간대 변경 시 재계산: `TimeChangeReceiver`
   - 12시간마다 예약 재동기화 보조 작업: `AlarmSyncWorker` (WorkManager)
   - Android 12+에서 정확한 알람 권한이 있으면 `setExactAndAllowWhileIdle`, 없으면 `setAndAllowWhileIdle`로 자동 대체
   - 첫 화면에서 "정확한 알람 권한"과 "배터리 최적화 예외" 상태를 보여주고 설정 화면으로 이동하는 버튼 제공
4. **설정 가이드** — BIOS Wake on LAN, Windows 랜카드 Magic Packet·빠른 시작 끄기, ipTIME DDNS·고정 IP·UDP 9 포트포워드, `netplwiz` 자동 로그인·`shell:startup` 등록, 휴대폰 배터리 설정 요약

## v2.1.0 변경 사항 (2026-12-24)

꺼진 지 몇 분이 지나면 ipTIME `N104Q` 의 ARP 캐시가 만료돼 `UDP 9 → 192.168.0.61` 직송이 더 이상 PC를 깨우지 못하던 문제를 해결하고, **실제로 켜졌는지 확인하기 전에는 `성공`이라고 쓰지 않도록** 실행 기록을 고쳤습니다. 같은 고정 서명 키(`app/keystore/pc-power-debug.p12`)로 서명하므로 앱 안 `🔄 업데이트 확인`으로 덮어 설치하면 됩니다(`versionCode 4`, `versionName 2.1.0`).

### 1. ipTIME 원격 WOL (공유기 내장 WOL 기능) — 새 켜기 방식

- PC 설정(다이얼로그)의 **전원 켜기 방식**에서 `ipTIME 원격 WOL (추천)` / `직접 UDP 9 (기본)` 중 고릅니다. 기존 저장분은 `직접 UDP 9` 그대로 동작합니다.
- `ipTIME 원격 WOL` 을 고르면 입력하는 값: **ipTIME 주소**(외부 IP 또는 DDNS, 비우면 기존 호스트 사용) · **ipTIME 원격 관리 포트**(기본 `8888`) · **ipTIME 관리자 아이디** · **ipTIME 관리자 비밀번호**(마스킹). 값은 폰의 앱 내부 저장소(SharedPreferences)에만 보관하며 저장소에 비밀번호를 하드코딩하지 않습니다.
- `IpTimeWolClient` 가 공유기 관리 화면의 구형 CGI(`/sess-bin/...`)를 그대로 호출합니다.
  1. `GET /sess-bin/login_session.cgi` → `efm_session_id` 세션 쿠키
  2. `POST /sess-bin/login_handler.cgi` (`init_status=1&captcha_on=..&captcha_file=&username=..&passwd=..&default_passwd=..&captcha_code=`) → 응답의 `setCookie('...')`/`Set-Cookie` 에서 세션 쿠키 획득, WOL 목록 페이지로 로그인 확인
  3. `POST /sess-bin/timepro.cgi` (`tmenu=iframe&smenu=expertconfwollist&nomore=0&wakeupchk=<MAC>&act=wake`) — 목록 페이지가 아니면 구형 경로(`/sess-bin/timepro.cgi?tmenu=expertconf&smenu=wol&act=wake&nom=1&wakeupchk=..`, `/cgi-bin/timepro.cgi?tmenu=expertconf&smenu=remotepc&act=wake...`)도 차례로 시도
  4. Chrome 의 `Sec-Fetch-*`/`Upgrade-Insecure-Requests` 헤더가 구형 펌웨어에서 `400 Bad Request` 를 만드는 문제를 피하려 `HttpURLConnection` 에 최소 헤더(`User-Agent: Mozilla/5.0`, `Referer`, `Cookie`)만 싣습니다.
- **보안문자(Captcha) 로그인**: 구형 ipTIME 은 `captcha_on=1` 보안문자 로그인이 기본일 수 있습니다. 먼저 아이디/비밀번호만으로 한 번 시도해 보고, 공유기가 보안문자를 요구하면 `🖼 보안문자 입력` 창(공유기 `/sess-bin/captcha.cgi` 의 GIF 를 그대로 표시)이 열립니다. 입력한 보안문자로 로그인해 켜고 받은 세션 쿠키를 저장해 두어 다음부터는 바로 켭니다. 공유기에서 보안문자를 끄면(`고급 설정 → 시스템 관리 → 관리자 설정 → 로그인시 문자열 입력(Captcha Code)` 해제) 보안문자 없이 동작합니다.
- 로그인 정보가 비어 있으면 기존 호스트·포트로 `UDP 9` 대체 전송을 합니다.
- **`지금 전원 켜기` 와 예약(예: 08:40) 켜기 모두 같은 `WakeDispatcher`** 를 거쳐 ipTIME 원격 WOL 을 씁니다.

### 2. 정직한 상태와 실행 기록 — `성공` → `전송됨` → `켜짐 완료` / `미확인`

- WOL 신호를 보낸 직후의 기록은 **`전송됨`**(주황)입니다. (`ipTIME WOL 신호를 보냈습니다. 실제 부팅 확인 중...` / `UDP 매직 패킷을 보냈습니다. 실제 부팅 확인 중...`)
- 이어서 PC 에이전트 `GET /status` 를 **10초마다 최대 120초** 폴링합니다.
  - 응답이 오면(`On`) 카드 배지를 초록 `켜짐`으로 바꾸고 기록을 **`켜짐 완료`**(초록, 예: `PC가 켜졌습니다 (34초 · DESKTOP-0012K0R)`)로 갱신합니다.
  - 응답이 없으면 기록을 **`미확인`**(빨강, `미확인 (꺼짐 또는 응답 없음) · 120초 안에 PC 에이전트 응답이 없었습니다.`)으로 바꿉니다.
  - 수동 켜기는 화면(`MainActivity`)이, 예약 켜기는 `WakeVerifyWorker`(WorkManager)가 같은 규칙으로 확인합니다. 에이전트 토큰이 없으면 확인할 수 없으므로 `전송됨` 상태로 남습니다.
- 원격 종료·종료 취소처럼 에이전트가 응답한 동작은 기존처럼 `성공` 으로 남습니다.

### 3. v2.0.1 기능 유지

상태 색 원(초록 `#16A34A` / 빨강 `#DC2626` / 주황 `#D97706` / 회색 `#94A3B8`)과 카드 왼쪽 점 동기화, PC 에이전트(`TCP 47890` + 토큰) 실시간 상태·10초 유예 원격 종료, 앱 내 `🔄 업데이트 확인`(GitHub Releases `latest`), `usesCleartextTraffic=true`, 고정 서명 키를 그대로 유지합니다.

### ipTIME 공유기 준비(한 번만)

1. ipTIME `N104Q` 관리 화면 → `고급 설정 → 특수 기능 → WOL 기능` 에 PC 의 MAC 주소(예: `98-83-89-7F-9F-DF`)가 등록되어 있어야 합니다.
2. `고급 설정 → 보안 기능 → 공유기 접속 관리` → **`원격 관리 포트 사용`** 체크 + 포트 `8888` → 적용.
3. 밖(5G)에서 `http://<외부 IP 또는 DDNS>:8888` 로 공유기 로그인 화면이 열리는지 확인합니다.
4. 폰 앱에서 PC 카드 → **설정** → 전원 켜기 방식 `ipTIME 원격 WOL (추천)` 선택 → ipTIME 주소(예: `220.86.10.49`), 포트 `8888`, 관리자 아이디·비밀번호 입력 → 저장 → `지금 전원 켜기`.

## v2.0.1 변경 사항 (2026-12-23)

실시간 상태 표시를 한눈에 알아보도록 색을 직관적으로 바꿨습니다. 기능과 저장된 설정은 v2.0.0과 똑같고, 같은 고정 서명 키(`app/keystore/pc-power-debug.p12`)로 빌드되므로 앱 안 `[🔄 업데이트 확인]`으로 덮어 설치하면 됩니다(versionCode 3).

- **켜짐(`on`)** — 상태 배지: 초록 원(`#16A34A`) + 초록 글씨 `켜짐 (가동 … · 호스트명)`
- **꺼짐/미연결(`off`)** — 상태 배지: 빨간 원(`#DC2626`) + 빨간 글씨 `꺼짐 (또는 미연결)` (기존 ⚪ 회색 이모지 대신 색 원 도형 사용)
- **확인 중(`checking`)** — 주황/앰버 원(`#D97706`) + `확인 중…`
- **에이전트 미설정(`unconfigured`)** — 기존처럼 조용한 회색(`#94A3B8`) + 설정 안내 유지
- **카드 왼쪽 작은 점(`tvDeviceDot`)** — 예전에는 호스트·MAC 입력 여부만 보고 항상 초록이었는데, 이제 실시간 상태와 같은 색으로 동기화됩니다(켜짐 초록 · 꺼짐 빨강 · 확인 중 주황 · 미설정 회색). 다크 모드에서는 같은 색 계열을 밝게 한 값(`#4ADE80` · `#F87171` · `#FBBF24` · `#94A3B8`)을 씁니다.

## v2.0.0 추가 기능 (2026-12-23)

기존 WOL 켜기·예약·설정값은 그대로 유지하면서 아래를 더했습니다. 기존 JSON에 없던 `agentPort`/`token`은 기본값(`47890`, 빈 토큰)으로 읽습니다.

1. **실시간 켜짐/꺼짐 상태** — 앱을 열거나 `🔄 새로고침`을 누르면 각 PC의 `GET http://<host>:<agentPort>/status`(타임아웃 3초)를 호출해 카드에 상태 배지(초록 원 `켜짐 (가동 3시간 12분 · 호스트명)` / 빨간 원 `꺼짐 (또는 미연결)` / 주황 `확인 중…` — 색 구분은 v2.0.1에서 개선)를 표시합니다. 에이전트 포트·토큰이 비어 있으면 예전처럼 WOL 켜기만 동작합니다.
2. **안전한 원격 끄기** — 상태가 `켜짐`일 때 `전원 끄기 (10초 뒤 종료)` 버튼이 활성화됩니다. 확인 팝업("정말 ○○를 끌까요?") → `POST /shutdown {"delay_sec":10}` → 10초 동안 카드에 `종료 취소 (N)` 버튼과 카운트다운이 표시되고, 누르면 `POST /cancel-shutdown`으로 예약을 취소합니다. 결과는 최근 실행 기록에 `원격 종료`/`종료 취소`로 남습니다.
3. **PC 표시 이름·에이전트 설정** — PC 설정에서 표시 이름(예: `사무실 PC`), 에이전트 포트(기본 `47890`), 비밀 토큰(마스킹 + 눈 아이콘 표시)을 입력합니다.
4. **앱 내 업데이트 확인** — 하단 `앱 업데이트` 카드의 `🔄 업데이트 확인`이 GitHub Releases API의 최신 릴리스와 버전을 비교해, 새 버전이 있으면 APK를 내려받아(`cacheDir/update/`) `FileProvider`로 설치 화면을 엽니다. `REQUEST_INSTALL_PACKAGES` 권한이 없으면 설정 화면으로 안내합니다. 실패/비공개 저장소면 브라우저로 릴리스 페이지를 여는 폴백을 제공합니다.
5. **고정 서명 키** — GitHub Actions 러너가 매번 새 임시 디버그 키를 만들어 서명이 바뀌는 문제를 막기 위해 `app/keystore/pc-power-debug.p12`(디버그 전용 PKCS12, 비밀번호 `android`, 별칭 `androiddebugkey`)로 debug 서명을 고정했습니다. 이제 모든 빌드가 같은 서명이라 앞으로 앱 내 업데이트가 덮어쓸 수 있습니다. (v1.0.0은 러너가 만든 다른 임시 키로 서명되어 있어, v2.0.0은 한 번 기존 앱을 삭제한 뒤 설치해야 합니다.)

### PC 에이전트 (별도 배포)

`documents/pc-power-agent-v2.0.zip` (`pc-power-agent/`) — Python 표준 라이브러리만 쓰는 HTTP 에이전트(`pc_power_agent.py`, 기본 포트 TCP `47890`, 랜덤 32자 토큰, `GET /status`, `POST /shutdown`, `POST /cancel-shutdown`, `POST /reboot`, `Authorization: Bearer` 또는 `X-Power-Token` 인증, 비Windows/`--dry-run`에서는 모의 실행). `install_agent.bat`(방화벽 규칙 + 시작프로그램 등록) / `run_agent.bat` / `README_설치방법.txt` / `test_pc_power_agent.py` 포함.

## 프로젝트 구조

```
pc-remote-power-android/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── .github/workflows/build-apk.yml
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/kr/jongsu/pcremotepower/
        │   ├── MainActivity.kt          # 메인 화면(상태 배지·원격 끄기·업데이트 확인·기록)
        │   ├── GuideActivity.kt         # 설정 가이드 화면
        │   ├── DeviceEditDialog.kt      # PC 추가/수정/삭제 다이얼로그 (표시 이름·에이전트 포트·토큰)
        │   ├── PcDevice.kt              # PC 모델 + 요일/시각/JSON 유틸 + MacUtils
        │   ├── WakeLog.kt               # 실행 이력 모델 (켜기·원격 종료·종료 취소 / 전송됨·켜짐 완료·미확인)
        │   ├── DeviceStore.kt           # SharedPreferences JSON 저장소 (+ipTIME 세션)
        │   ├── WolSender.kt             # 102바이트 매직 패킷 생성·UDP 전송
        │   ├── IpTimeWolClient.kt       # (v2.1) ipTIME 구형 CGI 로그인·보안문자·공유기 내장 WOL 클라이언트
        │   ├── WakeDispatcher.kt        # (v2.1) ipTIME 원격 WOL ↔ UDP 9 선택·세션 저장
        │   ├── WakeVerifyWorker.kt      # (v2.1) 예약 켜기 후 /status 폴링 → 켜짐 완료/미확인
        │   ├── PowerAgentClient.kt      # (v2) 에이전트 /status·/shutdown·/cancel-shutdown·/reboot 클라이언트
        │   ├── UpdateChecker.kt         # (v2) GitHub Releases 확인·APK 다운로드
        │   ├── WakeScheduler.kt         # AlarmManager 예약 + WorkManager 보조 동기화
        │   ├── WakeAlarmReceiver.kt     # 예약 시각 수신 → WOL 전송 → 다음 예약
        │   ├── BootReceiver.kt          # 부팅/업데이트 후 예약 재등록
        │   ├── TimeChangeReceiver.kt    # 시각/시간대 변경 시 재계산
        │   └── AlarmSyncWorker.kt       # 12시간 주기 동기화 Worker
        ├── res/
        │   ├── layout/                  # activity_main, activity_guide, item_device, item_log, dialog_device_edit, dialog_captcha
        │   ├── values/                  # strings, colors, themes
        │   ├── values-night/            # 다크 모드 색상
        │   ├── xml/file_paths.xml       # (v2) FileProvider 캐시 경로 (update/)
        │   ├── drawable/                # 배경 모양, 런처 아이콘 벡터
        │   └── mipmap/ + mipmap-anydpi-v26/  # 적응형 런처 아이콘
    └── keystore/pc-power-debug.p12      # (v2) 고정 디버그 서명 키 (PKCS12, 비밀번호 android)
```

## 빌드 (GitHub Actions)

`.github/workflows/build-apk.yml`이 push 또는 수동 실행(`workflow_dispatch`) 시 자동으로 디버그 APK를 만듭니다.

- JDK 17 (Temurin)
- Gradle 8.10.2 (`gradle/actions/setup-gradle@v4`로 wrapper jar 없이 실행)
- AGP 8.8.2 / Kotlin 2.0.21 / compileSdk 35
- 실행: `gradle assembleDebug --no-daemon`
- 결과물: `app/build/outputs/apk/debug/app-debug.apk` → 아티팩트 이름 `pc-remote-power-apk`

로컬에서 빌드하려면 JDK 17과 Android SDK(플랫폼 35)가 설치된 환경에서:

```bash
gradle assembleDebug
```

## 폰에 설치

1. GitHub Actions 실행이 끝나면 `pc-remote-power-apk` 아티팩트 zip을 내려받아 압축을 풉니다.
2. `app-debug.apk`를 폰으로 옮겨 실행하고, "출처를 알 수 없는 앱 설치"를 허용해 설치합니다.
3. 처음 실행하면 기본 프리셋 2개가 들어 있고, 각 PC의 **설정**에서 호스트·MAC 주소를 입력하면 됩니다.

## 권한 안내

| 권한 | 용도 |
| --- | --- |
| `INTERNET` | WOL 매직 패킷(UDP) 전송, DDNS 이름 조회 |
| `ACCESS_NETWORK_STATE` | 전송 전 네트워크 연결 상태 확인 |
| `RECEIVE_BOOT_COMPLETED` | 재부팅 후 예약 알람 재등록 |
| `SCHEDULE_EXACT_ALARM` | Android 12+에서 예약 시각에 정확히 알람 울림 (미허용 시 근사 알람으로 대체) |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 배터리 최적화 예외 요청 다이얼로그 표시 |
| `REQUEST_INSTALL_PACKAGES` | (v2) 앱 내 업데이트로 내려받은 APK 설치 화면 열기 |
| `INTERNET` (에이전트) | (v2) `http://<host>:47890` 의 PC 에이전트 상태 확인·원격 종료 |

앱은 인터넷 서버를 따로 두지 않으며, 입력한 PC 정보는 폰의 앱 내부 저장소에만 보관합니다.

> v2.0.0부터 PC 에이전트(`http://<host>:47890`)와 평문 HTTP로 통신하므로 매니페스트에 `android:usesCleartextTraffic="true"`를 설정했습니다. GitHub API·APK 다운로드는 HTTPS 그대로입니다.

## 문제 해결

- **"지금 전원 켜기"가 실패로 표시됨**: 호스트(DDNS/IP)와 MAC 주소를 확인하고, 같은 Wi-Fi에서 먼저 내부 IP로 테스트해 보세요.
- **PC가 안 켜짐**: BIOS WOL, Windows 랜카드 Magic Packet 설정, 빠른 시작 끄기, ipTIME 포트포워드(UDP 9), 고정 IP를 가이드 순서대로 점검하세요. 꺼진 뒤 몇 분이 지나면 UDP 9 직송이 실패하므로 **ipTIME 원격 WOL** 모드를 쓰세요.
- **ipTIME 로그인이 안 됨**: `ipTIME 보안문자(Captcha) 입력이 필요합니다` 안내가 나오면 보안문자 입력 창에 그림 문자를 넣으세요. `ipTIME 관리자 아이디 또는 비밀번호가 맞지 않습니다` 면 PC 설정의 아이디·비밀번호를 다시 확인하세요. `HTTP 400` 이면 주소·포트(`8888`)를 확인하세요.
- **예약이 몇 분 늦게 실행됨**: 첫 화면의 "정확한 알람 권한 허용"과 "배터리 최적화 예외 설정"을 허용하세요.
