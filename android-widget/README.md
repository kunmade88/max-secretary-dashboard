# 맥스 비서실 안드로이드 위젯 (`com.kunmade.maxsecretary`)

v1.2.0 — 귀여운 하늘색 캐릭터(`ㅁ` 모티브)가 말풍선으로 일정을 알려 주고, 진행 중 택배를 전용 줄로 항상 보여 주는 위젯 + 앱.

- 홈 화면 위젯(기본 4×3, 크기 조절 가능):
  - 상단: `맥스 비서실` · 날씨 한 줄(`4° 흐림 · 미세 보통`) · `↻` 새로고침
  - 캐릭터 + 말풍선: 시간대/상황에 따라 표정이 바뀌는 벡터 캐릭터 4종(낮/저녁 공부/밤 졸림/마감·긴급) + 말풍선 텍스트
    (`"오늘 22:00 경제공부 있어요!"`, `"내일 전사휴무예요 🎉"`, `"오늘은 여유로워요 ☕"` 등)
  - 기한 있는 일정만 최대 3줄: `calendar.today` · `calendar.upcoming`(D-0~D-3) · 입금 기한(`settlement`의 `due`)이 있는 미입금 항목 ·
    날짜가 있는 `urgent`/`watches`. 부동산 시세·정산 요약 줄은 제거됨
  - **진행 중 택배 전용 줄(고정 슬롯)**: `parcels` 중 `state == "active"`가 1건 이상이면 일정 줄 수와 무관하게 항상 표시
    (`📦 Temu ~01/10 도착 예정`, 2건 이상이면 `외 N건`). 진행 중 택배가 없을 때만 `GONE`으로 공간을 회수
  - Year Progress: 라운드 그라데이션 프로그레스 바 + `2026년 99.6%` (윤년 자동 반영)
  - 최종 갱신 시각
  - 라이트 `#EBF4FF` / 다크(`values-night`) `#1D2636` 하늘색 틴트 + 포인트 `#4F8DF7`
- 앱 메인 화면: 같은 캐릭터를 커스텀 뷰(`MaxCharacterView`)로 그려 숨 쉬는 듯한 통통 스케일 애니메이션·눈 깜빡임·긴급일 때 좌우로 흔들림·밤에 `z z` 둥둥 애니메이션을 적용,
  말풍선으로 오늘 일정·기한·진행 중 택배·Year Progress를 말하고, 기한 있는 일정 목록과 `📦 진행 중 택배` 칩, Year Progress 바, 날씨를 보여 줌
- 위젯 본문/말풍선 탭 → `https://kunmade88.github.io/max-secretary-dashboard/`
- 1시간마다 WorkManager 백그라운드 동기화(네트워크 연결 시): `data.json`을 HTTPS GET, 없거나 깨졌거나 3시간 넘게 낡았으면 `index.html` 인라인 `const DATA` JSON을 폴백·최신 비교 → `SharedPreferences` 캐시
- 로컬 알람(기본 08:30, 앱에서 ON/OFF·시간 변경): 오늘 일정(D-0)·내일 일정(D-1)·기한 있는 미입금·긴급(high) 항목이 있으면 하루 한 번 `NotificationChannel` 알림
- 토큰·API 키 없음, `allowBackup=false`, 공개 GitHub Pages URL만 읽음

## 버전

- `versionCode 3` / `versionName 1.2.0` (v1.1.0·v1.0.0 위에 그대로 덮어쓰기 업데이트 가능 — 같은 패키지 `com.kunmade.maxsecretary`, 같은 debug keystore 서명)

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
