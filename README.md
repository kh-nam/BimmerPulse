# 💓 BimmerPulse

BMW G-Series (M340i, 630i) 차량을 위한 안드로이드 OBD-II 실시간 모니터링 애플리케이션입니다.

## 📌 주요 문서
- [PRD (요구사항 정의서)](./PRD.md)
- [Architecture (시스템 설계서)](./ARCHITECTURE.md)
- [Progress & History (진행 현황 및 히스토리)](./PROGRESS.md)

## 🛠 주요 특징
1. **BMW G-Body 특화 데이터 모니터링**:
   - 엔진 RPM, 속도, 냉각수 온 (표준 OBD2)
   - 엔진 오일 온도, 변속기 오일 온도, 연료 온도 (BMW UDS)
   - 터보 부스트 압력, 4륜 TPMS 공기압/온도, 12V 배터리 전압
2. **Clean Architecture + MVI 패턴 적용**:
   - 하드웨어 통신과 UI의 완전한 분리
   - 100% Mock 통신 시뮬레이션 지원 (차 없이 방에서 개발 가능)
3. **안전한 Read-Only 필터**:
   - ECU 쓰기 명령 차단을 위한 Command Whitelist 적용

## 🚀 개발 로드맵 현황
- [x] **Step 1**: 프로젝트 스캐폴딩 & 블루투스(Mock/Real) 데이터 소스 및 연결 화면 구축 완료
- [x] **Step 2**: OBD 프로토콜 파서(Hex -> 수치), 응답 프레이머 및 Read-Only 화이트리스트 필터 구현 완료
- [x] **Step 3**: 쿼리 폴링(Polling) 루프, 자동 재연결 및 도메인 유스케이스 구현 완료
- [ ] **Step 4**: Jetpack Compose 실시간 계기판 UI 구현 및 차량 통합 검증 예정
