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

> 현황(3-17): 새 어댑터(vLinker BM+)에서 BMW ECU가 응답한다. 4·5·8번의 DID 후보가 있고 실차 확인 대기. (3-7의 "읽히지 않아 보류"는 이전 클론 어댑터 기준.)
> 표준 PID로 가능한 추가 센서: 부스트(MAP-기압), 연료 레일 압력, 엔진 부하, 토크.
> 3-10에서 흡기온·외기온·스로틀·페달·점화시기·연료량·촉매 온도·연료 보정(단기/장기)·람다·절대 부하·가동 시간·토크(%) 게이지 추가.

---

## 3. 단계별 개발 진행 현황

| 단계 | 주요 내용 | 상태 | 비고 |
| :--- | :--- | :--- | :--- |
| **[1단계]** | **프로젝트 스캐폴딩 및 블루투스 (Mock/Real) 통신 모듈 & 연결 화면 구축** | **✅ 완료 (Completed)** | - Mock/Real 블루투스 파이프라인 구축<br>- Compose 연결 화면 및 테스트 콘솔<br>- 단위 테스트 통과 |
| **[2단계]** | **OBD 프로토콜 파서(Hex -> 수치) 및 Read-Only 화이트리스트 필터** | **✅ 완료 (Completed)** | - `ObdProtocolParser`: Mode 01 (RPM/속도/냉각수/배터리 전압), Mode 22 raw 바이트 + 부정응답(7F)<br>- `ObdResponseFramer`: `>` 프롬프트 기준 응답 조립<br>- `CommandWhitelistFilter` + `ReadOnlyBluetoothDataSource` 데코레이터 (01/22/AT만 허용, ATPP 및 제어문자 삽입 차단)<br>- 단위 테스트 59건 통과<br>- **미확정**: BMW Mode 22 DID(엔진/변속기 오일, 부스트, TPMS 등)와 환산식은 실차 검증 후 추가 |
| **[3단계]** | **센서 데이터 폴링(Polling) 루프 및 UseCase/Repository 도메인 로직** | **✅ 완료 (Completed)** | - `VehicleRepositoryImpl`: cold Flow 폴링(collect 동안만 동작), 어댑터 초기화(ATZ/ATE0/ATL0/ATH0/ATSP0), 센서 순차 조회<br>- N-2: 끊김 시 최대 3회 재연결, 3사이클 연속 무응답이면 시동 꺼짐으로 보고 중단 (`StopReason`)<br>- `ObserveVehicleMetricsUseCase`, `ConnectObdUseCase`, `SensorMetrics`, `ObdCommand`<br>- 단위 테스트 72건 통과 (가상 시간 기반)<br>- **Step 4 과제**: 폴링 중 테스트 콘솔 명령이 응답을 가로채지 않도록 분리, ViewModel 연동 |
| **[4단계]** | **Jetpack Compose 실시간 계기판(대시보드) UI 및 차량 실기기 검증** | 🚧 진행 중 (코드 완료, 실차 검증 대기) | - 표준 PID 게이지·경고, 폴링/진단 세션 분리, ViewModel·N-2 배선 (3-8)<br>- 단위 테스트 234건 통과<br>- **남은 일**: 실차(vLinker BM+)에서 대시보드 폴링 확인 |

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

**현장 절차**: 주차 + 시동 ON → 앱에서 OBD 어댑터 연결(대시보드 배너 또는 ⋮ → Settings → OBD adapter, Mock은 기본 꺼짐) → ⋮ → Settings → Diagnostics & Log → (선택: Car state 메모 입력) `Start auto recon` (1~3분) → `Share all logs (.zip)`. 필요하면 Marker 기록 / DID 스캔을 추가로 수행.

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
| 8 | 12V 배터리를 `ATRV`로도 읽기 | 자동 정찰 로그에 `ATRV` 이미 포함 (`ATRV` 14.7 V ≈ `0142` 14.84 V, 3-7) |
| 9 | 폴링 속도/우선순위 스케줄링 (N-1: 느린 센서 간헐 조회) | 자동 정찰의 응답 속도 샘플로 근거 확보. **일부 완료**: `7E0` 물리 주소 폴링, `ObdCommand.everyNthCycle`(3-7), 대시보드 전용 주기(3-8) |
| 10 | ~~N-2 미연결~~ | **완료(3-8)**: 대시보드가 중단 사유(시동 꺼짐/연결 끊김/진단 사용 중)와 재연결 중 상태를 표시 |
| 11 | 블루투스 꺼짐/권한 거부 UX | |
| 12 | 매니페스트 권한 정리 (위치 권한) | |
| 13 | PRD F-2 기기 검색/페어링/BLE | |
| 15 | NUL 문자/헤더 ON 상태에 대한 견고성 | |
| 16 | ~~주행 중(`010D`≠0) DID 스캔 차단~~ | **완료(3-17)**: `BMW scan`, 수동 스캔, `Auto recon` |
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
- 지원 PID 추가 발견: `0167/0168`(온도 센서 여러 개), `0162/0163`(토크), `018E`, `019D`(연료 소비율), `019E`, `01A6`(주행거리계 — 당시에는 읽지 않기로 함, 3-20부터 읽음). `015C`(오일)는 여전히 NO DATA.
- 참고(ELM327 데이터시트 인용, Quantex 사이트): `ATCEA hh`는 송신 첫 바이트로 hh를 넣고, 수신에는 "첫 바이트가 테스터 주소(기본 F1)"인 프레임만 통과시킨다. BMW 응답 첫 바이트는 F1이라 설정은 맞다. 작동 중인 공개 ELM327 BMW 예제는 `ATAT0`, `ATSTFF`(최대 대기), 플로우 컨트롤(`ATFCSH/SD/SM`), 사용자 프로토콜 B를 사용.
- 다음 정찰(반영): 6F1 프로브를 `ATAT0 + ATSTFF`(약 1초 대기)로 재시도(NO DATA가 너무 짧은 대기 때문인지 확인), 주소 0x12 / 0x18 / 0x10 / 0x40, 물리 주소 `ATSH7E0 + ATCRA7E8` 속도 비교(`ATAT2` 포함), 쓸모없으로 판명된 ATST19/응답 개수/7E1/7E2 실험 제거.
- 필요 시 다음 후보: `ATFCSH/SD/SM`(플로우 컨트롤, 현재 화이트리스트가 차단), `ATPB`/`ATSPB`(사용자 프로토콜 B), 여전히 안 되면 어댑터 클론 한계(정품 ELM327/OBDLink 등으로 교체) 검토.
- 로그 삭제: Diagnostics 화면의 로그 목록에 파일별 `Delete`와 `Delete all logs`(확인 대화상자, 공유용 zip도 함께 삭제). 명령/스캔/정찰 실행 중에는 비활성. `ObdSessionLogger`는 로그 폴더의 `.log` 파일만 삭제하고 폴더 밖 경로는 거부.
- 대기: 위 재정찰 로그. 그 뒤 DID/속도 방침 결정 → Step 4. (→ 3-7에서 재정찰 결과와 방침 정리)

### 3-7. 세 번째 실차 로그 결과와 방침 (2026-12-20 10:25 KST, M340i, 공회전, 248개 명령 전부 응답)
**한 줄 요약**: OBD 포트로는 표준 Mode 01만 읽힌다. BMW 전용 DID(오일 온도, 기어 등)는 이 어댑터로는 모두 NO DATA. 대시보드는 표준 PID 중심으로 가고, 전용 DID는 어댑터를 바꿔 한 번 더 확인하기 전까지 보류.

**1) 연결 실패 (같은 날 세션 3회 실패 후 4번째 성공)**
- 증상: `Connection failed: read failed, socket might closed or timeout, read ret: -1`. `socket.connect()`에서 발생(ELM 명령 문제 아님).
- 실패는 매번 약 6.4 s 뒤 타임아웃(6.41/6.46/6.42 s), 성공한 시도는 2.8 s. 즉시 거부가 아닌 **응답 없음(타임아웃)** 양상. 같은 폰 logcat에 다른 앱의 `OnConnectFail ... PAGE_TIMEOUT(0x04)` + `SDP_CFG_FAILED`가 6.5 s로 찍혀 있어 같은 종류로 **추정**(우리 시도는 logcat에서 이미 밀려나 **미확인**).
- 가능한 원인: 어댑터가 절전/미준비, 범위 밖, 다른 기기에 이미 연결. 로그만으로는 구분 불가.
- 반영(`bec3d33`): `connect()`가 새 소켓으로 최대 3회 재시도(권한 없음/주소 오류는 재시도 안 함), 실패 메시지에 시도별 예외·소요 시간·페어링 상태 포함. 최악의 경우 `Connecting`이 약 20 s 지속.
- **다음 실패 때 할 일**: 실패 직후 `adb logcat -d -b all | grep -E "OnConnectFail|PAGE_TIMEOUT|SDP_|10033"` (10033 = 앱 uid). `PAGE_TIMEOUT`이면 어댑터가 호출에 응답하지 않은 것(전원/LED/거리/다른 폰 연결 확인), 인증·페어링 사유면 페어링을 지우고 다시 한다.
- 버그 수정(`f7567e4`): 연결이 `Error`인데도 recon이 시작돼 죽은 소켓에 8개 명령을 보내던 문제 → `Connected`가 아니면 recon 시작 거부.

**2) 어댑터**
- `ATZ` → `ELM327 v2.1`(클론의 흔한 표기), `AT@1` → "OBDII to RS232 Interpreter", `AT@2` → `?`. `ATCEA/ATCRA/ATSH/ATAT/ATST`는 모두 `OK`지만 **`OK`가 실제 동작의 증거는 아님**. 프로토콜 `A6`(CAN 11bit 500k).
- 응답하는 ECU: `7E8`(엔진), `7E9`(변속기 추정), `7EF`(미식별). `7E9`/`7EF`는 지원 PID 비트맵이 같지만 `0142` 값이 다름(14.84 V / 14.5 V)이라 별개 모듈.

**3) 속도 (4 PID 한 사이클)**
| 방식 | 평균 | 비고 |
| :--- | :--- | :--- |
| 기능 요청 `7DF` (ECU 3개 응답) | 973 ms (최대 1019) | 요청당 약 240 ms |
| 물리 `ATSH7E0` + `ATCRA7E8` | 약 726 ms | 약 25% 빠름 → **폴링에 적용(`6b7ccd0`)** |
| 위 + `ATAT2` | 약 687 ms | 추가 약 5%뿐 → 미적용 |
- 7E0에서 `0100`이 안 되는 차량이면 `7DF`로 자동 복귀. 응답 개수 숫자/`ATST`는 클론이 무시(3-6). 약 1.4 사이클/s가 이 클론의 한계로 보임.

**4) 표준 PID로 얻은 값 (공회전, 시동 ON, 냉각수 52→54 °C 워밍업)**
| PID | 의미 | 로그 값 → 환산 | 비고 |
| :--- | :--- | :--- | :--- |
| 010C | RPM | `0A A1` → 약 680 rpm | (A*256+B)/4 |
| 0105 | 냉각수 | `5C` → 52 °C | A-40 |
| 0142 / ATRV | 모듈 전압 | 14.84 V / 14.7 V | 시동 중 |
| 0104 | 엔진 부하 | `16` → **8.6 %** | A*100/255 (초기 분석의 "22%"는 오류) |
| 010B / 0133 | MAP / 기압 | 93 / 102 kPa → 부스트 -9 kPa | 공회전 진공 |
| 0123 | 연료 레일 압력 | `065D` → 16290 kPa = **162.9 bar** | (256A+B)*10 kPa |
| 0162 / 0163 | 실제 토크 % / 기준 토크 | `83` → 6 % / `0288` → **648 Nm** | 아래 주의 |
| 0111 | 스로틀 | `21` → 약 13 % | |
| 0167 | 냉각수 센서 2개 | 52 / 56 °C | |
| 018E / 019D / 0151 | 마찰 토크 / 연료 소비율 / 연료 종류 | 4 % / `000D` / 가솔린 | |
| 015C, 015E | 오일 온도 등 | NO DATA | 표준 PID로는 오일 온도 불가 |
- **주의(미해결)**: M340i(B58) 최대 토크는 500 Nm 안팎인데 `0163`은 648 Nm. 기준 토크의 정의가 엔진 정격과 다를 수 있음 → `actualTorqueNm`(%×기준 토크)은 값을 신뢰하기 전에 가속 중 로그로 검증할 것.
- `7E8`의 `0168`은 ISO-TP 다중 프레임(`009 \r0: ... \r1: ...`)으로 옴(3-3 #7 항목 근거).

**5) BMW 전용 DID: 이번에도 전부 NO DATA**
- 6F1 확장 주소로 ECU `0x12/0x18/0x10/0x40` × `224300`, `22F186`, `ATAT0 + ATSTFF`(약 1 s 대기)에서도 NO DATA(100~140 ms 만에 종료 → 대기 시간 문제 아님). 수신 필터 없는 변형(`ATCM000/ATCF000`, 0x12)도 NO DATA. 3-5의 B58 후보 DID 15개(`224300`…`225881`)도 전부 NO DATA. (이전 로그: 물리 `7E0/7E1`의 UDS 22는 `7F 22 11`.)
- **(2026-12-24 갱신: vLinker에서는 같은 요청에 ECU가 응답 → 원인은 ②로 보임, 3-17)**
- 해석(미확정, 둘 중 하나 또는 둘 다): ① OBD 포트 게이트웨이가 BMW 진단 계층을 막음 ② 클론이 `ATCEA`를 실제로 처리하지 못함. 이 로그만으로는 구분 불가.
- **방침**: 이 어댑터로 DID를 더 파지 않는다. 계속하려면 정품 ELM327 v1.4b 이상 또는 OBDLink 계열로 같은 recon을 돌려 ①/②를 가른다. 그 전까지 3-5의 DID 표는 **미검증** 상태 유지, 코드에 공식을 넣지 않는다. 이전 §2의 오일/변속기 오일/TPMS/BMW 부스트 목표는 이 때문에 보류.

**6) 오늘 반영된 코드 (커밋)**
| 커밋 | 내용 |
| :--- | :--- |
| `f7567e4` | 연결 안 됐으면 recon 시작 거부 |
| `6b7ccd0` | 폴링을 `7E0`→`7E8` 물리 주소로(실패 시 `7DF` 복귀) |
| `bec3d33` | 연결 3회 재시도 + 실패 진단 메시지 |
| `fbd8b2e` | 부스트/연료 레일 압력/엔진 부하/토크 PID 지원 |

**7) Step 4(대시보드)에서 쓰는 법 — 이미 준비된 것**
- `ObdCommand.CORE`(RPM/속도/냉각수/전압, 기본 폴링)와 `ObdCommand.EXTENDED`(`0104`, `010B`, `0133`, `0123`, `0162`, `0163`). `VehicleRepositoryImpl(session, commands = ObdCommand.CORE + ObdCommand.EXTENDED)`처럼 목록을 넘기면 켜진다.
- `SensorMetrics`: `boostKpa/boostBar`(MAP-기압, 둘 다 있어야 non-null, 음수=진공), `fuelRailPressureBar`, `actualTorqueNm`(위 주의 참고).
- 느린 값은 `everyNthCycle`(기압 30, 기준 토크 60사이클마다). 3-3 #9(느린 센서 간헐 조회)의 기반.
- 비용: PID 하나당 약 180 ms. 6개를 전부 켜면 사이클이 약 1 s 늘어나므로 화면에 필요한 PID만 넘길 것(부스트만이면 `MANIFOLD_PRESSURE` + `BAROMETRIC_PRESSURE`).
- 수동 점검 없이 동작은 **단위 테스트(209건)로만 검증**. 실차에서 확장 PID 폴링과 `7E0` 전환은 아직 시험 전.

**8) 다음 할 일 (우선순위 순)**
1. 실차: 새 APK로 연결 재시도/`7E0` 폴링 확인(Diagnostics의 recon 또는 폴링 로그에서 `ATSH7E0` 이후 사이클 시간).
2. Step 4 대시보드: 위 CORE/EXTENDED 기반으로 시작(부스트·연료 레일 압력·부하는 표준 PID로 가능).
3. 가속(부하 있는 상태) 로그로 `0162/0163` 토크와 부스트 검증.
4. (선택) 정품 어댑터로 DID 재정찰.

### 3-8. Step 4 대시보드 (2026-12-20, 코드 완료 / 실차 검증 전)
**1) 폴링과 진단의 분리**
- 문제: `ObdSession`은 명령 하나씩만 직렬화했다. recon·DID 스캔은 명령 사이에 헤더/주소(`ATH1`, `ATSH6F1`, `ATCEA` 등)를 바꾸므로 폴링과 섞이면 폴링 파싱이 깨진다. 또 연결 화면의 테스트 콘솔은 링크의 모든 수신 데이터를 표시해 폴링 응답이 콘솔에 보였다.
- 조치: `ObdSession.claim/release/withClaim` + `SessionUser`(`DASHBOARD`, `DIAGNOSTICS`). 둘 중 하나만 세션을 점유할 수 있다(중첩 불가).
  - 폴링(`VehicleRepositoryImpl`)은 실행 내내 `DASHBOARD`를 점유하고, 취소/종료 시 해제. 이미 점유돼 있으면 아무것도 보내지 않고 `StopReason.SESSION_BUSY`로 종료.
  - Diagnostics(수동 명령·Init·PID 조회·DID 스캔·recon)와 테스트 콘솔은 실행 동안 `DIAGNOSTICS`를 점유. 대시보드가 폴링 중이면 거부하고 "Close the dashboard first" 안내.
  - 테스트 콘솔은 자기 명령의 응답만 표시(`lastReceivedData`).
- 참고: 폴링을 끝낸 뒤 어댑터는 `ATSH7E0/ATCRA7E8` 상태로 남는다. recon은 `ATZ`로 시작하므로 영향 없음. 수동 명령 전에는 Diagnostics의 `Init`을 누를 것.

**2) 폴링 대상과 주기** (`ObdCommand.DASHBOARD`, `DASHBOARD_EVERY_NTH_CYCLE`)
| PID | 주기 |
| :--- | :--- |
| RPM `010C`, 속도 `010D`, MAP `010B` | 매 사이클 |
| 부하 `0104` | 2사이클마다 |
| 연료 레일 `0123` | 3 |
| 냉각수 `0105` | 5 |
| 전압 `0142` | 10 |
| 기압 `0133` | 30 |
- 사이클 0에는 전부 조회. 평균 약 4.2개 질의/사이클 → 클론 기준 약 0.75 s(전부 매번이면 약 1.4 s). 토크(`0162/0163`)는 기준 토크 검증 전이라 제외.
- `VehicleRepositoryImpl(everyNthCycleOverrides = ...)`로 화면별 주기를 지정(기존 `ObdCommand.everyNthCycle`은 기본값).

**3) 화면** (`ui/dashboard`)
- `DashboardViewModel`: `Starting`(ATZ + 워밍업) → `Live` → 링크가 끊기면 `Reconnecting`(값은 흐리게) → 끝나면 `Stopped(reason)`.
  - `NO_RESPONSE`: "시동 꺼짐?" 안내 + Retry, `CONNECTION_LOST`: Retry / 연결 화면으로, `SESSION_BUSY`: 진단 종료 후 Retry.
  - 화면이 보일 때만 폴링(`LifecycleStartEffect`). 회전·잠깐의 앱 전환으로 ATZ부터 다시 하지 않도록 정지는 5초 유예. 뒤로가기로 나가면 즉시 정지해 진단이 바로 쓸 수 있게 함.
- `DashboardScreen`: 아크 게이지(RPM 0~7000, 6500 레드존 / 속도 / 부스트 -1~+1.5 bar / 냉각수 40~130 °C) + 타일(부하, 연료 레일, 전압), 상태 칩, 경고 카드. Compose 프리뷰 2종.
- `DashboardAlerts`(도메인, 순수 Kotlin): 표준 PID 기반 경고. **임계값은 잠정**(실차 로그로 재검토).
| 경고 | 조건 | 수준 |
| :--- | :--- | :--- |
| 냉각수 과열 | ≥112 °C / ≥118 °C | WARNING / CRITICAL |
| 엔진 예열 중 | <60 °C | INFO |
| 냉간 고회전 | <60 °C 이고 >4000 rpm | WARNING |
| 배터리 저전압 | <12.0 V / <11.5 V | WARNING / CRITICAL |
| 배터리 과전압 | >15.5 V | WARNING |
- PRD F-4의 변속기 오일·엔진 오일 온도 경고는 BMW DID가 필요해 보류(3-7).
- Mock: 새 PID 고정값(현장 로그 공회전 값) 추가, 앱의 Mock은 12초 가감속 사이클 + 냉각수 예열을 흉내 내는 애니메이션 모드(`animate = true`). 실내에서 게이지·경고 확인 가능.
- 의존성: `androidx.lifecycle:lifecycle-runtime-compose:2.8.7` 추가.

**4) 실차에서 확인할 것** (새 어댑터 vLinker BM+ 도착 후)
1. 어댑터 연결 → `Starting` → `Live` 전환, 값이 표준 PID 로그와 일치하는지.
2. 로그에서 대시보드 사이클 시간(`010C` 간격). 클론 대비 개선 여부.
3. 시동 OFF → 약 3사이클 뒤 `Stopped(NO_RESPONSE)` 표시. 어댑터 분리 → `Reconnecting` → `CONNECTION_LOST`.
4. 대시보드를 연 상태로 Diagnostics 기능이 거부되는지, 닫은 뒤 바로 되는지.
5. 가속 구간 부스트 값, 경고 임계값의 적절성.
6. 대시보드 편집(3-9): 게이지를 빼면 폴링 사이클이 실제로 짧아지는지(로그의 `010C` 간격).
7. 추가 게이지(3-10) 중 "Unchecked on car" 표시 항목이 값을 내는지(NO DATA면 `--`), 값이 그럴듯한지(특히 연료량·촉매 온도·람다). 확인되면 `GaugeSpecs.kt`의 `checkedOnCar = false`를 지운다.

### 3-9. 대시보드 게이지 추가/삭제/순서 변경 (2026-12-20, A안: 별도 편집 화면 + 드래그)
**핵심**: 화면에 있는 게이지가 곧 폴링할 PID다. PID 하나가 사이클을 약 180 ms 늘리므로, 안 보는 게이지는 읽지 않는다.
- **모델** (`domain/model/DashboardLayout.kt`, 순수 Kotlin): `GaugeId`(RPM, SPEED, BOOST, COOLANT, LOAD, FUEL_RAIL, BATTERY, MANIFOLD) × `GaugeStyle`(ARC/TILE). 리스트 순서 = 화면 순서, 게이지는 한 번만. `add/remove/move/shift/withStyle`.
  - `pollCommands()` = 게이지들의 PID ∪ `ALERT_COMMANDS`(냉각수·전압: 게이지가 없어도 경고가 동작하도록, 사이클당 약 0.3 질의), `ObdCommand.DASHBOARD` 순서. 기본 레이아웃은 3-8과 동일한 PID를 폴링(테스트로 고정).
  - 냉간 고회전 경고는 RPM이 필요하므로 RPM 게이지가 있을 때만 동작.
  - 저장 형식: `"RPM:ARC,SPEED:ARC,..."`. 저장된 값 없음 → 기본 레이아웃, `""` → 사용자가 비운 레이아웃. 모르는 ID/중복은 무시(다른 앱 버전 호환).
- **저장** (`data/settings/DataStoreDashboardLayoutRepository`): Preferences DataStore(`settings` 파일), 읽기 실패(IOException) 시 기본 레이아웃.
- **폴링 연동** (`VehicleRepositoryImpl`): `commands`가 `() -> List<ObdCommand>`가 되어 **매 사이클 다시 읽는다** → 편집이 ATZ 재초기화 없이 다음 사이클부터 반영. 목록에 새로 들어온 PID는 주기와 상관없이 바로 조회(예: 부스트 추가 시 기압을 30사이클 기다리지 않음). 빈 목록은 “차가 응답 없음”으로 세지 않음.
- **대시보드**: 레이아웃대로 `LazyVerticalGrid`(게이지 3칸, 타일 2칸)로 그린다. 열 수는 화면 폭에 비례(약 400dp당 6열: 세로 6, 가로 12, 태블릿 18+)해서 가로 모드에서도 게이지 크기가 유지된다(`dashboardColumns`). 경고 카드는 게이지 아래에 둔다(위에 두면 경고가 켜졌다 꺼질 때마다 게이지가 밀림). 상단 연필 버튼으로 편집. 편집 화면은 언제든 열 수 있다(처음엔 주행 중 차단을 넣었으나, Mock 데이터가 계속 움직여 편집이 불가능해 제거).
- **편집 화면** (`DashboardEditorScreen`): 드래그 핸들로 순서 변경(햅틱, `sh.calvin.reorderable`), 행마다 Gauge/Tile 전환·제거, “Add gauge”에는 숨긴 게이지와 추가 비용(“+1 PID” / “No extra polling”), 상단에 예상 RPM 갱신 간격, Reset(확인 대화상자). 스크린리더용 Move up/down 동작.
  - 변경은 즉시 저장(드래그는 놓을 때 한 번). 편집 화면에서도 폴링이 계속돼(`PollWhileVisible`) 돌아가면 바로 반영된 값이 보인다.
- **의존성**: `androidx.datastore:datastore-preferences:1.1.1`, `sh.calvin.reorderable:reorderable:2.4.3`. 최신판(1.3.0 / 3.1.0)은 더 새 Kotlin/Compose를 끌어오므로 현재 툴체인(Kotlin 2.0.21, Compose BOM 2024.11, compileSdk 35)에 맞춘 버전으로 고정. 해석 결과 Compose 1.7.5 유지 확인. 툴체인을 올릴 때 함께 올릴 것.
- 테스트: 단위 테스트 258건 통과(레이아웃 모델·DataStore(손상 파일 포함)·편집 ViewModel·동적 폴링 목록).

### 3-10. 선택 가능한 게이지 확대 (2026-12-20, 표준 Mode 01만)
후보는 실차 로그(`logs/20261219-222307/`)의 지원 PID 비트맵에 있는 것 중 공식이 표준이고 값이 하나인 PID만. 전부 `01xx`라 화이트리스트 변경 없음.

| 게이지 | PID | 공식 | 대시보드 주기 | 실차 응답 |
|---|---|---|---|---|
| Throttle | 0111 | A·100/255 % | 매 사이클 | 13.7 % (ECU 3개 응답, 첫 응답 사용) |
| Pedal | 0149 | A·100/255 % | 매 사이클 | 미확인 |
| Timing | 010E | A/2−64 ° | 매 사이클 | 미확인 |
| Absolute load | 0143 | (256A+B)·100/255 % | 2 | 미확인 |
| Torque | 0162 | A−125 % | 2 | 6 % (Nm 환산은 기준 토크 648 Nm 검증 전이라 안 함) |
| Lambda | 0144 | (256A+B)·2/65536 | 2 | 미확인 |
| Fuel trim (short) | 0106 | (A−128)·100/128 % | 2 | 미확인 |
| Intake air | 010F | A−40 °C | 5 | 49 °C |
| Catalyst | 013C | (256A+B)/10−40 °C | 5 | 미확인 |
| Run time | 011F | 256A+B s (분으로 표시) | 10 | 미확인 |
| Fuel trim (long) | 0107 | (A−128)·100/128 % | 30 | 미확인 |
| Fuel | 012F | A·100/255 % | 30 | 미확인 |
| Outside | 0146 | A−40 °C | 30 | 23 °C |

- 제외: 주행거리 `01A6`(당시 차량 식별 정보로 봄, 3-20부터 주행 기록에서 읽음), 다중 값 `0167`/`0168`(센서 존재 바이트 + 값 여러 개), 의미가 불분명한 `7A`, `9D` 등. 기준 토크 `0163`은 계속 폴링하지 않음.
- 새 게이지는 기본 레이아웃에 넣지 않았다(기본 폴링은 3-8과 동일, 사이클당 약 4.2 질의). 느린 값(외기온·연료량·장기 보정)은 세 개를 다 켜도 사이클당 0.1 질의.
- 편집 화면: 게이지마다 설명 표시. 로그에서 응답을 못 본 PID는 주황색 "Unchecked on car"(`GaugeSpec.checkedOnCar`).
- Mock: 새 PID 고정값(로그 값이 있으면 그 값)과 가감속 애니메이션(스로틀·페달·점화·절대 부하·토크·람다·단기 보정·흡기온·촉매·가동 시간).
- 테스트: 단위 테스트 268건 통과(새 PID 파서는 로그 값 `41 0F 59`→49, `41 46 3F`→23, `41 11 23`→13.7 포함, 차량 식별 PID 미포함 테스트).

### 3-11. 12V 배터리 수명(SoH) 조사 (2026-12-20, 웹 조사만 / **실차 확인 전**)
- **목표**: 전압(`0142`)이 아니라 "새 배터리 대비 남은 용량 %" 같은 열화 지표. 표준 OBD-II에는 전류 PID가 없어 불가능하고, BMW 전용 데이터여야 한다.
- **조사로 확인한 것** (공식 문서 + 포럼, 모두 **미검증**):
  - IBS(음극 단자 지능형 배터리 센서)가 전압·전류·온도로 SoC/SoH를 계산해 BSD 선으로 **DME에 전달**한다. IBS는 OBD 포트에서 직접 부를 수 없으므로 값은 DME(`7E0`/BMW 주소 0x12)에서 읽힐 가능성이 높다(추정).
  - 공식 읽기 경로는 ISTA 테스트 플랜 `AT6121_FZGBATT – Battery Status`. DID 번호는 문서에 없다.
  - SoH 정의가 불분명: 포럼 요약은 "새것일 때 기록한 최저 시동 전압 대비 현재 시동 최저 전압의 비율"이라 한다(용량 Ah 기반이 아닐 수 있음, 일부 차에서 0으로 표시). F30 스레드는 접근 차단(HTTP 402)으로 직접 읽지 못했다.
  - 딜러 진단은 SoH가 아닌 SoC만 보여 주는 경우가 많다. 진단 장비 업체 문서도 G20의 SoH %/Ah 지원 범위는 빈약하다.
- **DID 후보: 없음.** 16진수 DID는 어디서도 찾지 못했다. 번호를 추측해 코드에 넣지 않는다.
- **실차 확인 계획** (vLinker BM+ 도착 후, 읽기 전용 `22xxxx`만; VIN `22F190`·쓰기 금지):
  1. BMW 확장 주소(`ATSH6F1` + `ATCEA12`)가 응답하는지 먼저 확인(이전 어댑터는 전 DID 무응답). 이것이 열려야 오일/변속기 온도 같은 BMW 데이터도 열린다.
  2. 되면 기존 DID 스캔을 DME(0x12)에 돌려 응답하는 DID 목록을 만든다.
  3. 시동 전 / 크랭킹 직후 / 장거리 주행 후에 같은 DID를 읽어, SoC처럼 움직이는 값과 거의 변하지 않는 SoH 후보를 구분한다. 배터리 교체 전후 비교가 가장 확실하다.
  4. 값이 0이거나 용량 기반이 아니면 폐기한다.
- **대안 (BMW 데이터가 끝내 안 열릴 때)**: 매 시동의 최저 전압(시동 전압 강하) 추세 기록. 단점: 상대 지표(용량 %가 아님), 온도·충전 상태 영향이 큼, 크랭킹은 약 1초라 폴링 주기(쿼리당 약 180ms)로는 최저점을 놓칠 수 있고 크랭킹 중 ECU가 응답하지 않을 수 있음.
- 배터리 등록(교체 후 학습값 초기화)은 쓰기 작업이라 이 앱에서는 하지 않는다.

---

### 3-12. 대시보드를 메인 화면으로 (2026-12-21)
- **화면**: 시작 화면 = 대시보드. 상단 연결 칩(또는 \"Select adapter\" 배너) → 어댑터 시트(`ui/connection/AdapterSheet`, ModalBottomSheet: 연결/해제, \"Show all\"). ⋮ 메뉴 → Edit layout / Settings. Settings(`ui/settings/SettingsScreen`): Mock 스위치, Diagnostics & Log, OBD 테스트 콘솔, 버전. 기존 `ConnectionScreen`은 삭제.
- **폴링 조건** (`DashboardViewModel`): 화면이 보이고 **어댑터가 연결된 동안만** 폴링. `start()`는 링크 상태를 구독하고, `stop()`은 5초 유예 후 구독과 폴링을 멈춤(Settings 진입은 즉시).
  - `Disconnected`(사용자 해제)와 다른 어댑터 선택은 폴링을 즉시 취소 → 폴링의 자동 재연결이 사용자의 선택을 덮지 않음. 링크 오류(`Error`)는 기존대로 `Reconnecting`.
  - 스스로 멈춘 뒤(`Stopped`)에도 새로 연결하면 자동 재시작. Mock/실차 전환 후에는 새 세션을 따르고 이전 값은 지움.
- 테스트: 요구사항만 받은 별도 에이전트가 `DashboardViewModelTest`에 20건 추가. Mock으로 에뮬레이터에서 연결·교체·해제·모드 전환 확인. **실차 어댑터로는 미확인.**

---

### 3-13. 저장된 어댑터 자동 연결 (2026-12-21)
- **저장** (`data/settings/DataStoreConnectionSettingsRepository`, 레이아웃과 같은 `settings` 파일): Mock/실차 모드(기본 실차), Auto connect on/off(기본 켜짐), 마지막으로 연결에 성공한 실차 어댑터.
- **시도 시점** (`ConnectionViewModel`): 앱 실행, 백그라운드 복귀, 블루투스 권한 허용 직후, 실차 모드 전환. 화면 회전은 제외. 실차 모드 + 켜짐 + 저장 기기 + 권한이 있고, 연결/연결 중/대시보드 재연결 중이 아닐 때 `connect()` 한 번(내부 3회). 실패해도 반복하지 않음.
- **사용자 조작**: 시도 중 Disconnect로 취소, 다른 어댑터 선택 가능. 실차에서 Disconnect하면 직접 연결에 성공하거나 프로세스가 새로 시작될 때까지 자동 연결 안 함(`UserDisconnectFlag`, Application 소유).
- **Settings**: \"Auto connect\" 스위치와 저장된 어댑터 이름.
- 테스트: 요구사항만 받은 별도 에이전트가 48건 추가, 단위 테스트 340건 통과. 에뮬레이터에서 존재하지 않는 주소로 실행·복귀·회전·취소·재시작 확인. **실제 어댑터 연결 성공 → 저장 → 자동 연결은 미확인.**

---

### 3-14. OBD adapter 선택을 Settings로 이동 (2026-12-21)
3-12의 어댑터 시트(`AdapterSheet`)는 삭제.
- **선택 화면** (`ui/connection/AdapterPickerScreen`): Settings의 \"OBD adapter\" 항목(연결된 기기 이름 / 저장된 기기 / Not set) 또는 대시보드 칩·배너에서 연다. 목록, Refresh, Show all, 기기별 Connect, 상태/오류. Disconnect는 없음. 여기서 고른 기기가 연결되면 대시보드로 돌아감. 대시보드에서 열었을 때는 폴링을 유지(진행 중인 재연결을 끊지 않음).
- **대시보드** (`ui/dashboard/ConnectionActions`): 칩을 누르면 메뉴(Disconnect / Cancel / Connect to <기기> + Change OBD adapter…). 배너는 Retry/Connect + Change OBD adapter, 기기가 없으면 \"No OBD adapter set up.\" + Choose OBD adapter. (3-15에서 배너는 단순화됨)
- **재시도 대상** (`ConnectionViewModel.retryTarget`): 현재 모드에서 마지막으로 연결에 성공한 기기. 실차는 저장된 어댑터, Mock은 이번 실행에서 연결한 기기(저장 안 함). `retry()`는 수동 연결과 동일.
- **용어**: 화면 문구의 adapter → OBD adapter. recon 단계 이름(로그의 `STEP` 줄)도 `OBD adapter init/info/capability check`, `Restore OBD adapter`로 바뀜.
- 테스트: 요구사항만 받은 별도 에이전트가 `ConnectionActionsTest` 13건, `ConnectionViewModelTest` 21건 추가. 단위 테스트 375건 통과. 에뮬레이터에서 Mock 연결·해제·재연결·교체, 존재하지 않는 주소로 연결 중 Cancel·실패·Retry 표시 확인. **실차 어댑터로는 미확인.**
- **알려진 것(코드로 확인, 재현 안 함)**: 대시보드가 재연결 중일 때 Settings로 들어가면 폴링이 즉시 취소되어 링크 상태가 `Connecting`에 남을 수 있음(이번 변경 전부터). 대시보드 칩의 Cancel로 풀린다.

### 3-15. 연결 배너 단순화: 칩 메뉴와 겹치는 버튼 제거 (2026-12-22)
칩(상단 연결 상태 버튼)에 이미 메뉴가 있어, 배너는 그 상태에 맞는 동작 하나만 남기도록 좁힘 (`connectionBannerActions`).
- **연결 중(Connecting)**: 배너 없음. 칩의 스피너/텍스트로 충분.
- **실패(Error)**: 사유 메시지 + Retry 버튼만 (Change OBD adapter는 뺌).
- **끊김(Disconnected) + 재시도 대상 있음**: Connect 버튼만 (Change OBD adapter는 뺌).
- **재시도 대상 없음 / 연결됨 / 재연결 중**: 변경 없음.
- \"Change OBD adapter\"는 이제 칩 메뉴에서만 누를 수 있음.
- 테스트: 요구사항만 받은 별도 에이전트가 `ConnectionActionsTest`의 배너 테스트(req6/req7)를 새 요구사항에 맞춰 다시 작성(6건). 구현 전 3건이 의도한 이유로 실패하는 것 확인 후 구현. 단위 테스트 376건 통과. **에뮬레이터/실차 확인 전.**

### 3-16. 대시보드 화면 켜짐 유지 설정 (2026-12-22)
- **설정**: Settings의 "Keep screen on" 스위치(기본 꺼짐). `ConnectionSettings.keepScreenOn`, DataStore 키 `keep_screen_on`(Mock/Auto connect와 같은 `settings` 파일), `ConnectionViewModel.keepScreenOnEnabled` / `setKeepScreenOn()`.
- **적용** (`ui/common/KeepScreenOn.kt`의 `KeepScreenOnEffect`): 대시보드 화면에서만 `View.keepScreenOn`을 설정에 따라 켠다. Settings, OBD adapter 선택, 대시보드 편집, 진단 화면으로 가거나 앱이 백그라운드로 가면 해제.
- 테스트: 요구사항만 받은 별도 에이전트가 저장소 5건, ViewModel 13건 추가(구현 전 12건이 의도한 이유로 실패하는 것 확인). 단위 테스트 394건 통과. 에뮬레이터에서 `dumpsys power`의 WindowManager 웨이크락으로 확인: 켜면 대시보드에서만 잡히고 Settings/선택 화면/홈에서는 없음, 끄면 없음, 앱 재시작 후에도 설정 유지. **화면 적용(웨이크락)은 자동 테스트 없음.**

### 3-17. vLinker BM+ 첫 실차 로그와 BMW DID 스캔 확장 (2026-12-24 로그, 12-25 코드 / **스캔은 실차 확인 전**)
**1) 로그 결과** (`bimmerpulse-20261224-160910.log`, 16:18 정찰 248개 명령 전부 응답)
- 어댑터 `vLinker BM-Android`, `ATZ` → `ELM327 v2.2`, `ATDP` → `AUTO, ISO 15765-4 (CAN 11/500)`, `ATDPN` → `A6`.
- 6F1 확장 주소가 처음으로 응답: `22F186` → `0x10/0x12/0x18/0x40` 모두 `62 F1 86 01`. 클론에서는 전부 NO DATA였으므로 게이트웨이가 아니라 **클론이 원인**으로 보인다.
- 3-5의 B58 후보 DID 16개는 DME(`0x12`)가 전부 `7F 22 31`(모르는 DID).
- `0x18`의 `224300`은 7바이트 응답인데 첫 프레임만 도착 → 확장 주소용 flow control을 직접 정의해야 한다(ELM327 데이터시트 "Using CAN Extended Addresses": `ATFCSD`에 ECU 주소 바이트 포함).
- 4 PID 한 사이클 평균 516 ms(클론 973 ms). 연결 직후 첫 `0100`은 `UNABLE TO CONNECT`, 재시도는 성공.

**2) DID 후보: OBDb** (github.com/OBDb, CC BY-SA 4.0, **비공식·미검증**). 전부 `22` 읽기이며 write나 세션 변경은 필요 없는 것으로 적혀 있다.
| 값 | ECU | DID | OBDb 환산(미검증) |
| :--- | :--- | :--- | :--- |
| 엔진 오일 온도 | `0x18` | `DA25` | 16bit(signed) - 48 °C |
| 변속기 오일 온도 | `0x18` | `DA12` | 16bit - 48 °C |
| 타이어 FL/FR/RL/RR | `0x29` | `DC98/DC99/DC9A/DC9B` | 데이터 바이트 5-6: 압력 /1000 bar, 바이트 7: 온도 °F (2019년 이후) |
- `app/src/main/resources/bmw_known_dids.txt`: 2019-2024년식용 821개(ECU 13개). 하이브리드 전용 ECU와 주행거리·VIN은 제외. **배포 시**: 출처 표기와 동일 조건(CC BY-SA) 의무가 있고, OBDb는 제품 출시 전 연락을 요청한다.

**3) 코드**
- `BmwDidScanner`: ATZ 초기화 + `0100` 확인(최대 2회) → ECU별 `ATST64, ATH1, ATSH6F1, ATCEAxx, ATCRA6xx` + `ATFCSH6F1, ATFCSDxx300000, ATFCSM1` → `22xxxx`. 어떻게 끝나도 기본 주소로 복원. 주소 설정이 거부되면 중단, flow control만 거부되면 경고 후 계속.
- `BmwDidResponse`: 헤더 ON 응답 해석(다중 프레임 결합, 뒷부분이 없으면 incomplete, `7F 22 78` 처리).
- 이어하기: 대상·범위별 진행 상황을 `scan_progress` DataStore에 DID마다 저장. **마지막으로 실제 응답(긍정/부정)을 받은 DID 다음부터** 계속하므로 시동 OFF 구간의 NO DATA는 읽은 것으로 치지 않는다.
- 화이트리스트: `ATFCSH6F1`, `ATFCSM0/1`, `ATFCSD<알려진 ECU>300000`만 추가. `ATFCSD`는 버스에 나가는 바이트라 "계속 보내라" 한 가지로 고정.
- 테스트: 요구사항만 받은 별도 에이전트가 91건 추가(구현 전 81건 실패 확인). 단위 테스트 668건 통과. 에뮬레이터(Mock)에서 중지 → 강제 종료 → 이어하기 확인. Mock은 6F1 응답을 흉내 내지 않는다.
- **원버튼 BMW scan** (`Diagnostics & Log` 맨 위, `AutoScanPlan`): `Known BMW values`(821) → 변속기 `0x18` `DA00`-`DAFF`(256) → 섀시 `0x29` `DB00`-`DCFF`(512), 합계 1589. `Start` → `Stop` → `Resume` → `Complete`.
  - 중지·연결 끊김·앱 종료 뒤에는 멈춘 단계의 멈춘 위치부터. `Start over`는 확인 후 세 단계를 모두 지운다.
  - ECU가 연속 20번 무응답이면 `0100`으로 차를 확인해서, 차가 답하면 그 ECU의 남은 DID를 건너뛰고(읽은 것으로 계산), 차가 답하지 않으면 멈춘다.
  - 오일 온도·타이어 응답은 맨 위에 따로 표시. 수동 스캔은 아래 `Advanced` 영역으로 옮겼고 진행 상황은 같은 대상·범위끼리 공유한다.
  - 테스트 63건을 별도 에이전트가 추가(구현 전 52건 실패 확인). 단위 테스트 731건 통과. 에뮬레이터(Mock)에서 중지 → 강제 종료 → `Resume` → `Complete` → `Start over` 확인. Mock은 BMW 요청에 헤더 없이 답해서 모든 ECU가 "건너뜀"이 된다.
- **주행 중 스캔 차단** (`VehicleSpeed`): 차속(`010D`, 기본 주소)이 0이 아니거나 읽을 수 없으면 `BMW scan`, 수동 DID 스캔, `Auto recon`을 시작하지 않고, 도중에 그렇게 되면 멈춘다.
  - DID 스캔은 시작 전과 DID 20개마다, `Auto recon`은 단계마다 확인한다. 그래서 출발한 뒤에도 다음 확인 전까지는 요청이 나간다(DID 스캔은 최대 20개, recon은 진행 중인 단계가 끝날 때까지).
  - 수동 명령으로 직접 설정한 주소(`ATSH` 등)는 확인 뒤에 다시 보낸다. 단일 명령, `Supported PIDs`, 대시보드는 막지 않는다.
  - 테스트 51건을 별도 에이전트가 추가(구현 전 45건 실패 확인), 단위 테스트 782건 통과. 에뮬레이터(Mock은 항상 주행 중)에서 `BMW scan`과 `Auto recon`의 시작 거부 확인. **Mock에서는 이제 스캔을 실행할 수 없다.**

**4) 실차에서 확인할 것**: `BMW scan`의 `Start` → 위 표의 DID가 답하는지, 긴 응답이 끝까지 오는지, BimmerLink/iDrive 값을 Marker로 남겨 환산식 검증.

### 3-18. Android Auto 연동 (2026-12-23 ~ 12-25, **중단**)
- `sideload` flavor에 RPM 게이지 차 화면 시제품(커밋 `0726145`, `6fa5b70`, `123b880`). DHU + Mock에서 동작.
- 실차(12-24)에서는 Android Auto가 직접 설치한 앱을 거부했다(`PACKAGE_FAILED_ALL_CHECKS`). Google Play 경로 설치가 필요하다.
- 상세 기록·남은 일·재시작 방법: **[ANDROID_AUTO.md](ANDROID_AUTO.md)**

### 3-19. 주행 기록 저장·내보내기, 배터리 로그 (2026-12-25, 코드 완료 / **실차 확인 전**)
- Settings의 `Record drives`(기본 켬), 대시보드 메뉴의 `Drive history`(선택 → CSV/ZIP 내보내기, 삭제). 1분 미만 주행은 저장하지 않는다.
- 모든 값을 압축해 `drives.db`에 저장한다(`data/drive/`). 화면과 Android Auto는 같은 폴링을 공유한다(`data/polling/`).
- 화면이 꺼지거나 다른 앱을 써도 주행 중에는 계속 읽는다. RPM 0이 5분 이상이거나 차가 답하지 않으면 대기한다. 대기 중에는 전압과 관계없이 1·5·10·30초 간격으로 RPM을 한 번씩 확인하고, 그 뒤에는 30초마다 어댑터 전압을 보고 13V 이상일 때만 RPM을 확인한다. 13V 아래였다가 올라오면 바로 확인하고, 실패하면 1초 간격부터 다시 한다. 시동이 걸려 있거나 대시보드를 열면 계속 읽는다. 확인 중 읽은 RPM 0은 저장하지 않는다(이 차는 RPM 0에서도 14.8V라 주행이 끝나지 않게 된다). 응답 없는 차의 확인 한 번은 약 6초 걸린다(실차 로그).
- 진단 화면(Settings, Probe)을 여는 동안에는 백그라운드 읽기를 멈춘다.
- BimmerPulse 로그에 `battery` 줄을 1분마다 남긴다(`data/battery/`).
- Wake lock은 기록이 켜진 주행 내내 잡는다(최대 10시간).
- 주행 안의 시각은 첫 값의 시계 시각 + 단조 시계 경과 시간이다(주행 중 시계가 바뀌어도 값이 남는다).
- **실차에서 확인할 것**: 화면 꺼짐 상태의 기록, 휴대폰 배터리 사용량, 시동 시 13V 재개, 시동을 끄고 어댑터 근처에 있을 때 주행이 끝나는지.

### 3-20. 첫 BMW scan 실차 결과와 주행거리 기록 (2026-12-25, 코드 완료 / **주행거리는 실차 확인 전**)
**1) 실차 결과**
- `BMW scan` 1589개 전부 완료, DID 61개 응답. 차가 움직이면 멈추고 다시 시작하면 이어지는 것을 확인. 화면이 꺼진 상태의 주행 기록 저장도 확인.
- 타이어 압력(`0x29 DC98`-`DC9B`, 0부터 센 5-6번 바이트 /1000 bar)은 계기판과 일치. 온도(7번 바이트 °F)는 **확인 전**.
- `0x18 DA25` - 48 °C는 시동 직후 냉각수 온도와 비슷하게 시작해 올라갔다. 엔진 오일인지 변속기 오일인지는 **미확인**. `DA12`는 `7F 22 31`(미지원).
- `0x29`의 이력 DID(`DC96`, `DC97`, `DC9C`, `DC9D`, `DC9F`, `DCF1`-`DCF3`)에는 날짜와 주행거리로 보이는 값이 들어 있다.

**2) 주행거리** (사용자 결정으로 읽기 시작, VIN은 계속 읽지 않음)
- 주행 기록에 표준 `01A6`(4바이트, 0.1 km)을 시작할 때와 10주기마다 저장. CSV의 `odometer` 열, `Drive history`에 주행별 이동 거리(마지막 값 - 첫 값) 표시. 대시보드 게이지는 없다.
- 테스트 20건을 별도 에이전트가 추가(구현 전 21건 실패 확인), 단위 테스트 927건 통과.
- **실차에서 확인할 것**: `01A6` 값이 계기판 총 주행거리와 맞는지. 차는 `01A0` 응답(`04 04 00 00`)에서 `01A6`을 지원한다고 알렸다.
- **주행거리 후보 (확인 전)**: `18 DA23`의 4바이트 × 8 = km (공개 자료 OBDb의 저해상도 주행거리). 2026-12-25 로그의 값이 계기판과 비슷했다. 주행 기록의 `18:22DA23`과 `odometer` 열을 같은 시점의 계기판 값과 비교한다.

**3) 응답한 DID를 주행 중에 저장** (코드 완료 / **실차 확인 전**)
- 긍정 응답을 한 DID는 `scan_progress` DataStore에 따로 기억한다(`confirmed_dids`, 저장돼 있던 스캔 결과 포함, `Start over`로 지워지지 않음). BMW 스캔은 다시 묻지 않고 완료로 센다. 그래서 `Start over` 뒤의 결과 목록·개수·오일/타이어 표시에는 나오지 않는다.
- 주행 기록 중 2초마다 하나씩 읽어(`BmwDriveReader`) `18:22DA25` 같은 이름의 원시 바이트로 저장한다. 읽은 뒤 폴링 주소로 복원하고, 복원이 안 되면 어댑터를 다시 설정한다. 3번 연속 실패한 DID는 어댑터를 다시 설정할 때까지 뺀다.
- 읽지 않는 때: `Record drives` 꺼짐, `Settings`/`Diagnostics` 화면, Mock, RPM > 0을 아직 못 읽었거나 5분 넘게 0인 때. 주행 중에는 읽고, 새 DID를 찾는 스캔은 계속 막는다.
- 테스트 60건을 별도 에이전트가 추가(구현 전 53건 실패 확인), 단위 테스트 987건 통과. 옛 동작을 전제한 기존 테스트 5건의 기대값을 고쳤다. Mock에서는 읽지 않아 기기 확인은 하지 않았다.
- **실차에서 확인할 것**: DID 값이 CSV에 쌓이는지, 게이지가 끊기는 정도(추정: 2초마다 약 0.5초), 긴 이력 값이 끝까지 오는지.

### 3-21. BMW 값 읽기 빈도 조정 (2026-12-25, 코드 완료 / **실차 확인 전**)
3-20의 "2초마다 하나씩"은 게이지를 약 25% 시간 동안 멈추게 해서 바꿨다.
- 읽는 간격: 대시보드가 보이면 10초, 그 밖에는 2초에 하나. 5번에 한 번 이하로 읽는 느린 값이 있던 주기 바로 뒤에는 읽지 않는다. 때가 된 값이 없으면 읽지 않는다.
- DID별 주기: 오일 온도 후보(`18 DA25`) 1분, 타이어 4개 2분, 이력 값 8개는 다른 값을 모두 한 번 시도한 뒤 주행당 한 번, 나머지는 5분에서 시작해 값이 그대로면 최대 30분까지 두 배씩(바뀌면 5분). 새 주행이면 처음부터, 같은 주행의 재연결·새 폴링은 이어서.
- AT 명령: **(수정, 2026-12-26)** 처음엔 `ATST64`, `ATFCSM1`을 폴링이 끝날 때까지 켜 두었으나, 실차 로그(22:17)에서 일반 PID 응답이 57 ms → 135 ms로 느려져 게이지 한 바퀴가 약 0.8초가 됐다. 지금은 읽을 때마다 끝나는 즉시 `ATFCSM0`, `ATST32`와 일반 주소 복원을 보낸다(읽기가 2초/10초에 한 번이라 약 50 ms 추가). 이 명령이 거부되거나 응답이 없으면 어댑터를 다시 설정한다. 폴링 종료 시 정리는 남은 것이 있을 때만 보낸다.
- 고친 버그: 설정 명령에 응답이 한 번 없으면 BMW 값 저장이 계속 멈추던 것(이제 그 차례만 건너뜀, `?` 거부만 중단), 휴대폰 시계를 뒤로 돌리면 읽기가 멈추던 것(monotonic clock 사용).
- 테스트를 별도 에이전트가 먼저 작성(구현 전 43건, 추가 5건 실패 확인), 단위 테스트 1035건 통과.
- **실차 결과 (2026-12-25 22:17 주행)**: `ATST64`를 켜 둔 빌드에서 일반 PID 응답이 톱니 모양이었다. 약 20분마다 약 220 ms로 뛰고 서서히 약 85 ms까지 줄어든다(중앙값 135 ms, 이전 빌드는 계속 약 57 ms). 적응형 대기시간의 상한이 `ATST`라서로 추정하지만 확인 전이다. 그래서 읽기마다 `ATST32`/`ATFCSM0`로 되돌리게 바꿨다.
- **다음 주행에서 확인할 것**: 일반 PID 응답이 다시 약 60 ms로 평평한지(톱니가 없는지). 그래도 느리면 응답 개수 지정(`010C1`)이나 `ATAT2`를 검토한다. 긴 값이 끝까지 오는지.
- **주행거리 확인 (2026-12-25)**: `01A6`은 계기판과 0.1 km까지 같았다. `18 DA23` × 8은 계기판 값을 8 km 단위로 내린 값과 같았다.

### 3-22. BMW 값을 대시보드 게이지로 (2026-12-25, 코드 완료 / **실차 확인 전**)
- **게이지 5개 추가** (Edit layout의 "Add gauge" 맨 끝, 기본 레이아웃은 그대로): `OIL_TEMP`(`18 DA25`), `TIRE_FL/FR/RL/RR`(`29 DC98`~`DC9B`). `BmwValue`가 DID와 환산식을 가진다.
  - 타이어: 응답 데이터(62 DID 뒤)의 5·6번째 바이트(0부터) / 1000 bar. 3-20에서 계기판과 일치한 식.
  - 오일: 앞 두 바이트 부호 있는 16비트 − 48 °C. **환산식 미확인**(OBDb 표의 `16bit - 48`을 그대로 읽은 것), 게이지에 "Unchecked on car" 표시. 엔진 오일인지 변속기 오일인지도 미확인(3-20).
  - 표준 PID가 필요 없어서 BMW 게이지만 추가해도 폴링 명령·예상 RPM 간격은 그대로. 추가 비용 문구는 "Read from the BMW ECU about every 10-20 s".
- **읽기** (`BmwDriveReader`): 대시보드가 보이는 동안 레이아웃에 있는 BMW 값만 따로 읽는다. 오일 10초, 타이어 20초. 타이어는 같은 ECU(29)라 주소 설정 한 번에 4개를 연달아 읽는다(게이지가 멈추는 정도는 실차 확인 필요: 추정 오일 약 4%, 타이어 약 5%). 게이지 읽기는 일반 BMW 읽기(10초에 하나)를 대신하는 턴이고, 일반 읽기의 간격은 따로 센다.
  - `Record drives`가 꺼져 있어도 읽고(저장은 안 함), 진단 화면이 열려 있으면 읽지 않는다(`allowed`). 스캔으로 확인된 DID 목록에 없어도 읽는다. 대시보드가 안 보이면 기존 주기. 엔진이 돌고 있다고 판단될 때(RPM > 0)만 읽는다.
  - 읽기에 성공한 값만 갱신하고 실패하면 직전 값을 유지한다. 한 번도 못 읽었으면 게이지는 `--`. 같은 DID가 3번 연속 실패하면 어댑터를 다시 설정할 때까지 뺀다.
  - Mock에서는 BMW 요청을 보내지 않고 고정 값(오일 90 °C, 타이어 2.4~2.5 bar)을 보여 준다.
- **전달**: `VehicleRepositoryImpl`이 리더의 `values`를 `SensorMetrics.bmwValues`에 실어 보낸다. `PollSchedule.bmwValues` + `SharedPolling.wantedBmwValues()`(모든 구독자의 합집합)로 리더가 어떤 게이지가 보이는지 안다. `BimmerPulseApplication.dashboardBmwValues`가 저장된 레이아웃에서 값을 뽑아 대시보드 구독에 넣는다.
- 테스트 76건을 별도 에이전트가 먼저 작성(스텁으로 컴파일한 뒤 51건이 의도한 이유로 실패하는 것 확인). 구현 뒤 1건이 테스트 입력 오류(프레임이 빠진 응답이라고 했지만 실제로는 완전한 응답)로 실패해 입력만 고쳤다. 단위 테스트 1027건 통과(play), sideload 컴파일 확인. 기존 테스트 1건(`OIL_TEMP`를 모르는 게이지 예로 쓰던 것)은 이름만 바꿨다. **에뮬레이터/실차에서는 확인하지 않았다.**
- **실차에서 확인할 것**: 타이어 4개가 계기판과 맞는지, 20초마다 갱신되는지, 게이지가 끊기는 정도, 오일 값이 그럴듯한지(식 확인), 시동을 걸기 전에는 `--`인지.

### 3-23. 주행 그래프 화면 (2026-12-25, 코드 완료 / **화면은 기기에서 확인 전**)
- **목록** (`DriveHistoryScreen`): 행을 누르면 그래프가 열린다. 행마다 ⋮ 메뉴(`Export CSV`, `Delete`, 삭제는 확인 대화상자). 상단 `Select`로 선택 모드에 들어가면 기존처럼 체크박스와 하단 Export/Delete(여럿이면 ZIP). 선택 모드에서 Back은 모드만 닫는다.
- **그래프** (`DriveDetailScreen`, `DriveDetailViewModel`): 기록된 값마다 꺾은선 차트를 위에서 아래로 쌓고 x축은 주행 시작부터의 경과 시간. 차트를 누르거나 가로로 끌면 세로선이 모든 차트에 나타나고 차트마다 그 시점의 값을 보여 준다(손을 떼도 유지). 상단 바 ⋮ 메뉴에 `Export CSV`/`Delete`.
  - 느린 값(BMW 값, `everyNthCycle >= 10`)은 계단선. 차트마다 최소/평균/최대. 마지막 읽음이 `max(10 s, 샘플 간격 중앙값 x 3)`보다 오래되면 값 대신 `--`.
  - 계산은 `data/drive/DriveCharts.kt`(`buildDriveCharts`, `DriveChart.valueAt/downsample`). 줄여 그릴 때 구간별 최소/최대를 남긴다. 해석할 수 없는 신호(예: `18:22DA23`)는 차트가 없다. 차트 라이브러리 없이 `Canvas`.
  - 기록 중인 주행도 열 수 있고 샘플이 늘면 다시 그린다. 화면 전용 ViewModel 저장소라 닫으면 차트 데이터가 해제된다.
- **값이 없는 구간은 선을 그리지 않는다**: 이웃한 두 점의 간격이 `holdMs`(`valueAt`이 `--`를 내는 기준과 같음)보다 크면 선을 끊는다(`DriveChart.segments()`/`downsampledSegments()`). 계단선은 구간의 마지막 값을 `holdMs`까지만 이어 그린다. 테스트 18건을 별도 에이전트가 먼저 작성(스텁 상태에서 18건 실패 확인), 단위 테스트 1109건 통과.
- **BMW 값의 "값 없음" 하한**: BMW 값은 대시보드가 켜져 있으면 10~20초, 꺼져 있으면 60~120초마다 읽어 한 주행에 주기가 섞인다. 중앙값 기준만으로는 느린 구간이 "값 없음"으로 판정되어, `holdMs`에 하한(`DriveChart.minHoldMs`: 오일 90초, 타이어 180초 = 가장 느린 읽기 주기 x 1.5)을 두었다. 표준 PID는 그대로(10초). 테스트 21건을 별도 에이전트가 먼저 작성(구현 전 12건 실패 확인), 단위 테스트 1130건 통과.
- **대시보드와 같은 표시**: 차트의 이름·단위·"Unchecked on car" 표시는 대시보드 게이지(`GaugeSpecs`)와 같다(`DriveChartLabelsTest`가 비교, 새 게이지를 추가하면 매핑을 정하도록 강제). 연료 레일은 bar, 가동 시간은 분으로 환산. **Boost 차트**(`signal = "boost"`) = 흡기압 − 직전 기압(기압을 아직 못 읽은 흡기압 샘플은 제외). 흡기압은 "Intake pressure"(kPa) 차트로 따로 있고(Boost 바로 뒤), 기압(kPa)은 Boost 계산에만 쓰여 차트가 없다(CSV에는 그대로). 테스트 28건을 별도 에이전트가 먼저 작성(구현 전 20건 실패 확인). 구현 뒤 1건은 테스트 입력 오류(경과 시간 기준점)라 기대값만 고침. 단위 테스트 1158건 통과.
- 테스트 64건을 별도 에이전트가 먼저 작성(스텁으로 컴파일 후 63건 실패 확인), 구현 뒤 모두 통과. 단위 테스트 1091건 통과, sideload 컴파일 확인. Canvas 그리기·터치·화면 전환은 자동 테스트 없음.
- **선택 해제와 선택 모드 종료**: 그래프에서 세로선 근처(24dp 이내)를 한 번 누르면 선택이 풀린다(화면만, 자동 테스트 없음). 목록은 주행이 모두 사라지면 선택 모드를 자동으로 끝내고, 주행이 없으면 `startSelecting()`이 무시된다. 테스트 14건을 별도 에이전트가 먼저 작성(구현 전 6건 실패 확인), 단위 테스트 1173건 통과.
- **y축 눈금과 확대/이동**: 차트 왼쪽 위/아래에 최댓값/최솟값(평평하면 가운데에 하나). 두 손가락 핀치로 시간축을 확대/축소하고 두 손가락을 옮기면 이동(모든 차트가 같은 구간 공유, 최소 10초). 한 손가락 탭/끌기는 그대로, 확대 중에는 상단에 `Zoomed: a – b`와 `Show all`. 확대 구간은 `DriveDetailViewModel`(`zoom`/`pan`/`resetZoom`/`showRange`)이 들고, 기록 중인 주행이 늘어도 확대 구간은 유지되고 전체 보기면 끝을 따라간다. 회전하면 화면이 구간을 저장했다가 되돌린다. 테스트 37건을 별도 에이전트가 먼저 작성(스텁 상태에서 34건 실패 확인), 단위 테스트 1210건 통과. 핀치·그리기는 자동 테스트 없음.
- **Torque는 항상 기록**: 예전에는 대시보드 레이아웃에 Torque 게이지가 있을 때만 기록되어 화면을 끄고 기록한 주행에는 Torque 차트가 없었다. `RECORDING_SCHEDULE`에 `ACTUAL_TORQUE`(`0162`)를 2사이클마다 추가(부하와 같은 주기, 사이클당 질의 약 +0.5개). 테스트 2건을 먼저 추가해 실패 확인 뒤 구현, 단위 테스트 1212건 통과. 이 변경 이전에 기록한 주행(12-25 14:53)에는 Torque·BMW 값·주행거리계가 없다(그때는 리스트에 없었음).
- **확인할 것**: 실제 주행 기록으로 차트 모양, 터치 시 값 표시, 세로 스크롤과 가로 끌기가 충돌하지 않는지, 긴 주행(수천 샘플)의 반응 속도.

### 3-24. 주행거리·타이어 온도 게이지 (2026-12-26, 코드 완료 / **타이어 온도는 실차 확인 전**)
- Edit layout에 둘 다 없어서 추가했다("Add gauge" 맨 끝, 기본 레이아웃은 그대로): `ODOMETER`(`01A6`, 10사이클마다, 소수점 1자리와 천단위 쉼표 `23,456.7 km`), `TIRE_TEMP_FL/FR/RL/RR`(°C). `ObdCommand.DASHBOARD`에 `ODOMETER`가 들어가서 주행 차트에서 주행거리 차트가 기준토크(`0163`) 앞에 온다. 주행거리 차트도 "확인됨"으로 바꿈(3-21의 계기판 일치).
- 타이어 온도는 압력과 같은 응답(`29 DC98`~`DC9B`)의 7번 바이트(°F) → °C. 압력·온도 게이지가 같이 있어도 DID는 한 번만 읽고, 온도 게이지가 없는 타이어의 온도는 `values`에 넣지 않는다. 목(mock) 어댑터는 데모 값을 준다.
- **7번 바이트는 미확인**: 12-25 22:22 계기판 사진(앞 18/18, 뒤 16/16 °C, 38/38/38/37 psi)과 같은 시각 로그(`bimmerpulse-20261225-221714.log`, +307 s)를 대조하니 압력은 맞고(37.7/38.8/38.8/38.1 psi) 7번 바이트는 66/68/68/66(= 18.9/20/20/18.9 °C)이라 FL만 맞고 FR·RL·RR는 2~4도 어긋났다. 앞뒤 차이 패턴도 없다. 게이지에 "Unchecked on car" 표시. **다음 주행 직후** 네 타이어 온도가 서로 달라졌을 때 계기판 사진 + 같은 시각 로그로 바이트와 단위를 확정할 것.
- 테스트 71건을 별도 에이전트가 먼저 작성(스텁 상태에서 43건 실패 확인). 구현 뒤 리더의 "온도는 게이지가 요청했을 때만 `values`에" 한 건이 구현 오류라 구현을 고쳤다. 옛 요구를 박아 둔 기존 테스트(BMW 값 5개, `ODOMETER`는 대시보드 PID 아님, 차트 순서, 주행거리 차트 미확인)는 요구에 맞게 갱신. 단위 테스트 전부 통과, `assemblePlayDebug` 성공.

---

## 4. 현재 소스코드 구조
```
app/src/main/java/com/bimmerpulse/
 ├── BimmerPulseApplication.kt      # 데이터소스·세션·로거 단일 소유
 ├── MainActivity.kt                # 화면 전환(대시보드 / 대시보드 편집 / 설정 / OBD 어댑터 선택 / 진단), 권한 요청
 ├── domain/
 │    ├── model/                    # ConnectionState, BluetoothDeviceModel, SensorReading, SensorMetrics(부스트/토크 파생값), ObdCommand(CORE/EXTENDED/DASHBOARD), DashboardAlert(경고 규칙), DashboardLayout(GaugeId/GaugeStyle)
 │    ├── repository/               # BluetoothDataSource, VehicleRepository, DashboardLayoutRepository
 │    └── usecase/                  # ObserveVehicleMetricsUseCase, ConnectObdUseCase
 ├── data/
 │    ├── session/                  # ObdSession(직렬화·에코 매칭·점유), SessionUser, AdapterInit
 │    ├── datasource/               # Real, Mock, BluetoothTransport, ReadOnly, Logging
 │    ├── filter/                   # CommandWhitelistFilter
 │    ├── parser/                   # ObdProtocolParser, ObdResponseFramer
 │    ├── repository/               # VehicleRepositoryImpl
 │    ├── probe/                    # DidScanner(표준), BmwDidScanner/BmwDidResponse(6F1), KnownBmwDids, AutoScanPlan(원버튼 단계), VehicleSpeed(주행 중 차단), ScanModels(대상·진행 저장), ReconRunner/ReconScript
 │    ├── settings/                 # DataStoreDashboardLayoutRepository, DataStoreConnectionSettingsRepository, DataStoreScanProgressRepository
 │    └── logging/                  # ObdSessionLogger, LogArchiver
 └── ui/
      ├── common/                   # SessionMessages(세션 사용 중 안내), KeepScreenOn(화면 켜짐 유지)
      ├── connection/               # AdapterPickerScreen, ConnectionViewModel, UserDisconnectFlag
      ├── settings/                 # SettingsScreen
      ├── dashboard/                # DashboardScreen, DashboardViewModel, ConnectionActions, Gauges(ArcGauge/ValueTile), GaugeSpecs, DashboardEditorScreen/ViewModel
      └── probe/                    # ProbeScreen, ProbeViewModel, LogSharing
```
