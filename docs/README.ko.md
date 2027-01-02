# SIM Pilot

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/sim-pilot?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/sim-pilot/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/sim-pilot/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/sim-pilot/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/sim-pilot?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/sim-pilot/releases/latest)
![One UI 7, 8, 9](https://img.shields.io/badge/One_UI-7%20%7C%208%20%7C%209-6750a4?style=flat-square)

[日本語](../README.md) | [English](../README.en.md) | **한국어** | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [Русский](README.ru.md) | [Português (BR)](README.pt-BR.md) | [Bahasa Indonesia](README.id.md) | [Türkçe](README.tr.md) | [Español](README.es.md)

듀얼 SIM 기기에서 모바일 데이터, 통화, 문자 메시지의 기본 SIM을 각각 따로 관리하는 앱입니다. 신호 세기와 통신 품질을 비교해 데이터 SIM을 자동으로 전환할 수 있습니다.

## 기기 부팅 시 자동 시작

**설정**의 **기기를 켜면 자동으로 시작**은 기본으로 켜져 있습니다. 이미 꺼 둔 경우에는 그 설정이 유지됩니다. 기기가 부팅된 뒤에는 활성화해 둔 모니터링과 Wi-Fi 복귀 기능만 다시 시작하며, 각 기능의 스위치, 권한, 잠금 화면 제한은 변경하지 않습니다. 자동 시작이 꺼져 있어도 앱을 열면 이러한 기능을 다시 시작할 수 있습니다.

## 주요 기능

- 수동 전환과 통신 품질이 저하되었을 때의 자동 전환.
- Wi-Fi 연결 시 데이터, 통화, 문자 메시지별로 복귀할 기본 SIM 지정.
- SIM별 신호, 셀, 통신 품질 정보 표시(Android 16 및 One UI 7/8/9 환경의 `SignalStrength` 폴백 조회 지원 포함).
- 월간 요금제, 기간 지정, 복수 충전(토핑), 수동 잔여량 입력을 지원하는 데이터 요금제 관리.
- 통화 중 전환 억제, 연속 판정, 쿨다운, 히스테리시스, 핑퐁 방지, 후보별 백오프, 수동 전환 후 일시 유지.
- 일시 전환 전에 통신 품질을 확인해 신호 막대만 잠깐 낮아진 경우의 불필요한 전환을 방지합니다. OS의 네트워크 검증 결과 반영이 지연될 때는 멈추지 않는 제한된 프로브로 실제 통신을 수행해 연결 상태를 직접 확인합니다.
- 속도 측정 시 충분한 데이터가 확보되면 초기 연결 대기 시간을 제외한 정상 전송 구간의 속도를 우선합니다.
- **절전 모드(5G 오토 방식 자동 4G 제어)**: Shizuku / Sui를 통해 Android의 `ALLOWED_NETWORK_TYPES_REASON_POWER`만 사용하여 사용자의 기본 네트워크 설정(`REASON_USER`)을 덮어쓰지 않고 Wi-Fi 연결, 화면 꺼짐(15초 유예), 고속 이동(셀 전환 빈도 감지 및 3분 유지), 배터리 부족(20% 이하 / 25% 복귀 또는 충전 시 해제) 상황에서 5G NR을 자동 제한·복원합니다(대상 SIM 선택, 통화 중 보호, 자동 복원 지원).
- 배터리 및 데이터 사용량 최적화: 화면이 꺼진 동안 모니터링 중지, 자동 전환이 꺼진 상태(Wi-Fi 복귀 전용)에서 불필요한 깨우기 억제, 절전 모드 및 고속 이동 중 정기 속도 측정·후보 SIM 점검·무선 스캔 간격 완화, 안정적인 Wi-Fi 연결 시 5분 간격 대기 및 Wi-Fi 연결 중 셀룰러 트리거 억제, 기기 재부팅·앱 업데이트 후 자동 재개.
- 기기 내부에 저장된 진단 로그 조회 및 내보내기.
- **홈**, **무선**, **설정**의 3개 화면은 Jetpack Compose와 Material 3로 구성되어 있습니다. **설정**의 **Material You**(기본 켜짐)를 통해 Dynamic Color로 배경화면 색상에 맞춘 테마 색상을 적용하며, 끄면 기본 파란색 테마로 돌아갑니다.
- **설정** → **라이선스**에서 SIM Pilot 본체와 오픈소스 라이브러리를 한데 모은 전체 화면 목록을 열 수 있습니다. 이름, 라이선스, ID로 검색할 수 있으며 상세 화면에서 라이선스 전문을 읽거나 클립보드에 복사할 수 있습니다.
- **10개 언어 완전 지원**: 일본어, 영어, 한국어, 중국어(간체), 중국어(번체), 러시아어, 포르투갈어(브라질), 인도네시아어, 튀르키예어, 스페인어를 지원하며 Android 13 이상의 앱별 언어 설정(`locales_config.xml`)에 대응합니다.

## 지원 환경 및 초기 설정

Android 12(API 31) 이상이 탑재된 `arm64-v8a` 지원 DSDV 기기와 Shizuku 또는 Shizuku Plus가 필요합니다. Android 16 및 One UI 7/8/9 환경도 지원하며, 기기에서 호환되는 전환 방식을 감지한 기능만 활성화합니다.

안정 버전 `v1.12.2`의 타깃 SDK는 API 37입니다. 릴리스 APK는 R8 코드 축소와 미사용 리소스 제거를 적용하고, 지원하는 10개 로캘(`en`, `ja`, `ko`, `zh-CN`, `zh-TW`, `ru`, `pt-BR`, `id`, `tr`, `es`)만 포함해 앱 용량을 줄였습니다.

1. [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 또는 [GitHub Releases](https://github.com/OneUI-Mods/sim-pilot/releases/latest)에서 배포 APK를 설치합니다.
2. Shizuku를 실행하고 SIM Pilot의 접근 권한을 허용합니다.
3. 전화 및 위치 권한을 허용하고, 필요에 따라 배터리 최적화 대상에서 제외합니다.
4. **설정**에서 품질 판정 기준, Wi-Fi 연결 시 동작, 데이터 요금제를 확인합니다.
5. **데이터 SIM 자동 전환**을 켭니다.

## 데이터 사용량 및 제한 사항

품질 측정에는 네트워크 데이터가 사용됩니다. Wi-Fi 연결 중에는 자동 장애 조치와 셀룰러 트리거를 중지하며, 화면이 꺼져 있는 동안에는 모니터링과 통신 측정을 멈춥니다. 전환이나 비교 과정에서 통신이 잠시 끊길 수 있습니다. 통화 중 전환은 억제하지만 모든 통신 앱의 끊김 없는 동작을 보장하는 기능은 아닙니다.

잔여 데이터 집계에는 OS 측 지연이 발생할 수 있습니다. 요금 청구와 정확한 잔여량은 통신사 안내를 확인하고, 필요하면 수동 잔여량 입력 기능을 사용하세요. 자동 복귀가 켜져 있어도 Shizuku가 실행될 때까지는 전환을 대기합니다.

## 개인정보 및 중지 방법

진단 로그는 기기 내부에만 저장되며 전화번호, ICCID, IMEI는 기록하지 않습니다. 다만 회선 이름, 신호 수치, 셀 식별 정보, 데이터 사용량, 전환 이력이 포함되므로 로그를 공유하기 전에 내용을 확인하세요. 연결 확인에는 Android 연결 확인 엔드포인트를, 속도 측정에는 Cloudflare Speed Test를 사용합니다.

자동 전환을 중지하려면 스위치를 끄세요. 필요한 경우 데이터, 통화, 문자 메시지의 기본 SIM을 수동으로 되돌립니다.

## 개발자 안내 및 라이선스

빌드 절차, 내부 구조, 검증 방법은 [개발자 가이드(일본어)](development.md)를, 사용 도구 버전은 [빌드 환경](build-environment.md)을 참고하세요. 문제 제보는 기기 모델, OS 및 대상 앱 버전, 재현 절차와 함께 [Issues](https://github.com/OneUI-Mods/sim-pilot/issues)에 등록해 주세요.

SIM Pilot 본체는 [LICENSE](../LICENSE)에 명시된 대로 **All rights reserved**입니다. 저장소가 공개되어 있더라도 재배포 권한을 부여하는 것은 아닙니다. 서드파티 구성 요소는 [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)를 참고하세요.

[OneUI Mods 앱 목록](https://github.com/OneUI-Mods)

## 개발 후원하기

이 프로젝트가 도움이 되었다면 [GitHub Sponsors](https://github.com/sponsors/ryuya0124)를 통해 개발을 후원해 주세요.

[![개발 후원하기](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
