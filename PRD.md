# 📄 [PRD] BMW OBD Sensor Monitor - BimmerPulse

## 1. 프로젝트 개요 (Project Overview)
- **프로젝트 명**: BimmerPulse
- **패키지 명**: `com.bimmerpulse`
- **목적**: BMW G-Series 차량(M340i, 630i)의 OBD-II 단자에 블루투스로 연동하여 주요 엔진/변속기/TPMS 센서 수치를 실시간 모니터링하는 읽기 전용(Read-Only) 안드로이드 앱 개발.
- **대상 차종**: 
  - BMW M340i (G20, B58 3.0L 터보 엔진)
  - BMW 630i (G32, B48/B58 터보 엔진)
- **지원 어댑터**: ELM327 / OBDLink / Vgate (Bluetooth SPP / BLE)
- **개발 아키텍처**: Clean Architecture + MVI + Jetpack Compose + Mock Simulation

---

## 2. 기능 요구사항 (Functional Requirements)

### F-1. 실시간 모니터링 센서 목록 (Target PIDs)

| 번호 | 센서 항목 | 단위 | 통신 방식 | 설명 |
| :--- | :--- | :--- | :--- | :--- |
| 1 | **엔진 RPM** | RPM | 표준 OBD2 (Mode 01 PID 0C) | 엔진 회전수 |
| 2 | **차량 속도** | km/h | 표준 OBD2 (Mode 01 PID 0D) | 주행 속도 |
| 3 | **냉각수 온도** | °C | 표준 OBD2 (Mode 01 PID 05) | 라디에이터 및 엔진 냉각수 온도 |
| 4 | **엔진 오일 온도** | °C | BMW UDS (Mode 22) | B48/B58 엔진 오일 온도 |
| 5 | **변속기 오일 온도** | °C | BMW UDS (Mode 22) | ZF 8단 변속기(미션) 오일 온도 |
| 6 | **연료 온도** | °C | 표준 / BMW UDS | 연료 계통 및 고압 펌프 온도 |
| 7 | **부스트 압력 (Boost)** | bar / psi | BMW UDS (Mode 22) | 터보차저 과급 압력 |
| 8 | **TPMS (4륜 공기압 & 온도)** | bar & °C | BMW UDS (Mode 22) | FL, FR, RL, RR 4륜 독립 모니터링 |
| 9 | **12V 배터리 전압** | V | 표준 / UDS | 메인 배터리 전압 |

### F-2. 블루투스 연결 및 모드 관리
- 블루투스 장치 검색, 페어링 및 연결/해제 기능.
- **모드 전환 토글 (개발용)**:
  - `Real Hardware Mode`: 실제 차량 OBD 어댑터 연동.
  - `Mock Simulation Mode`: 차 없이 방에서 테스트할 수 있는 가짜 데이터 스트림 생성 모드.
- **연결 상태 관리**: `DISCONNECTED`, `CONNECTING`, `CONNECTED`, `ERROR`.

### F-3. 안전성 및 보안 (Read-Only Guarantee)
- **Command Whitelist Filter**: `01`, `22`, `AT` 읽기 전용 명령만 송신 허용.
- ECU 메모리 수정/제어 명령(`2E`, `2F` 등) 전송 시 차단 및 예외 처리.

### F-4. 대시보드 UI (Jetpack Compose)
- 디지털 & 아날로그 게이지 렌더링.
- **이상 온/습도 경고 시스템**:
  - 변속기 오일 온도 110°C 초과 시 주황색/빨간색 경고 표시.
  - 냉각수 및 엔진 오일 온도 이상 시 시각적 경고.

---

## 3. 비기능 요구사항 (Non-Functional Requirements)

- **N-1. 데이터 폴링 인터벌**: 센서 데이터 갱신 주기 100ms~200ms (초당 5~10회 UI 업데이트).
- **N-2. 예외 처리**: 블루투스 끊김 시 자동 재연결 시도(최대 3회), 차량 시동 꺼짐 감지 시 쿼리 중단.
- **N-3. 테스트 보장성**: 순수 Kotlin 기반 파서 모듈 100% 단위 테스트(Unit Test) 작성.
