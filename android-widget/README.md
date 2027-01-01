# 맥스 비서실 안드로이드 위젯 (`com.kunmade.maxsecretary`)

v1.5.1 — Year Progress 연도를 KST 기준 현재 연도로 동적 표시(레이아웃의 `2026` 하드코딩 제거, 연도 바뀜 직후 자동 동기화 예약).

v1.5.0 — 위젯을 웹 대시보드의 **☀️ 오늘 브리핑** 카드와 1:1 구성으로 다시 짜고, 화이트 카드 + 은은한 틴트 행 + 알약 배지의 프리미엄 톤(Samsung One UI / iOS Widget 감성)으로 다듬었습니다. v1.4.0에서 빠졌던 **슬림 Year Progress 바**가 푸터 한 줄로 돌아왔고, 덮어쓰기 업데이트 직후(`MY_PACKAGE_REPLACED`) 옛 캐시가 남지 않도록 **즉시 동기화**를 겁니다. 앱의 「오늘 브리핑」 카드에서는 각 줄의 **`×`로 제외**, `제외한 항목 N건 보기`에서 **복구**할 수 있고, 제외한 항목은 위젯·`+N건`·기한 맞춤 알람에서도 빠집니다.

- 홈 화면 위젯(기본 4×3, 크기 조절 가능) — 4줄 슬롯:
  - 헤더: `☀️ 오늘 브리핑`(13.5sp bold) · 날씨 `2° 흐림 · 보통`(11.5sp muted) · 원형 새로고침 `↻`(26dp)
  - 우선순위 1~2행 (웹과 같은 순서·배지, 최대 2건 + 초과분은 작은 `+N건`):
    1. `urgent`(높은 단계부터) → `⚡ 제목` · `긴급`(solid red `#E0453B`) / 확인은 soft 배지
    2. `due`(D-3~기한 지남: `settlement` 미입금 · `projects` · `deadlines[]`) → `🏦 하나은행 대출 실행 예정일` · `D-1`(주황 계열)
    - 급한 항목이 없으면 초록 행 `지금 급한 건 없어요` · `정상`
  - 오늘 일정 1행: `calendar.today` 남은 일정 → `🗓 경제공부` · `22:00`(초록 배지). 오늘 남은 일정이 없으면 다음 예정 1줄(`🗓 다음 내일 섣달 그믐날` · `12/31`) 또는 `🗓 오늘 남은 일정이 없어요`
  - 진행 중 택배 슬림 행: `state == "active"`가 있을 때만 `📦 진행 중 택배 1건 · Temu 주문` · `~01/10`(파랑 `#2563EB` 계열). 0건이면 GONE
  - 슬림 Year Progress 푸터 1줄: 현재 연도(KST, 예: `2027`) + 6dp 둥근 필 바(`#2563EB` / 트랙 `#E8EEF7`) + `99.7%`(10.5sp tabular bold) + 갱신 시각 `19:24`(9.5sp muted)
  - 표면: 라이트 `#FFFFFF` / 다크 `#161B26`, 1dp 테두리 `#E5EAF2` / `#283142`, 24dp 라운드. 행은 12dp 라운드 은은한 틴트, 배지는 999dp 알약.
- 앱 메인 화면 「☀️ 오늘 브리핑 (한눈에)」 카드 (웹 1:1):
  - 모든 브리핑 항목을 아이콘 박스 · 제목/보조줄 · 알약 배지 · **`×` 제외 버튼**과 함께 나열
  - `×` 탭 → `SharedPreferences` `dismissed_brief_keys`에 안정 키 저장(웹과 동일 규칙) → 위젯 즉시 재렌더링(`WidgetRenderer.updateAll`) + 기한 알람 재예약
  - 제외한 항목이 있으면 `제외한 항목 N건 보기 ▾` → 개별 `복구` / `전체 복구`
  - 모든 항목을 제외하면 `보여 줄 브리핑 항목이 없어요` 안내(복구 영역 유지)
  - 앱을 열면(`onCreate`) 조용히 즉시 최신 `data.json`을 다시 받아 옵니다
- 제외 키 규칙(웹 localStorage와 동일):
  - `urgent:<id|title>`
  - `due:<settlement|projects|deadlines>:<id>:<due>`
  - `cal:<date>:<evId|time:title>`
  - `parcel:<id>`
  - 동기화 때 데이터에 더 이상 없는 키는 자동 정리(`liveBriefKeys` ∩ 저장 키)
  - 제외된 due 항목은 `Summary.dueReminders(..., dismissed)`에서 빠져 D-1 저녁·당일 아침 알람 대상에서도 제외
- 캐시·동기화:
  - `AndroidManifest.xml`의 `WidgetProvider` 리시버에 `MY_PACKAGE_REPLACED` 추가 → 덮어쓰기 업데이트 직후 `SyncScheduler.triggerSyncNow`(즉시 OneTimeWork `secretary-now-sync`, KEEP 정책)
  - 위젯 `onUpdate`(런처 갱신·재추가)에서도 즉시 동기화
  - `DashboardRepository.fetch()`: `?t=<nanoTime>&v=<date>` 캐시버스터 + `Cache-Control: no-cache, no-store, must-revalidate` · `Pragma: no-cache` · `Expires: 0` · `conn.useCaches=false`
  - 1시간 주기 WorkManager 동기화는 그대로 유지(네트워크 연결 시)
- 로컬 알람(기본 08:30, 앱에서 ON/OFF·시간 변경): 오늘 남은 일정·내일 일정·긴급(high) 다이제스트 — 제외한 항목은 다이제스트에서도 빠짐
  - 기한 맞춤 알람(별도 토글, 기본 ON · 채널 `secretary_due`): D-1 저녁 19:00 · 당일 아침 알람 시각에 항목당 1회씩. 발송 키 `itemId:phase:dueDate`, 7일 지난 키 정리. 제외한 due 항목은 대상에서 빠짐
- 토큰·API 키 없음, `allowBackup=false`, 공개 GitHub Pages URL만 읽음

## 상태 색 토큰

| 의미 | 토큰 (라이트·다크 공통) | 라이트 배지 | 다크 배지 |
|---|---|---|---|
| 정상 ok | `st_ok #2FA37A` | bg `#E4F5EE` / 글자 `#1F7D5C` | bg `#12362B` / 글자 `#5FD9AD` |
| 주의 warn | `st_warn #E39A2B` | bg `#FCEBD0` / 글자 `#A3610E` | bg `#3A2C14` / 글자 `#F2B14B` |
| 긴급 urgent | `st_urgent #E0453B` | **긴급** solid `#E0453B` + 흰 글자 · 확인 soft `#FCE4E1` / `#C7342B` | soft `#3D1F1D` / `#FF8A80` |
| 파랑(택배·시간) | `pill_blue #2563EB` | bg `#E1ECFF` / 글자 `#2563EB` | bg `#1E3355` / 글자 `#8FB8FF` |

## 버전

- `versionCode 6` / `versionName 1.5.0` (같은 패키지 `com.kunmade.maxsecretary`, 같은 debug keystore 서명 SHA-256 `c5222ac8fa88d56cabe9389a616c3084aaa4d4a999824829443827e89ae3f76d` — v1.0~v1.4 위에 덮어쓰기 업데이트 가능)

## 빌드

GitHub Actions `.github/workflows/build-widget-apk.yml`가 `android-widget/**` 변경 시 APK를 빌드해
Release `widget-latest`의 `max-secretary-widget.apk`와 아티팩트로 올립니다.

로컬 빌드: JDK 17 + Android SDK(platform 35, build-tools 35.0.0)에서

```
gradle assembleDebug
```

## GitHub Actions 자동 빌드 (워크플로 파일 1개 추가 필요)

`android-widget/build-widget-apk.yml` 내용을 저장소의 `.github/workflows/build-widget-apk.yml`로 추가하면(웹 UI에서 파일 생성 가능),
`android-widget/**` 변경 시마다 APK를 빌드해 아티팩트와 Release `widget-latest`(`max-secretary-widget.apk`)에 자동 업로드합니다.
(자동화 토큰에 workflows 권한이 없어 이 파일은 `.github/workflows/`에 직접 푸시하지 못했습니다.)
