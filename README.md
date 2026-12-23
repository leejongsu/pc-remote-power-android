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
        │   ├── WakeLog.kt               # 실행 이력 모델 (켜기·원격 종료·종료 취소)
        │   ├── DeviceStore.kt           # SharedPreferences JSON 저장소
        │   ├── WolSender.kt             # 102바이트 매직 패킷 생성·UDP 전송
        │   ├── PowerAgentClient.kt      # (v2) 에이전트 /status·/shutdown·/cancel-shutdown·/reboot 클라이언트
        │   ├── UpdateChecker.kt         # (v2) GitHub Releases 확인·APK 다운로드
        │   ├── WakeScheduler.kt         # AlarmManager 예약 + WorkManager 보조 동기화
        │   ├── WakeAlarmReceiver.kt     # 예약 시각 수신 → WOL 전송 → 다음 예약
        │   ├── BootReceiver.kt          # 부팅/업데이트 후 예약 재등록
        │   ├── TimeChangeReceiver.kt    # 시각/시간대 변경 시 재계산
        │   └── AlarmSyncWorker.kt       # 12시간 주기 동기화 Worker
        ├── res/
        │   ├── layout/                  # activity_main, activity_guide, item_device, item_log, dialog_device_edit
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
- **PC가 안 켜짐**: BIOS WOL, Windows 랜카드 Magic Packet 설정, 빠른 시작 끄기, ipTIME 포트포워드(UDP 9), 고정 IP를 가이드 순서대로 점검하세요.
- **예약이 몇 분 늦게 실행됨**: 첫 화면의 "정확한 알람 권한 허용"과 "배터리 최적화 예외 설정"을 허용하세요.
