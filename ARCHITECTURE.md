# 📐 [Architecture] BimmerPulse Architecture Design

## 1. 아키텍처 개요
BimmerPulse 프로젝트는 **Clean Architecture**와 **MVI (Model-View-Intent / Unidirectional Data Flow)** 패턴을 채택하여 하드웨어 의존성을 완벽히 격리하고 테스트 가능성을 최우선으로 설계되었습니다.

---

## 2. 레이어 구조 (Layer Details)

```
app /
 ├── BimmerPulseApplication # 프로세스 단위 단일 객체 소유 (데이터소스, ObdSession, 로거, appScope)
 ├── ui/                    # Presentation Layer (Jetpack Compose + ViewModel)
 │    ├── connection/       # 블루투스 장치 선택 & 연결 화면
 │    ├── probe/            # 진단 & 로그 화면 (명령 입력, DID 스캔, 마커, 로그 공유)
 │    ├── dashboard/        # (Step 4) 대시보드 화면 & 게이지 UI
 │    └── components/       # (Step 4) 공통 Custom Gauge/Chart 컴포넌트
 │
 ├── domain/                # Domain Layer (Pure Kotlin)
 │    ├── model/            # SensorMetrics, SensorReading, ObdParseResult, ConnectionState, ObdCommand
 │    ├── repository/       # VehicleRepository, BluetoothDataSource (Interface)
 │    └── usecase/          # ObserveVehicleMetricsUseCase, ConnectObdUseCase
 │
 └── data/                  # Data Layer (Hardware & Protocol)
      ├── session/          # ObdSession (명령 직렬화 + 에코 매칭), AdapterInit (초기화 명령/프로토콜)
      ├── datasource/       # Real (SPP) / Mock, BluetoothTransport, ReadOnly·Logging 데코레이터
      ├── filter/           # CommandWhitelistFilter (Read-Only 보장)
      ├── parser/           # ObdProtocolParser (Hex -> 수치), ObdResponseFramer ('>' 기준 응답 조립)
      ├── repository/       # VehicleRepositoryImpl (폴링 루프, 재연결, 시동 꺼짐 감지)
      ├── probe/            # DidScanner (Mode 22 범위 탐색), ReconScript/ReconRunner (자동 정찰), SupportedPids (지원 PID 비트마스크 해석)
      └── logging/          # ObdSessionLogger (TX/RX 파일 기록), LogArchiver (zip)
```

### 명령 경로 (모든 화면·폴링 공통)
```
ViewModel / Repository
   └─> ObdSession            한 번에 한 명령, 에코로 응답 매칭 (늦게 온 응답 폐기)
        └─> ReadOnly         화이트리스트 검사 (위반 시 ForbiddenCommandException)
             └─> Logging     실제로 송신된 TX / 수신 RX / 상태 변화를 파일에 기록
                  └─> Real (BluetoothTransport: RFCOMM)  또는  Mock
```
데이터소스와 세션은 `BimmerPulseApplication`이 하나씩만 만들고, 액티비티가 완전히 종료될 때(`ConnectionViewModel.onCleared`) 연결을 해제한다.

---

## 3. 핵심 디자인 패턴 및 원칙

### ① 하드웨어 격리 (Hardware Decoupling)
`BluetoothDataSource` 인터페이스를 통해 실제 블루투스 통신(`RealBluetoothDataSourceImpl`)과 방 안에서 개발용으로 사용 가능한 `MockBluetoothDataSourceImpl`을 손쉽게 전환합니다. Real은 다시 `BluetoothTransport`/`ObdLink`로 Android API와 분리되어, 연결·끊김 경합까지 JVM 단위 테스트로 검증합니다.

### ② 안전한 읽기 전용 필터 (Command Whitelist Filter)
`CommandWhitelistFilter`가 `Mode 01`, `Mode 22`와 **허용 목록에 있는 AT 명령만** 통과시킵니다. AT 명령은 차단 목록이 아닌 허용 목록으로 관리합니다. `ATCAF0`(포맷 끄기)는 데이터 바이트를 원시 CAN 프레임으로 보내므로 `0104`가 "고장코드 삭제"가 되는 우회 경로가 되기 때문입니다. `ATWM`, `ATPP`, `ATBRD/BRT`, `ATMA`도 차단합니다.

### ③ 단일 명령 세션 (ObdSession)
ELM327은 요청-응답을 순서로만 짝짓기 때문에, 모든 소비자(연결 화면 콘솔, 진단 화면, 폴링)는 같은 `ObdSession`을 통해 명령을 보냅니다. 에코(ATE1)를 켜서 응답 첫 줄로 명령을 확인하고, 타임아웃된 명령의 늦은 응답은 버립니다.

### ④ 파서 유닛 테스트 (Pure Parser Unit Testing)
Hex 변환 파서(`ObdProtocolParser`)는 안드로이드 SDK 의존성이 없는 순수 Kotlin 코드로 구현되어 JUnit4를 통해 `41 0C 1A F8` -> `1726 RPM` 식의 검증을 빠르게 수행합니다.
