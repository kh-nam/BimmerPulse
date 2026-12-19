# 📐 [Architecture] BimmerPulse Architecture Design

## 1. 아키텍처 개요
BimmerPulse 프로젝트는 **Clean Architecture**와 **MVI (Model-View-Intent / Unidirectional Data Flow)** 패턴을 채택하여 하드웨어 의존성을 완벽히 격리하고 테스트 가능성을 최우선으로 설계되었습니다.

---

## 2. 레이어 구조 (Layer Details)

```
app /
 ├── ui/                    # Presentation Layer (Jetpack Compose + ViewModel)
 │    ├── dashboard/        # 대시보드 화면 & 게이지 UI
 │    ├── connection/       # 블루투스 장치 선택 & 연결 화면
 │    └── components/       # 공통 Custom Gauge/Chart 컴포넌트
 │
 ├── domain/                # Domain Layer (Pure Kotlin - 의존성 0%)
 │    ├── model/            # SensorMetrics, ConnectionState, ObdCommand
 │    ├── repository/       # VehicleRepository (Interface), BluetoothDataSource (Interface)
 │    └── usecase/          # ObserveVehicleMetricsUseCase, ConnectObdUseCase
 │
 └── data/                  # Data Layer (Hardware & Protocol)
      ├── parser/           # ObdProtocolParser (Raw Hex -> Domain Model 계산)
      ├── datasource/       # RealBluetoothDataSourceImpl, MockBluetoothDataSourceImpl
      ├── filter/           # CommandWhitelistFilter (Read-Only 보장)
      └── repository/       # VehicleRepositoryImpl (Polling Loop & State Dispatcher)
```

---

## 3. 핵심 디자인 패턴 및 원칙

### ① 하드웨어 격리 (Hardware Decoupling)
`BluetoothDataSource` 인터페이스를 통해 실제 블루투스 통신(`RealBluetoothDataSourceImpl`)과 방 안에서 개발용으로 사용 가능한 `MockBluetoothDataSourceImpl`을 손쉽게 전환합니다.

### ② 안전한 읽기 전용 필터 (Command Whitelist Filter)
`CommandWhitelistFilter`를 Data Layer 최전방에 두어 `Mode 01`, `Mode 22`, `AT` 커맨드 이외의 쓰기/제어 패킷 전송을 원천 차단합니다.

### ③ 파서 유닛 테스트 (Pure Parser Unit Testing)
Hex 변환 파서(`ObdProtocolParser`)는 안드로이드 SDK 의존성이 없는 순수 Kotlin 코드로 구현되어 JUnit4를 통해 `41 0C 1A F8` -> `1726 RPM` 식의 검증을 빠르게 수행합니다.
