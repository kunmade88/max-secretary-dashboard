# 맥스 비서실 안드로이드 위젯 (`com.kunmade.maxsecretary`)

v1.4.0 — 위젯을 **큰 글자 중심**으로 정리했습니다(제목 14sp · 우선순위 15sp · 일정 13.5sp · 택배 13sp, 행 패딩 8dp, 루트 패딩 12~14dp). 캐릭터+말풍선과 Year Progress 블록은 위젯에서 숨겨(`gone`) 글자 공간을 확보했고, 초과 우선순위는 **`+N건 더 보기`**로 접습니다. 상태 색 3종(정상 `#2FA37A` · 주의 `#E39A2B` · 긴급 `#E0453B`)과 **기한(due) 맞춤 알람(D-1 저녁 19:00 · 당일 아침)**은 v1.3.0 그대로 유지합니다.

- 홈 화면 위젯(기본 4×3, 크기 조절 가능):
  - 상단: `맥스 비서실` · 날씨 한 줄(`3° 흐림 · 미세 보통`) · `↻` 새로고침
  - (v1.4) 캐릭터+말풍선 블록은 위젯 레이아웃에서 `visibility="gone"`으로 숨김 — 앱 메인 화면에는 한 줄 말풍선(`"오늘 22:00 경제공부 있어요!"`, `"택배 오고 있어요!"`, `"오늘은 여유로워요 ☕"`)으로 계속 표시
  - **우선순위 2줄 + `+N건 더 보기` 접기** (웹 오늘 브리핑과 같은 기준):
    1) **긴급·확인 필요**(`urgent`, 높은 단계부터) → 빨강 행 · `긴급`(solid)/`확인`(soft) 배지
    2) **마감 임박**(`settlement` 미입금 `due` · `projects` `due` · `deadlines[]` `due`, D-0~D-3 및 기한 지남) → 주황 행 · `D-0`/`D-1`/`D-3`/`기한 지남` 배지
    - 큰 행은 **최대 2건**(15sp), 나머지는 오른쪽 **`+N건 더 보기`** 로 접기 (홈 화면에서 1초 안에 읽히도록)
    - 급한 항목이 없으면 초록 행 `지금 급한 건 없어요` · `정상`
  - **오늘 일정 1줄**(초록): `calendar.today` 중 아직 끝나지 않은 일정(시간순, 여러 건이면 `외 N건`), 없으면 다음 예정 1줄(`🗓 다음 내일 섣달 그믐날`) 또는 `🗓 오늘 남은 일정 없어요`
  - **진행 중 택배 전용 줄(고정 슬롯)**: `parcels` 중 `state == "active"`가 1건 이상이면 항상 표시
    (`📦 Temu ~01/10 도착 예정`, 2건 이상이면 `외 N건`). 진행 중 택배가 없을 때만 `GONE`으로 공간을 회수
  - (v1.4) Year Progress 블록도 위젯에서는 `visibility="gone"`으로 숨김 (앱 메인 화면에는 유지)
  - 최종 갱신 시각
  - 라이트 `#EBF4FF` / 다크(`values-night`) `#1D2636` 하늘색 틴트 + 포인트 `#4F8DF7`
- 앱 메인 화면: 같은 캐릭터를 커스텀 뷰(`MaxCharacterView`)로 그려 숨 쉬는 듯한 통통 스케일 애니메이션·눈 깜빡임·긴급일 때 좌우로 흔들림·밤에 `z z` 둥둥 애니메이션을 적용,
  말풍선 메인 문구는 상태 색으로 칠하고, `☀️ 오늘 브리핑` 카드에 상위 2건(상태 색 배지) + `＋N건 더 있어요` + 오늘 일정 줄을 보여 줌, `📦 진행 중 택배` 칩, Year Progress 바, 날씨를 보여 줌
- 위젯 본문/말풍선 탭 → `https://kunmade88.github.io/max-secretary-dashboard/`
- 1시간마다 WorkManager 백그라운드 동기화(네트워크 연결 시): `data.json`을 HTTPS GET, 없거나 깨졌거나 3시간 넘게 낡았으면 `index.html` 인라인 `const DATA` JSON을 폴백·최신 비교 → `SharedPreferences` 캐시
- 로컬 알람(기본 08:30, 앱에서 ON/OFF·시간 변경): 오늘 남은 일정(D-0)·내일 일정(D-1)·긴급(high) 항목이 있으면 하루 한 번 `NotificationChannel`(`secretary_digest`) 알림
  - **v1.3 기한 맞춤 알람**(별도 토글, 기본 ON · 채널 `secretary_due`): `data.json`에 `due`가 있는 항목(`settlement` 미입금, `projects`, 향후 `deadlines`)마다
    - **D-1 저녁 19:00 KST** 사전 알림 1회 (`내일 마감 · …`)
    - **당일 아침** 알람 시각(기본 08:30 KST, 설정된 아침 알람 시각) 알림 1회 (`오늘 마감 · …`)
    - 더 늘리지 않으며, `SharedPreferences`에 발송 키 `itemId:phase:dueDate`를 저장해 중복 발송을 막음(7일 지난 키는 정리)
    - 앱 실행·매 동기화·토글/시간 변경 때 `WorkManager` OneTimeWork(`DueWorker`)로 다음 트리거를 재예약하고, 동기화 시점에도 열린 창(저녁: D-1 19:00~D 00:00, 아침: D 알람 시각~D+1 00:00)을 평가해 놓친 알림을 보충
- 토큰·API 키 없음, `allowBackup=false`, 공개 GitHub Pages URL만 읽음

## 상태 색 토큰

| 의미 | 토큰 (라이트·다크 공통) | 라이트 틴트/테두리/글자 | 다크 틴트/테두리/글자 |
|---|---|---|---|
| 정상 ok | `st_ok #2FA37A` | `#E9F7F1` / `#BFE6D6` / `#1F7D5C` | `#12362B` / `#235A47` / `#5FD9AD` |
| 주의 warn | `st_warn #E39A2B` | `#FFF4E2` / `#F3D7AC` / `#A9711A` | `#3A2C14` / `#6E5326` / `#F2B14B` |
| 긴급 urgent | `st_urgent #E0453B` | `#FEEBE9` / `#F7C9C3` / `#C7342B` | `#3D1F1D` / `#7A3A35` / `#FF8A80` |

토큰 3색은 웹 대시보드 `--st-ok`·`--st-warn`·`--st-urgent`와 동일하며, 다크 모드에서는 틴트 표면과 글자 색만 밝게 바꿔 대비(≥4.5:1)를 지킵니다. 긴급 배지(`긴급`)는 `st_urgent` 바탕에 흰 글자입니다.

## 버전

- `versionCode 5` / `versionName 1.4.0` (v1.3.0·v1.2.0·v1.1.0·v1.0.0 위에 그대로 덮어쓰기 업데이트 가능 — 같은 패키지 `com.kunmade.maxsecretary`, 같은 debug keystore 서명 SHA-256 `c5222ac8fa88d56cabe9389a616c3084aaa4d4a999824829443827e89ae3f76d`)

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
