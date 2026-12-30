# MyAlbum

내 사진과 음악으로 채우는 디지털 액자 / 전자앨범 앱입니다. 내장 사진·내장 BGM 없이, 기기에 있는 사진·음악과 Google Photos, YouTube로 화면을 구성합니다.

- **버전**: v2.0.6
- **플랫폼**: Android 태블릿(APK), Windows 포터블(EXE)
- **제작**: 기쁜날의왈츠

## 다운로드

APK와 Windows EXE는 이 저장소의 **Releases**에서 받을 수 있습니다.

- Android: `MyAlbum_v2.0.6_Android.apk` 설치
- Windows: `MyAlbum_v2.0.6_Windows.exe` 실행 (설치 불필요한 포터블)
- Windows 설치형: `MyAlbum_v2.0.6_Windows_Setup.exe` 설치 (바로가기 생성, 설치 경로 선택 가능)

## 주요 기능

- **폴더 단위 가져오기**: 사진 폴더를 통째로 골라 한 번에 가져옵니다. Android에서는 25장씩 끊어 변환하며 넣기 때문에 수천 장을 넣어도 앱이 튕기지 않습니다. 변환 규격은 최대변 1280px입니다.
  - 갤럭시 탭 S3(Android 9, RAM 4GB)에서 폴더로 **1,944장** 가져오기와 홈 슬라이드쇼 표시를 실기기로 확인했습니다.
  - Windows에서도 같은 폴더 가져오기를 지원합니다(원본 복사 방식).
- **슬라이드쇼**: 페이드 전환, 셔플(중복 없이 한 바퀴), 화면 꺼짐 방지
- **전체화면**: 홈 우측 상단 버튼으로 액자 모드 전환 (ESC 해제, F11 전환)
- **시계·날씨**: 기본 Open-Meteo, 고급 설정에서 기상청 API 사용 가능
- **BGM**: 기기 음악 파일 재생, 볼륨 조절
- **탭 구성**: 홈 / 구글포토 / 유튜브 / 설정
- **커스텀 로고**: 로고 이미지와 위치를 취향대로 바꿀 수 있습니다.
- 사진·음악 초기화 분리, 개수 표시 확인 창
- **업데이트 확인**: 실행 시 자동 확인 + 설정 앱 정보 버튼. 새 버전이 있으면 알리고, Windows 설치형은 설치 파일을 자동 다운로드해 실행하고, 포터블은 새 파일을 다운로드 폴더로 받으며, Android는 APK를 받아 설치 화면까지 엽니다(실패 시 릴리즈 페이지로 안내)

## 구조

웹 본체 하나(`www/index.html`)를 두 플랫폼이 공유합니다.

| 경로 | 내용 |
|---|---|
| `www/` | 웹 본체 (단일 `index.html`) |
| `android/` | Capacitor Android 프로젝트, 네이티브 플러그인·가져오기 엔진(Kotlin) |
| `win/` | Electron 메인/프리로드 (Windows 포터블) |
| `manual/` | APK 수동 빌드 파이프라인 스크립트 |
| `BUILD-NOTES.md` | 빌드 기록과 만난 오류·수정 내역 |

## 빌드 방법 요약

- **Android**: Capacitor 기반. Gradle을 쓸 수 없는 환경에서는 `manual/build-apk.sh`의 수동 파이프라인(aapt2 → javac → kotlinc → d8 → zipalign → apksigner)으로 조립합니다. 의존성은 `manual/resolve_deps2.py`로 해결합니다.
- **Windows**: Electron + electron-builder 포터블로 빌드하고, 설치형은 `win/installer.nsi`를 makensis로 조립합니다(electron-builder NSIS 타깃은 Linux에서 wine 필요).
- 서명 키스토어와 비밀번호는 저장소에 포함하지 않습니다. 직접 빌드할 때는 본인 키스토어를 준비하세요.

## 참고

- 대량 사진은 다중 선택보다 **폴더로 추가**를 권장합니다. 수천 개를 한 번에 선택하면 운영체제가 선택 결과를 전달하는 단계에서 막힐 수 있습니다.
- 구형 기기(Android 9 등)에서는 변환 결과를 JPEG로 저장해 표시 호환성을 확보합니다.
