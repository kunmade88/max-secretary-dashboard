# 맥스 비서실 안드로이드 위젯 (`com.kunmade.maxsecretary`)

- 홈 화면 4×2 위젯(크기 조절 가능): 헤더(`🏠 맥스 비서실` · 서울 날씨 · `↻`) / 오늘 일정 + D-day 2줄 / 부동산(109동 미입금·시세) / 택배 / 최종 갱신 시각
- 위젯 본문 탭 → `https://kunmade88.github.io/max-secretary-dashboard/`
- 1시간마다 WorkManager 백그라운드 동기화(네트워크 연결 시): `data.json`을 HTTPS GET, 실패하면 `index.html` 인라인 `const DATA` JSON 폴백 파싱 → `SharedPreferences` 캐시
- 로컬 알람(기본 08:30, 앱에서 ON/OFF·시간 변경): 오늘 일정(D-0)·내일 일정(D-1)·기한 있는 미입금·긴급(high) 항목이 있으면 하루 한 번 `NotificationChannel` 알림
- 토큰·API 키 없음, `allowBackup=false`, 공개 GitHub Pages URL만 읽음

## 빌드

GitHub Actions `.github/workflows/build-widget-apk.yml`가 `android-widget/**` 변경 시 APK를 빌드해
Release `widget-latest`의 `max-secretary-widget.apk`와 아티팩트로 올립니다.

로컬 빌드: JDK 17 + Android SDK(platform 35, build-tools 35.0.0)에서

```
gradle assembleDebug
```
