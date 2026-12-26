# Android Auto 연동 기록

**상태 (2026-12-25): 여기서 중단.** 시제품은 DHU(PC용 차량 화면 시뮬레이터)에서 동작하지만, **직접 설치한 앱은 실차 Android Auto가 거부한다.** 다시 시작할 때의 첫 작업은 Google Play 경로로 설치하는 것이다.

## 1. 목표와 설계 결정
- BimmerPulse 게이지를 Android Auto 화면, 가능하면 계기판에 표시한다.
- 나중에 Play 스토어에 올릴 수 있으므로 **Android Auto 기능은 쉽게 제거할 수 있어야 한다.** → `sideload` flavor에만 넣고 `play` flavor에는 없다.
- 계기판에 직접 그릴 수 있는 범주는 내비게이션뿐이라, Car App Library 1.7.0의 `NAVIGATION` + `FEATURE_CLUSTER`로 선언하고 `NavigationTemplate`의 Surface에 RPM 게이지를 그린다.

## 2. 진행한 것
| 커밋 | 내용 |
| :--- | :--- |
| `0726145` | 시제품: 센터 화면·계기판에 RPM 게이지, `sideload`/`play` flavor |
| `6fa5b70` | 아래 요구사항 A~D와 테스트 |
| `123b880` | 앱 프로세스가 죽었다 살아나면 차 화면이 멈추던 문제 수정 |
| (이후) | 어느 차 화면이 언제 떴는지 세션 로그에 기록 |
| (이후) | 차 화면 경고 문구가 폰에서 고른 온도 단위를 따름 (저장된 단위를 읽기 전에는 "--") |

**요구사항 (구현 완료)**
- A: 쓰던 세션(실제/Mock)이 연결돼 있지 않고 다른 쪽이 연결되면 전환한다. 연결된 실제 어댑터가 Mock보다 항상 우선한다.
- B: 값 읽기가 멈추면 차 화면이 보이는 동안 10초마다 다시 시도한다. Bluetooth 재연결과 계기판 전환은 건드리지 않는다.
- C: 계기판 켜짐 선택을 기억한다. 새 센터 화면 세션에서만 자동으로 켠다. 다른 앱이 길안내를 시작해 중단된 뒤에는 그 프로세스 동안 자동으로 켜지 않는다.
- D: 값이 나오는 동안 가장 심각한 경고를 문구로 보여 주고, 원호는 WARNING 주황 / CRITICAL 빨강, INFO는 문구만.

**코드**: `app/src/sideload/java/com/bimmerpulse/car/` (테스트 `app/src/testSideload/`)

**세션 로그에 남는 줄** (`NOTE`, 화면 이름은 `main` 또는 `cluster`)
- `car screen main: created / shown / hidden / destroyed`
- `car cluster switch: on (remembered choice)` / `on (button)` / `off (button)` / `off (the host stopped our navigation)`

**검증**
- 단위 테스트: sideload 782건, play 698건 통과 (2026-12-25, 전체 앱 기준).
- DHU 2.1 + Mock: A~D와 화면 멈춤 수정 확인.
- 실차: 2026-12-24 1회 (아래).
- **세션 로그 기록은 DHU와 실차 모두 미확인.**

## 3. 파악된 것

### 3-1. 실차 1회 (2026-12-24 아침, M340i, Android Auto 18.2, 빌드 `123b880`)
| 시각 | 일어난 일 |
| :--- | :--- |
| 07:38:13 | BimmerPulse 센터 화면 세션 생성, RPM 읽기 시작 (07:38:18에 OBD가 한 번 끊겼다가 자동 복구) |
| 07:38:33 | 네이버 지도가 차 화면을 차지 |
| 07:38:38 | BimmerPulse 차 화면의 읽기 중단 (5초 유예 후) |
| 07:38:57 | 폰 대시보드에서는 정상 표시 |

- **Android Auto가 앱을 거부했다.** dumpstate의 기록:
  ```
  CarProjectionValidator
  unknownSourcesEnabled=true
  Dumping denied packages
  pkg=com.bimmerpulse error=PACKAGE_FAILED_ALL_CHECKS
  ```
  "알 수 없는 소스"를 켜도 소용없다. [공식 문서](https://developer.android.com/training/cars/testing#unknown-sources)도 Car App Library 앱은 Google Play 같은 신뢰된 출처에서 설치해야 한다고 적고 있다. 그래서 런처에 아이콘이 없었다.
- BimmerPulse는 **센터 화면(`0/main`)에만** 떴다. 계기판용 세션은 만들어지지 않았다.
- 거부된 앱이 처음에 뜬 이유는 **추정**: 전날 밤 DHU에서 마지막으로 보던 화면을 차 연결 직후 되살린 것.
- 사용자는 처음에 "계기판에 표시됐다"고 했는데 기록은 센터 화면이다. **어느 화면을 봤는지 확인받지 못했다.**

**이 차가 Android Auto에 제공하는 화면** (dumpstate의 `carDisplay: CarDisplay`. 종류 번호의 의미는 해석이며 문서로 확인하지 않았다)
| ID | 종류 | 크기(px) / dpi | 가려지지 않는 영역 |
| :--- | :--- | :--- | :--- |
| 0 | 0 = 센터 | 1920×640 / 160 | 아래 80 제외 |
| 1 | 1 = 계기판으로 보임 | 1920×896 / 210 | 가운데 약 612×526 |
| 3 | 2 = 보조 | 1920×716 / 238 | 좌우 483 제외 |

### 3-2. 알아둘 동작
- **계기판에는 내비게이션 앱이 하나만 뜬다.** 네이버 지도 길안내와 BimmerPulse를 계기판에 동시에 띄울 수 없다. 우리 "Cluster: on"은 확인 없이 다른 앱의 길안내를 끊는다.
- 차 화면에서 다른 내비게이션 앱을 열면 우리 센터 세션은 가려지고 읽기가 멈춘다.
- **어댑터 하나에 값 읽기는 하나.** 폰 대시보드와 차 화면 중 늦게 시작한 쪽은 "사용 중"이 된다. 가려진 쪽은 5초 뒤 어댑터를 놓는다.
- 프로세스가 죽어도 Surface 연결이 남아 차 화면이 멈춘다. 프레임마다 Surface 사본으로 그리고 해제해 해결했다(`GaugeRenderer`).
- **DHU에는 설치 출처 검사가 없다.** DHU에서 된다고 실차에서 되는 것은 아니다.
- Mock 냉각수 온도는 앱 시작 때 45 °C에서 올라 30초 뒤 60 °C가 된다. 냉간 경고는 앱을 다시 시작한 직후에 확인한다.

### 3-3. 배터리 (2026-12-24 주행, dumpstate와 폰의 일별 방전 기록)
| 구간 | 잔량 | 시간당 환산 |
| :--- | :--- | :--- |
| 연결 전 4분 (07:33:45~07:37:46, 네이버 길안내, 화면은 대부분 꺼짐) | 38 → 37% | 약 9% |
| 연결 직후 6분 (07:37:46~07:43:48) | 37 → 35% | 약 22% |
| 연결부터 해제까지 24분 (07:37:56~08:01:50) | 37 → 30% | 약 17% |

- 폰은 충전 중이 아니었다. 배터리 온도는 26~29 °C (07:45까지).
- BimmerPulse는 12-23 16:34부터 약 15시간 누적(개발 테스트 포함)으로 약 50 mAh: 화면 41 + CPU 9, wakelock 22 ms. 화면 몫은 BimmerPulse 화면이 떠 있던 동안의 전력이다. 24분 주행의 소모(약 350 mAh)에 비해 작다.
- **이 주행에서 차 화면이 값을 읽은 시간은 약 12초뿐이라, 차 화면을 계속 그릴 때의 소모는 측정되지 않았다.**
- 나머지 원인(무선 Android Auto 전송, 내비게이션·GPS, 통신, 폰 화면, 07:43~07:45의 dumpstate 생성)은 추정이며 각각의 비중은 알 수 없다.
- 줄이는 방법: 차에서 충전한다. 폰 화면을 보지 않을 때는 Settings의 화면 켜짐 유지를 끈다.

## 4. 남은 일
### 4-1. 먼저 (이것 없이는 실차에서 쓸 수 없다)
- [ ] Google Play 개발자 계정 (있는지 미확인)
- [ ] Internal App Sharing 또는 내부 테스트 트랙으로 설치. 디버그 빌드 허용 여부 등 조건은 **그때 문서로 확인**.
  - 서명이 바뀌어 재설치해야 한다 → **앱의 로그와 설정을 먼저 백업.**
  - `sideload`와 `play`의 `applicationId`가 같다(`com.bimmerpulse`). 올리기 전에 분리할지 정한다.
- [ ] 위 한계(네이버 지도와 계기판 동시 불가)를 받아들일지 결정. 받아들일 수 없으면 Play 작업을 할 이유가 줄어든다.

### 4-2. 설치 후 실차 확인
- [ ] 런처에 아이콘이 보이는가
- [ ] 계기판(`car screen cluster`)에 뜨는가, 게이지가 612×526 영역에 제대로 보이는가
- [ ] 실제 어댑터 값, 끊김 후 회복
- [ ] 다른 앱 길안내 중 연결: 자동 켜짐이 그 길안내를 끊는지
- [ ] 장시간 주행 시 발열·배터리·갱신 속도. 특히 **차 화면을 계속 그릴 때의 소모**(프레임마다 Surface를 연결하는 비용 포함). 비교 기준은 3-3
- [ ] CRITICAL 빨간색 (단위 테스트만 함)

### 4-3. 개발
- [ ] 폰과 차 화면이 값 읽기를 함께 쓰기 (`src/main` 변경 필요, 진단 중 차 화면을 멈추는 규칙도 필요)
- [ ] 그 전까지라도 틀린 안내 고치기: 차 화면이 어댑터를 쓸 때 `DashboardScreen.kt`는 진단 작업이 쓰는 중이라고 하고, `SessionMessages.kt`는 대시보드를 닫으라고 한다
- [ ] 차 화면에 "MOCK" 표시 (지금은 가짜 값이 구분되지 않는다)
- [ ] 분할 화면에서 "Cluster" 버튼 첫 탭이 안 먹던 현상 (원인 미확인)
- [ ] 폰 상단 바의 "MOCK" 글자가 긴 어댑터 이름과 함께면 줄바꿈됨
- [ ] (선택) 차 화면의 게이지 종류 선택

### 4-4. 출시 전
- [ ] 릴리스 서명 설정
- [ ] 릴리스 빌드의 host 허용 목록(`hosts_allowlist_sample`)을 실제 host로 확인 (디버그는 전부 허용)
- [ ] `play` 릴리스 빌드에 Android Auto 코드가 없는지 확인

## 5. 다시 시작할 때
**빌드·테스트**
```
./gradlew :app:assembleSideloadDebug :app:testSideloadDebugUnitTest :app:testPlayDebugUnitTest
```
**DHU**
1. 폰의 Android Auto 개발자 설정 → "Start head unit server"
2. `adb forward tcp:5277 tcp:5277`
3. `~/Android/Sdk/extras/google/auto/desktop-head-unit` (2.1.0 beta, `libc++1`·`libc++abi1` 필요)
- DHU 연결 중에는 `adb shell input keyevent HOME`이 차 화면으로 갈 수 있다. 폰 홈은 `adb shell am start -a android.intent.action.MAIN -c android.intent.category.HOME --display 0`.

**로그**: `adb pull /sdcard/Android/data/com.bimmerpulse/files/logs/`

**Android Auto 내부 기록이 필요할 때**: 문제 직후 `*#9900#` → Run dumpstate/logcat → Copy to sdcard → `/sdcard/log/dumpState_*.zip`. 검색어: `CarProjectionValidator`, `carDisplay: CarDisplay`, `removeAppFromCaches`, `Display device added.*CarAppService`. 개인정보가 많으므로 본 뒤에 지운다.

**Android Auto를 완전히 빼려면**: `app/src/sideload`, `app/src/testSideload`, `app/build.gradle.kts`의 flavor 블록과 `sideloadImplementation` 줄, 이 문서를 지운다.
