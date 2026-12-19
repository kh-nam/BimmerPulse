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
- **Share log** 버튼: 시스템 공유 시트(메일/메신저 등) 표시 — `FileProvider` 사용
- 로그 위치: `/sdcard/Android/data/com.bimmerpulse/files/logs/bimmerpulse-YYYYMMDD-HHMMSS.log` (`adb pull` 가능)
- 사용 어댑터: Wrx-mini2.1 (ELM327 V2.1 Bluetooth 클론 추정) — BMW 확장 주소 명령(`ATCEA` 등) 지원 여부는 첫 로그로 확인

**현장 절차**: 주차 + 시동 ON → 앱에서 Mock 스위치 OFF → 어댑터 연결 → Diagnostics & Log → `Init adapter` → `Supported PIDs` → (계기판/iDrive 값을 보며 Marker 기록) → 필요 시 DID 스캔 → `Share log`

---

## 4. 완료된 소스코드 구조 (Step 1)
```
/home/kihyung/work/BimmerPulse/
 ├── PRD.md
 ├── ARCHITECTURE.md
 ├── README.md
 ├── PROGRESS.md
 └── app/src/main/java/com/bimmerpulse/
      ├── BimmerPulseApplication.kt
      ├── MainActivity.kt
      ├── domain/
      │    ├── model/
      │    │    ├── ConnectionState.kt
      │    │    └── BluetoothDeviceModel.kt
      │    └── repository/
      │         └── BluetoothDataSource.kt
      ├── data/
      │    └── datasource/
      │         ├── MockBluetoothDataSourceImpl.kt
      │         └── RealBluetoothDataSourceImpl.kt
      └── ui/
           └── connection/
                ├── ConnectionViewModel.kt
                └── ConnectionScreen.kt
```
