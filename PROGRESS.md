# 📜 BimmerPulse 히스토리 및 개발 진행 현황

## 1. 프로젝트 기본 정보
- **앱 이름**: BimmerPulse
- **패키지 명**: `com.bimmerpulse`
- **프로젝트 경로**: `/home/kihyung/work/BimmerPulse`
- **대상 차종**: 
  - BMW M340i (G20, B58 3.0L 터보)
  - BMW 630i (G32, B48/B58 터보)
- **개발 방식**: Clean Architecture + MVI + Jetpack Compose + Mock/Real Dual Bluetooth

---

## 2. 모니터링 대상 센서 (Target PIDs)
1. **엔진 RPM** (표준 OBD2 Mode 01 PID 0C)
2. **차량 속도** (표준 OBD2 Mode 01 PID 0D)
3. **냉각수 온도** (표준 OBD2 Mode 01 PID 05)
4. **엔진 오일 온도** (BMW UDS Mode 22)
5. **변속기 오일 온도** (BMW UDS Mode 22 - ZF 8단 미션)
6. **연료 온도** (표준 / BMW UDS)
7. **부스트 압력** (BMW UDS Mode 22 - 과급압)
8. **TPMS 4륜 공기압 & 온도** (BMW UDS Mode 22 - FL, FR, RL, RR)
9. **12V 배터리 전압** (표준 / UDS)

---

## 3. 단계별 개발 진행 현황

| 단계 | 주요 내용 | 상태 | 비고 |
| :--- | :--- | :--- | :--- |
| **[1단계]** | **프로젝트 스캐폴딩 및 블루투스 (Mock/Real) 통신 모듈 & 연결 화면 구축** | **✅ 완료 (Completed)** | - Mock/Real 블루투스 파이프라인 구축<br>- Compose 연결 화면 및 테스트 콘솔<br>- 단위 테스트 통과 |
| **[2단계]** | **OBD 프로토콜 파서(Hex -> 수치) 및 Read-Only 화이트리스트 필터** | **✅ 완료 (Completed)** | - `ObdProtocolParser`: Mode 01 (RPM/속도/냉각수/배터리 전압), Mode 22 raw 바이트 + 부정응답(7F)<br>- `ObdResponseFramer`: `>` 프롬프트 기준 응답 조립<br>- `CommandWhitelistFilter` + `ReadOnlyBluetoothDataSource` 데코레이터 (01/22/AT만 허용, ATPP 및 제어문자 삽입 차단)<br>- 단위 테스트 59건 통과<br>- **미확정**: BMW Mode 22 DID(엔진/변속기 오일, 부스트, TPMS 등)와 환산식은 실차 검증 후 추가 |
| **[3단계]** | **센서 데이터 폴링(Polling) 루프 및 UseCase/Repository 도메인 로직** | **✅ 완료 (Completed)** | - `VehicleRepositoryImpl`: cold Flow 폴링(collect 동안만 동작), 어댑터 초기화(ATZ/ATE0/ATL0/ATH0/ATSP0), 센서 순차 조회<br>- N-2: 끊김 시 최대 3회 재연결, 3사이클 연속 무응답이면 시동 꺼짐으로 보고 중단 (`StopReason`)<br>- `ObserveVehicleMetricsUseCase`, `ConnectObdUseCase`, `SensorMetrics`, `ObdCommand`<br>- 단위 테스트 72건 통과 (가상 시간 기반)<br>- **Step 4 과제**: 폴링 중 테스트 콘솔 명령이 응답을 가로채지 않도록 분리, ViewModel 연동 |
| **[4단계]** | **Jetpack Compose 실시간 계기판(대시보드) UI 및 차량 실기기 검증** | ⏳ 대기 (Next) | - 게이지 UI 및 경고 시스템 |

---

## 3-1. 현장 로그 수집 기능 (Step 3.5, DID 확보용)
실차 DID/환산식을 확보하기 위해 앱에서 직접 송수신을 기록하고 공유하는 기능을 추가했다.
- `ObdSessionLogger` / `LoggingBluetoothDataSource`: 모든 TX/RX/연결상태를 파일에 즉시 기록 (MAC 마스킹, VIN 조회(Mode 09)는 화이트리스트로 차단)
- `ProbeScreen`("Diagnostics & Log"): 자유 명령 입력(화이트리스트 적용), Init, 지원 PID 조회(0100/0120/0140/0160), 마커 메모, DID 범위 스캔(22xxxx, 중지 가능)
- **자동 정찰(Auto recon)**: 입력할 것을 몰라도 되도록, 버튼 하나로 앱이 고정된 읽기 전용 명령 목록(어댑터 정보 → 지원 PID → 표준 센서 13종 → 응답 속도 10회 샘플 → BMW ECU 주소 후보 0x12/0x18 탐침(22F186/F187/F189, **미검증 후보**) → 어댑터 복원)을 직접 보내고 단계/명령별 판정(`RESULT ... -> DATA/NO DATA/REJECTED(?)/NEGATIVE/TIMEOUT`)과 지원 PID 해석을 로그에 남긴다. 8회 연속 무응답이면 중단, 주소를 바꾼 채 중단/취소되면 기본 주소(ATCEA/ATCRA/ATSH7DF)로 복원. VIN(22F190, Mode 09)은 절대 포함하지 않는다(테스트로 보장). 수동 명령 입력은 "Manual command (advanced)"로 격하.
- **로그 공유**: "Share all logs (.zip)"(전체 로그를 zip 하나로) 또는 파일별 "Share" → 시스템 공유 시트(메일/메신저 등) — `FileProvider` 사용
- 로그 관리: 파일당 5MB 초과 시 `-p2` 파트로 이어 기록, 최신 30개만 보관(새 세션 시작 시 정리)
- 로그 위치: `/sdcard/Android/data/com.bimmerpulse/files/logs/bimmerpulse-YYYYMMDD-HHMMSS.log` (`adb pull` 가능)
- 사용 어댑터: Wrx-mini2.1 (ELM327 V2.1 Bluetooth 클론 추정) — BMW 확장 주소 명령(`ATCEA` 등) 지원 여부는 첫 로그로 확인

**현장 절차**: 주차 + 시동 ON → 앱에서 Mock 스위치 OFF → 어댑터 연결 → Diagnostics & Log → (선택: Car state 메모 입력) `Start auto recon` (1~3분) → `Share all logs (.zip)`. 필요하면 Marker 기록 / DID 스캔을 추가로 수행.

### 3-2. 실차 테스트 전 개선 (리뷰 1단계)
| # | 문제 | 조치 |
| :--- | :--- | :--- |
| 1 | AT 명령 전체 허용 → `ATCAF0` + `0104`로 고장코드 삭제 가능 | AT 허용 목록 방식으로 전환 (`CAF0`, `WM`, `PP`, `BRD/BRT`, `MA` 차단) |
| 2 | 앱 종료 후에도 소켓·읽기 스레드 잔존 | 데이터소스/세션을 Application이 단일 소유, `onCleared`에서 연결 해제 |
| 3 | Disconnect 후 "Error" 상태 잔존, 연결 중 Disconnect 무시 | 세대(generation) 기반 상태 전이, 연결 중 링크 close로 중단 |
| 4 | 화면별로 명령 전송 → 응답 뒤섞임, 타임아웃 후 응답 밀림 | `ObdSession`: 전역 직렬화 + 에코(ATE1) 매칭으로 늦은 응답 폐기 |
| 6 | `ATSP0` 탐색 지연으로 첫 질의 타임아웃 | `ATSPA6`(CAN 11bit/500k 우선, 자동 대체) + `0100` 워밍업 10초 |
| 14 | 최신 로그 1개만 공유 가능, 로그 무한 누적 | 로그 목록·파일별 공유·zip 일괄 공유, 5MB 파트 분할, 30개 보관 |

### 3-3. 남은 리뷰 항목 (미적용, 로그 분석 후 / Step 4에서 진행)
| # | 항목 | 비고 |
| :--- | :--- | :--- |
| 5 | TX 로그가 호출 스레드에서 파일 기록 | 일부만 개선됨 (`note`는 IO 디스패처) |
| 7 | UDS 다중 프레임(ISO-TP `0:`/`1:` 줄) 미파싱 | 긴 DID 응답 대비 |
| 8 | 12V 배터리를 `ATRV`로도 읽기 | 자동 정찰 로그에 `ATRV` 이미 포함 |
| 9 | 폴링 속도/우선순위 스케줄링 (N-1: 느린 센서 간헐 조회) | 자동 정찰의 응답 속도 샘플로 근거 확보 |
| 10 | N-2 미연결 | 앱에 아직 배선 안 됨 |
| 11 | 블루투스 꺼짐/권한 거부 UX | |
| 12 | 매니페스트 권한 정리 (위치 권한) | |
| 13 | PRD F-2 기기 검색/페어링/BLE | |
| 15 | NUL 문자/헤더 ON 상태에 대한 견고성 | |
| 16 | 주행 중(`010D`≠0) DID 스캔 차단 | 안전 |
| - | 테마(MaterialTheme 미적용), 제목 "v1.0 (Step 1)", IME 패딩, PRD 임계값 등 | |

(번호는 리뷰 당시 항목 번호이며, 1~4, 6, 14는 3-2에서 완료.)

### 3-4. 첫 실차 로그 결과 (2026-12-19, M340i, 공회전) 와 반영 내용
- 연결 성공(`cancelDiscovery` 수정 후). 어댑터: ELM327 v2.1 클론, 프로토콜 `A6`. 89개 명령 전부 응답, `ATCEA/ATCRA/ATSH`도 `OK`.
- 표준 PID는 정상(RPM, 냉각수, MAP/기압, 흡기/외기 온도, 연료 레일, 모듈 전압). `015C`(오일 온도), `015E`는 NO DATA → 오일 온도는 BMW 전용 DID 필요.
- 기능 요청(0100/01xx)에 ECU 3개가 응답(값이 서로 다름) → 요청당 약 240 ms, 4 PID 한 사이클 평균 952 ms.
- 6F1 확장 주소(0x12, 0x18)로 보낸 `22F186/F187/F189`는 전부 NO DATA. 원인 미확정(주소 오추정 / 게이트웨이 / 클론의 CEA 처리).
- 반영: 화이트리스트에 응답 개수 숫자(`010C1`, `22F1861`)와 `ATCS/ATAR` 허용(버스에 나가는 내용은 불변, 테스트로 고정). `ATMA`, `ATCAF0`, `ATWM` 등은 계속 차단.
- 반영: 자동 정찰 스크립트 확장 — 지원 PID 창 `0180/01A0/01C0`, 헤더 ON으로 응답 CAN ID 확인, 표준 물리 주소(7E0~7E2→7E8~7EA) UDS 22 시험, 6F1 확장 주소 시험(헤더 ON, 수신 필터 없는 변형 포함), 속도 비교(`ATST19`, 응답 개수 1). 중단/취소 시 헤더·타임아웃까지 복구.
- `logs/`는 `.gitignore`에 추가(차량 데이터 포함).
- 블루투스 목록 필터: `ObdDeviceFilter` — 이름에 OBD/ELM/Vgate/iCar 등이 있거나 블루투스 클래스가 없음/미분류/MISC인 기기만 표시(마우스·헤드셋·폰·워치 숨김). "Show all" 스위치로 전체 표시, 숨긴 개수·빈 목록 안내 문구를 화면에 표시.

### 3-5. 웹 조사로 확인한 사양 (비공식 자료, 실차 로그로 검증 전까지 **미검증**)
- 출처: thesecretingredient.neocities.org/bmw (G29/J29 DME로 테스트했다고 적음), /bmw/dme/b58 (B58 PID 표). 공식 BMW 문서 아님.
- F/G 시리즈 Mode 22: ISO-TP 확장 주소. 요청 CAN ID `0x6F1`, 첫 데이터 바이트 = ECU 주소(DME `0x12`), 응답 CAN ID `0x600+ECU`(`0x612`), 응답 첫 바이트 = `0xF1`. 예: 요청 `12 03 22 43 00`, 응답 `F1 05 62 43 00 0D BA`. ELM327에서는 `ATSH6F1`, `ATCEA12`, `ATCRA612`. 차량 게이트웨이(ZGM)를 거치고, 잠금/알람 주의 사항 보고됨.
- 따라서 0x12는 DME로 문서화됨. 0x18(변속기)는 문서를 못 찾음(추측 유지).
- 첫 로그의 `22F186` NO DATA는 이론상 이상함: ECU가 답했다면 지원 안 하는 DID는 `7F 22 31` 부정 응답이 와야 함 → 아예 시작된 통신이 없었을 가능성. 그래서 이번 정찰의 첫 프로브는 문서화된 `224300`(냉각수 온도).
- B58 후보 DID(페이지 표의 Multiply/Divide/Add, 해석은 미검증; 페이지의 예제 계산도 맞지 않아 신뢰 안 함):

| DID | 설명 | 단위 | 형 | 조건 |
| :--- | :--- | :--- | :--- | :--- |
| 4300 | 냉각수 온도 | °C | signed int | x0.1, -273.14 |
| 4402 | 오일 온도(필터 후) | °C | unsigned int | x0.75, -48 |
| 4408 | 오일 온도(필터 전) | °C | signed int | x0.1, -273.14 |
| 4425 | 오일 온도(오일팩) | °C | signed int | /10 |
| 5822 | 오일 온도 | °C | unsigned char | -60 |
| 4807 | 엔진 회전수 | rpm | signed int | /2 |
| 4205 | 부스트 압력 | hPa | unsigned int | x20/256 |
| 4A2D | 흡기 매니폴드 절대압 | hPa | unsigned int | x20/256 |
| 4201 | 대기압 | hPa | unsigned int | x10/256 |
| 5512 | 외기 온도 | °C | unsigned char | x0.5, -40 |
| 580F | 흡기 온도 | °C | unsigned char | x0.75, -48 |
| 4AB1 | 차속 | km/h | signed int | x0.01 |
| 4AD5 | 연료 온도 | °C | unsigned char | x0.75, -48 |
| 5658 | 레일 압력(필터) | MPa | unsigned int | x0.002 |
| 5818 | 공기 유량 | kg/h | unsigned char | x4 |
| 5881 | 현재 기어 | - | unsigned char | x1 |

- 자동 정찰은 이 DID들을 원시 응답으로만 기록하고, 바로 뒤에 표준 PID(`0105, 010C, 010D, 010B, 0133, 010F, 0146, 015C`)를 읽어 로그에서 공식을 역산/검증한다. 코드에는 공식을 넣지 않음.

### 3-6. 두 번째 실차 로그 결과 (2026-12-19 22:19, 232개 명령 전부 응답, 타임아웃 0)
- 기능 요청 응답 CAN ID: `7E8`(엔진), `7E9`(변속기 추정), `7EF`(세 번째 ECU). `7E2`→`7EA`는 없음(NO DATA).
- 물리 주소 `7E0`/`7E1`에 보낸 `22 4300 / F186 / F187 / F189`는 전부 `7F 22 11`(serviceNotSupported). → OBD 포트 표준 레이어에서는 Mode 22 미지원. 이 경로로는 DID를 못 읽음.
- 6F1 + `ATCEA12` + `ATCRA612`(및 수신 필터 없는 변형 `ATCM000/ATCF000`) → `224300`을 포함해 전부 NO DATA(약 110~150 ms 만에 포기). 0x18도 동일.
- 속도: 4 PID 한 사이클 평균 995 ms(함수 요청), `ATST19` 990 ms, 응답 개수 `1` 1048 ms → **클론이 두 기능을 무시**(효과 없음). 명령당 약 200 ms(한 ECU만 답하는 `010B`, `0133` 등은 약 130 ms), 사이클에는 앱의 30 ms 지연도 포함.
- 지원 PID 추가 발견: `0167/0168`(온도 센서 여러 개), `0162/0163`(토크), `018E`, `019D`(연료 소비율), `019E`, `01A6`(주행거리계 — 차량 식별 정보로 보고 읽지 않음). `015C`(오일)는 여전히 NO DATA.
- 참고(ELM327 데이터시트 인용, Quantex 사이트): `ATCEA hh`는 송신 첫 바이트로 hh를 넣고, 수신에는 "첫 바이트가 테스터 주소(기본 F1)"인 프레임만 통과시킨다. BMW 응답 첫 바이트는 F1이라 설정은 맞다. 작동 중인 공개 ELM327 BMW 예제는 `ATAT0`, `ATSTFF`(최대 대기), 플로우 컨트롤(`ATFCSH/SD/SM`), 사용자 프로토콜 B를 사용.
- 다음 정찰(반영): 6F1 프로브를 `ATAT0 + ATSTFF`(약 1초 대기)로 재시도(NO DATA가 너무 짧은 대기 때문인지 확인), 주소 0x12 / 0x18 / 0x10 / 0x40, 물리 주소 `ATSH7E0 + ATCRA7E8` 속도 비교(`ATAT2` 포함), 쓸모없으로 판명된 ATST19/응답 개수/7E1/7E2 실험 제거.
- 필요 시 다음 후보: `ATFCSH/SD/SM`(플로우 컨트롤, 현재 화이트리스트가 차단), `ATPB`/`ATSPB`(사용자 프로토콜 B), 여전히 안 되면 어댑터 클론 한계(정품 ELM327/OBDLink 등으로 교체) 검토.
- 로그 삭제: Diagnostics 화면의 로그 목록에 파일별 `Delete`와 `Delete all logs`(확인 대화상자, 공유용 zip도 함께 삭제). 명령/스캔/정찰 실행 중에는 비활성. `ObdSessionLogger`는 로그 폴더의 `.log` 파일만 삭제하고 폴더 밖 경로는 거부.
- 대기: 위 재정찰 로그. 그 뒤 DID/속도 방침 결정 → Step 4.

---

## 4. 현재 소스코드 구조
```
app/src/main/java/com/bimmerpulse/
 ├── BimmerPulseApplication.kt      # 데이터소스·세션·로거 단일 소유
 ├── MainActivity.kt                # 화면 전환(연결 ↔ 진단), 권한 요청
 ├── domain/
 │    ├── model/                    # ConnectionState, BluetoothDeviceModel, SensorReading, SensorMetrics, ObdCommand
 │    ├── repository/               # BluetoothDataSource, VehicleRepository
 │    └── usecase/                  # ObserveVehicleMetricsUseCase, ConnectObdUseCase
 ├── data/
 │    ├── session/                  # ObdSession, AdapterInit
 │    ├── datasource/               # Real, Mock, BluetoothTransport, ReadOnly, Logging
 │    ├── filter/                   # CommandWhitelistFilter
 │    ├── parser/                   # ObdProtocolParser, ObdResponseFramer
 │    ├── repository/               # VehicleRepositoryImpl
 │    ├── probe/                    # DidScanner
 │    └── logging/                  # ObdSessionLogger, LogArchiver
 └── ui/
      ├── connection/               # ConnectionScreen, ConnectionViewModel
      └── probe/                    # ProbeScreen, ProbeViewModel, LogSharing
```
