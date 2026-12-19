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
| **[2단계]** | **OBD 프로토콜 파서(Hex -> 수치) 및 Read-Only 화이트리스트 필터** | ⏳ 대기 (Next) | - 헥사 파서 및 변환 수식 구현<br>- 명령 화이트리스트 검증 |
| **[3단계]** | **센서 데이터 폴링(Polling) 루프 및 UseCase/Repository 도메인 로직** | ⏳ 대기 | - Coroutines Flow 폴링 제어 |
| **[4단계]** | **Jetpack Compose 실시간 계기판(대시보드) UI 및 차량 실기기 검증** | ⏳ 대기 | - 게이지 UI 및 경고 시스템 |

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
