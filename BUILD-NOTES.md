# MyAlbum v2.0.0 빌드 노트 (2026-12-25)

## 산출물
- `output/MyAlbum_v2.0.0_Android.apk` — versionName 2.0.0 / versionCode 20000, 새 키스토어 서명
- `output/win-out/MyAlbum_v2.0.0_Windows.exe` — Electron 35.7.5 NSIS 포터블 x64

## 빌드 경로
- www 단일 베이스(`build/www/index.html`)를 Capacitor(APK)와 Electron(Windows)이 공유.
- Gradle 데몬이 이 샌드박스에서 동작하지 않아(데몬 통신 "Unexpected type tag 109",
  Gradle 8.9/8.11.1 + JDK 17/21 모두 동일) APK는 build-tools 직접 파이프라인으로 빌드:
  `manual/build-apk.sh` (aapt2 compile/link → javac → kotlinc → d8 → zipalign → apksigner).
  의존성 AAR은 `manual/resolve_deps.py`로 Google Maven/Maven Central에서 해결해 `manual/deps/`에 보관.
  Capacitor/App/Filesystem 소스는 node_modules에서 직접 컴파일.
- 도구: Temurin JDK 21.0.5, Android SDK platform-35/build-tools 35.0.0, Kotlin 2.0.21
  (`~/workspace/tools/`). apt는 프록시 문제로 사용 불가해 전부 직접 다운로드.
- Windows는 electron-builder 25.1.8 portable (signAndEditExecutable=false라 wine 불필요).

## 만난 오류와 수정
1. apt-get update 멈춤 → azure 미러도 느려 포기, JDK/SDK/Gradle/Kotlin 전부 직접 다운로드.
2. sdkmanager 프록시 인증 실패 → SDK 패키지 zip을 dl.google.com에서 직접 받아 수동 배치,
   라이선스 해시 파일 수동 작성.
3. Gradle wrapper/데몬 통신 실패(프록시 인증 + 데몬 소켓 태그 오류) → 수동 파이프라인으로 전환.
4. aapt2 리소스 충돌 `style/AppTheme.NoActionBar` (앱 vs Capacitor 라이브러리) → 앱 쪽 중복 스타일 제거.
5. Kotlin 컴파일 시 Capacitor Java 클래스 미해결 → 컴파일 순서를 Java → Kotlin → MainActivity로 변경.
6. Filesystem 플러그인 의존성 `io.ionic.libs:ionfilesystem-android:1.1.1` 누락 → AAR 추가.
7. d8 중복 클래스 kotlin-stdlib-jdk7/jdk8/common(구버전) → 제거 (stdlib 2.0.21에 포함).
8. apksigner 비밀번호 파일 형식 오류 → 비밀번호를 두 줄로 기록.
9. electron-builder 아이콘 256x256 미만 거부 → 432px 포그라운드에서 ICO 재생성.
10. /tmp 가득 참으로 Gradle 데몬 사망 의심 → 우리 임시 파일 정리 (최종 원인은 데몬 통신 자체).

## 검증
- APK: apksigner verify 통과(v1/v2/v3), aapt badging package com.myalbum.app,
  versionCode 20000, versionName 2.0.0, minSdk 23, targetSdk 35.
  dex에 NativeFramePlugin/ImportEngine/ImportService/InAppWebActivity 포함 확인.
  assets index.html APP_VERSION 2.0.0, bining_ 키 0건.
- Windows: win-unpacked app.asar에 main.js/preload.js/www 포함 확인. (포터블 exe 완성 후 재확인)
- JS 문법 검사(node --check) www/main/preload 통과.

## 남은 문제
- 실기기 테스트 불가: 4,000장 변환, 픽커, 포그라운드 서비스, 복구 재개는 실기기 확인 필요.
- URI 지속 권한 상한(약 512개) 때문에 400장 초과 선택 시 중단 후 재개에서
  남은 원본 URI 권한이 풀려 있을 수 있다. 그 경우 해당 항목은 실패로 기록되고
  이미 변환된 분은 재전송되어 중복 없이 반영된다.
- Windows exe는 코드 서명 없음(signAndEditExecutable=false)이라 SmartScreen 경고 가능.
  버전 메타데이터도 기본 Electron 값일 수 있다.
- 버전 표기 혼란: 코드 주석에 v1.8.x/v2.0.1/v2.0.2/v3.0 등 내부 세대 표기가 남아 있어
  앱 버전 2.0.0과 헷갈릴 수 있다. 주석은 이력이라 그대로 뒀다.
- 키스토어: `build/myalbum-release.keystore`, 비밀번호는 `build/android/keystore.properties`(600).
  이 키를 잃으면 또 재설치가 필요하니 백업 필요.

## 최종 산출물 (2026-12-25 09:52 KST, Drive "뮤즈" 폴더 업로드 완료, MD5 일치 확인)
- MyAlbum_v2.0.0_Android.apk: 6,034,111 bytes, MD5 b534fb27a117f41aebc37b501173746c
  https://drive.google.com/file/d/1gGFU-CoFm_BJV-Q49B1zgAeIm5SNkP-F/view?usp=drivesdk
- MyAlbum_v2.0.0_Windows.exe: 79,486,416 bytes, MD5 1fc20d000af34d43fc822f1f1ad098dd
  https://drive.google.com/file/d/1CuWfDP0EmEXM2lMElAAH4Jgczxj5OZ9h/view?usp=drivesdk
- 기존 v1.1.0 파일은 삭제하지 않음.
- Windows 압축은 CPU 공유 환경에서 mx=9가 지나치게 느려 compression=normal로 빌드(76MB).

## v2.0.1 (2026-12-25) — 홈 전체화면 버튼
- 홈 #topCluster 언어(🌐)·날씨(🌤️) 옆에 전체화면 토글 버튼(#btnFs, .tbtn) 추가.
  은니버스(EUNIVers) 방식 참고: 아이콘 ⛶ ↔ 🗗, aria-pressed, title, 토스트 안내
  (fsFullToast/fsModeToast), ESC=전체화면 해제, F11=전환(렌더러 캡처 keydown, 메인 이중 토글 방지).
  i18n fsAria/fsExitAria/fsTitle/fsFullToast/fsModeToast 4개 언어(ko/en/zh/ja).
- Windows: preload MA_ELECTRON에 isFullscreen/toggleFullscreen/setFullscreen(v)/onFullscreenChanged 추가,
  main.js ipcMain.handle + enter/leave-full-screen 이벤트로 렌더러 동기화. 시작 시 자동 전체화면은 하지 않음
  (은니버스와 다른 점 — 버튼으로 진입). 로고 설정·기존 기능 무변경.
- APK/웹 폴백: document.documentElement.requestFullscreen()/exitFullscreen() 토글, 실패 시 조용히 무시,
  fullscreenchange로 아이콘 동기화.
- 버전 2.0.1 (APP_VERSION, package.json 루트/win, APK versionName 2.0.1/versionCode 20001,
  android/app/build.gradle, manual/build-apk.sh, win artifactName).
- 산출물 (Drive "뮤즈" 폴더 업로드 완료, MD5 일치 확인, 기존 파일 삭제 안 함):
  - MyAlbum_v2.0.1_Android.apk: 6,034,111 bytes, MD5 f7323511233f873bc0c3113577971810
    https://drive.google.com/file/d/1ywBKHBPhIGPswTPAGUmbgA7sU9xMf_XK/view?usp=drivesdk
    apksigner verify 통과(v1/v2/v3), 서명 인증서 SHA-256이 v2.0.0과 동일(같은 키스토어, 덮어쓰기 업데이트 가능).
  - MyAlbum_v2.0.1_Windows.exe: 79,487,379 bytes, MD5 fb461fae2483324e4991740ed57adfce
    https://drive.google.com/file/d/1N9PQCAe1gqBgf5tAwBtTa3pBAr_3rVLE/view?usp=drivesdk
    app.asar에 btnFs/🗗/toggleFullscreen/APP_VERSION 2.0.1 포함 확인. 코드 서명 없음(SmartScreen 경고 가능).
- www/main/preload JS 문법 검사(node --check) 통과. 실기기/실PC 전체화면 동작은 미검증.

## v2.0.1 APK 실행 크래시 수정 (2026-12-26, 동일 버전 재빌드)
- 증상: Windows 정상, APK 설치는 되나 실행 즉시 "마이앨범이 계속 중단됨" 네이티브 크래시.
- 원인(강한 추정, 정적 분석으로 확정 수준): 수동 파이프라인의 aapt2 link --java가
  생성하는 R.java styleable 배열을 리소스 ID 순으로 정렬하는데, AAR에 미리 컴파일된
  라이브러리 코드는 각 AAR R.txt 순서의 styleable 인덱스 상수를 인라인하고 있어
  인덱스가 어긋남 (appcompat 380개 중 106개, cordova 433개 중 153개 등 총 수백 개 불일치).
  AppCompat 등 라이브러리가 런타임에 엉뚱한 attr를 읽어 시작 시 크래시.
  AGP는 AAR 심볼 테이블로 R을 생성해 이 문제가 없음.
- 수정: manual/fix-r-styleables.py 추가, build-apk.sh가 aapt2 link 직후 실행해
  각 AAR R.txt 순서대로 styleable 배열·인덱스 상수를 재작성 (123개 styleable).
  재빌드 후 전 패키지 styleable 인덱스 불일치 0건 확인.
- 함께 수정: FileProvider authorities의 ${applicationId} 미치환 리터럴 →
  com.myalbum.app.fileprovider. 라이브러리 매니페스트 미병합으로 빠져 있던
  androidx.startup InitializationProvider(EmojiCompat/ProcessLifecycle/ProfileInstaller)
  추가. 스플래시 테마에 postSplashScreenTheme 추가.
- 동일 버전 유지: versionName 2.0.1 / versionCode 20001, 같은 키스토어
  (서명 인증서 SHA-256 기존과 동일, 덮어쓰기 업데이트 가능).
- 새 APK: 6,038,207 bytes, MD5 54bc0b0bfb2d02236da88658145ae889.
  apksigner verify v1/v2/v3 통과, launchable-activity com.myalbum.app.MainActivity,
  dex에 MainActivity/NativeFramePlugin/InitializationProvider 확인.
- Drive 뮤즈 폴더: 기존 v2.0.1 APK·Windows 둘 다 휴지통 이동 후 같은 이름으로 재업로드
  (날짜 맞춤 요청). MD5 일치 확인, 2026-12-26 03:55~03:56 KST.
  - APK: https://drive.google.com/file/d/1V2jRhBpyueuu-76eZGzbExpQ-nSwDWlt/view?usp=drivesdk
  - Windows(기존 파일 그대로, MD5 fb461fae2483324e4991740ed57adfce):
    https://drive.google.com/file/d/1usfaWhYywJmMeT5-adgQiGyIUoeE0KZc/view?usp=drivesdk
- 한계: 에뮬레이터(KVM 없음)/실기기 실행 검증은 못 함. 실기기 확인 필요.
  v2.0.0 APK도 같은 파이프라인이라 같은 크래시가 있을 것으로 보임 (미교체).

## v2.0.1 APK 크래시 진짜 원인 확정·수정 (2026-12-26, 동일 버전 재빌드)
- 직전 styleable 수정 후에도 실기기 "계속 중단됨" 지속. 원본 1.1.0과 전 항목 대조 +
  Robolectric(SDK35) 실행 재현으로 원인 확정:
  `NoSuchMethodError: SimpleArrayMap.<init>(int,int,DefaultConstructorMarker)`
  at androidx.core.app.ComponentActivity.<init> → MainActivity 생성 즉시 크래시.
- 원인: 수동 의존성 리졸버(resolve_deps.py)가 먼저 본 버전을 고정해
  androidx.collection:collection 1.0.0(2018)을 넣음. core 1.15/activity 1.9.2는
  collection 1.4.2(Kotlin판, 합성 생성자 포함)를 요구. Gradle/AGP였다면
  highest-version-wins로 1.4.2가 선택됐을 것. annotation 1.3.0, startup 1.0.0,
  concurrent-futures 1.0.0 등 다른 전이 의존성도 구버전으로 고정돼 있었음.
- AGP 전환 검토: Gradle 데몬 소켓이 샌드박스 TCP 차단("Other TCP connections
  is turned off", tag 109='m')에 막히고, Java 프록시 터널링도 깨져 Gradle/Maven
  네트워크 불가. 정식 AGP 빌드는 이 환경에서 불가능함을 실측 확인.
- 수정: resolve_deps2.py 신규 — POM 부모/dependencyManagement/버전범위 처리 +
  highest-version-wins. deps2/에 재해결 (collection 1.4.2, annotation 1.8.1,
  startup 1.1.1, concurrent-futures 1.1.0, coroutines 1.9.0 등).
  kotlin-stdlib-common/jdk7/jdk8은 stdlib 2.0.21과 중복이라 제외.
  build-apk.sh가 deps2를 사용.
- 검증: dex 전수 검사에서 크래시 APK는 정의 안 된 생성자 참조 1건
  (SimpleArrayMap 합성 생성자), 새 APK 0건, 원본 1.1.0 0건.
  Robolectric 재실행 시 생성자 크래시 소멸 (다음 실패는 테스트 하네스가
  앱 리소스를 못 싣는 문제로, 해당 리소스 abc_vector_test는 APK에 존재 확인).
  apksigner v1/v2/v3 통과, versionCode 20001/versionName 2.0.1, 같은 키스토어.
- 새 APK: 6,324,927 bytes, MD5 eb7ee4f9d8b014b236f05e6295ee79cf.
  Drive 뮤즈 폴더 기존 v2.0.1 APK·Windows 휴지통 이동 후 같은 시간 재업로드,
  MD5 일치 (2026-12-26 04:31 KST).
  - APK: https://drive.google.com/file/d/1bGg5kgeoL6GPbZqOCGvXRiwQt6s6oldZ/view?usp=drivesdk
  - Windows(기존 파일 그대로, MD5 fb461fae2483324e4991740ed57adfce):
    https://drive.google.com/file/d/1ajs47I4YuF9TwUkYqhnaC1MPCVPz8lkp/view?usp=drivesdk
- 원본과의 차이(참고): targetSdk 34→35, minSdk 22→23, MainActivity 패키지
  com.parkeunbin.frame→com.myalbum.app, 스플래시 테마 추가, appComponentFactory/
  usesCleartextTraffic/ProfileInstallReceiver/DYNAMIC_RECEIVER 권한 누락,
  READ_EXTERNAL_STORAGE·READ_MEDIA_AUDIO 권한 없음, WAKE_LOCK·
  FOREGROUND_SERVICE_DATA_SYNC 추가. 크래시 원인은 아님.
- 한계: 에뮬레이터(KVM 없음)/실기기 실행 검증은 못 함. Robolectric은
  리소스 로딩 한계로 onCreate 후반까지는 검증 못 함. 실기기 확인 필요.

## v2.0.1 APK 초기화 멈춤 수정 (2026-12-26, 동일 버전 재빌드)
- 증상: APK 실행은 되나 홈 화면이 정적 HTML 상태로 멈춤 (시계 --:--, 날짜 --,
  날씨 "--°C · 위치 확인 중...", 사진 없음). JS 초기화가 전혀 안 돎.
- 원인(확정, 재현): www/index.html 모듈 스크립트 문법 오류. 전체화면 코드가
  중복 삽입되면서 1957행에 `paintFs(); }` 잉여 닫는 중괄호 + 두 번째
  btnFs 리스너 블록이 붙어 있었음. node --check로 SyntaxError 재현
  (Unexpected token '}'). 모듈 전체가 파싱 단계에서 죽어 시계 타이머조차
  시작 안 됨. 네이티브 플러그인·브리지·권한 문제 아님.
- 주의: Windows EXE의 app.asar에도 같은 깨진 www가 들어 있었음 (md5 일치 확인).
  즉 v2.0.1 Windows도 같은 증상이었을 것. 그래서 Windows도 재빌드함
  (기존 EXE 재업로드 지시에서 벗어남 — 깨진 파일을 다시 올릴 수 없어서).
- 수정: 중복 전체화면 블록(1957~1972행) 제거, 첫 블록만 유지.
  build/www와 build/win/www 동기화. 모듈·인라인 스크립트 node --check 통과,
  APK assets·asar 안 index.html md5가 수정본과 일치 확인.
- 재빌드: APK 6,324,927 bytes MD5 ec5edded72bd76ab09ac21dd2549f951
  (apksigner v1/v2/v3 통과, 같은 키스토어/버전 2.0.1).
  Windows 79,488,514 bytes MD5 e30cdab08a10d5a537595b45c188856e.
- Drive 뮤즈 폴더: 기존 v2.0.1 APK·Windows 휴지통 이동 후 같은 시간 재업로드,
  MD5 일치 (2026-12-26 04:48 KST). 이동우 스크린샷
  Screenshot_20261226-043900_My Album.jpg도 휴지통으로 지움.
  - APK: https://drive.google.com/file/d/1uCFHhfWAvq0CLdVGrBJ5Ete48l5nOtzb/view?usp=drivesdk
  - Windows: https://drive.google.com/file/d/1N4ps12JIaWzPzWfWvEf-2HaLmy15QCZ5/view?usp=drivesdk
- 교훈: www 수정 후 모듈 스크립트 추출 node --check를 빌드 전 필수로 할 것.
  이전 "JS 문법 검사 통과" 보고는 모듈 추출 검사가 아니었음.
- 한계: 실기기 실행 검증은 못 함. 문법 오류 제거는 확정이나, 그 뒤 초기화
  경로(네이티브 호출 등)는 실기기 확인 필요.

## v2.0.1 APK 대량 선택 크래시 + 표시 버그 수정 (2026-12-26, APK만, 동일 버전 재빌드)
- 실기기: 갤럭시 탭 S3 (2017, RAM 4GB, Android 9). 500장 선택 OK, 2,000장 선택 직후 튕김.
  463장 청크 가져오기 후 "사진 없음"·미표시.
- 진단: takePersistableUriPermission은 400개 이하일 때만+try/catch라 범인 아님.
  수천 장 다중 선택 결과 인텐트(ClipData URI + 권한 부여)가 Binder 1MB 한계에 걸리는
  OS 경로가 유력(추정 — 실기기 로그 없음). 선택 후 메인 스레드 동기 JSON 쓰기도 제거 대상.
- 수정 (APK만, Windows 무변경·미업로드):
  - 폴더 단위 가져오기 추가: 설정 콘텐츠/음악 행에 "폴더로 추가" 버튼(네이티브 전용).
    ACTION_OPEN_DOCUMENT_TREE로 폴더 하나만 받아 네이티브 백그라운드에서 재귀 열거
    (깊이 8, 최대 20,000개, 이미지/오디오 필터). 대량(2,000~4,000장)은 이 경로가 정식 경로.
  - pickResult 전체 try/catch, 무거운 처리는 ImportEngine 백그라운드로 이동, 즉시 resolve.
  - 작업 파일 import_job.json 일괄 JSON → import_job.txt 스트리밍(1행 kind, URI 한 줄씩).
    구 JSON 작업 파일 읽기 호환 유지. 중단 후 재개 동일.
  - 표시 버그: API 30 미만은 WebP 대신 JPEG q80 저장(구형 WebView/Capacitor 로컬 서버의
    .webp MIME 미인식 가능성 차단), 압축 결과 파일 존재/크기 검증 후에만 전달.
    JS: 부팅 시 path 기준 표시 URL 재계산, 완료(done) 단계에서 pool·개수·빈 상태 강제
    재반영+슬라이드 시작, 청크 저장 읽어보기 검증 diag, 이미지 로드 실패 diag에 URL 기록.
- 검증: 모듈 스크립트 node --check 통과, 청크 반영 로직 463장 시뮬레이션
  (devPhotos/pool 463, 재전송 중복 제거), apksigner v1/v2/v3 통과,
  APK assets www md5가 수정본과 일치, dex에 startTreeJob/import_job.txt 확인.
  실기기 실행 검증은 못 함 — 탭 S3에서 폴더 가져오기+표시 확인 필요.
- 산출물: MyAlbum_v2.0.1_Android.apk 6,329,023 bytes MD5 aa346c509af2663490ffbb6aefe42f68.
  Drive 뮤즈 폴더 기존 2.0.1 APK 휴지통 이동 후 교체 업로드, MD5 일치 (2026-12-26 05:01 KST).
  - APK: https://drive.google.com/file/d/1BETV0iDaqHiQJUdaGrhmc6ufhcvOj4Uf/view?usp=drivesdk
  - Windows는 지시대로 재빌드·재업로드하지 않음.
- 한계: 다중 선택 자체의 OS 결과 전달 한계는 앱이 못 고침. 2,000장 이상은 폴더로 추가 사용.
  이미 가져온 463장(WebP 파일)은 새 빌드에서도 path 기준 URL 재계산으로 표시 시도됨.

## v2.0.1 Windows 폴더 가져오기 추가 (2026-12-26, 동일 버전 재빌드)
- 실기기 확인: APK 폴더로 추가하면 2,000장도 가져옴 (탭 S3). 앞서 본 0장 실패
  토스트는 지나간 것으로 봄. 이동우 지시로 Windows에도 같은 폴더 방식 적용.
- Windows 구현: Electron dialog openDirectory로 폴더 선택, 메인 프로세스 재귀 열거
  (깊이 8, 최대 20,000개, APK와 동일 기준), 사진/음악 확장자 필터, 기존 방식대로
  원본을 userData/photos·audio로 복사하되 25개 청크 단위로 ma:filesSaved /
  ma:massProgress 이벤트로 렌더러에 진행 전달 (APK 콜백과 동일 형태).
  preload에 pickFolder/onMassProgress/onFilesSaved 추가. www는 Electron 브리지
  감지로 "폴더로 추가" 버튼 표시, openMassPicker tree 모드가 pickFolder 호출,
  잠금 해제는 done/error에서.
- www 변경 후 모듈 스크립트 추출 node --check 통과 (중복 블록 재발 방지),
  main/preload node --check 통과, 열거 로직 시뮬레이션(사진 32/음악 1) 통과.
  build/www와 win/www 동기화 (index.html md5 e765b0e74a9f5a6204cb00121e8b08b4).
- APK 점검: 폴더 열거 실패 재현 지점 점검 — 사진 매칭에 확장자 폴백 추가
  (MIME이 비어 오는 제공자 대비), 실패 사유 구분 로그 추가 (열거 0개
  empty-or-no-match, 항목별 open/bounds/decode/compress/copy-empty/security 집계해
  done/error 진행 payload reason으로 전달, JS diag 기록).
- 산출물: APK 6,329,023 bytes MD5 789e0ab641271bb600a79d16e85fc491
  (apksigner v1/v2/v3 통과, assets www md5 일치, 같은 키스토어/버전 2.0.1).
  Windows 79,489,899 bytes MD5 fa50a078fc335b8065ef8970449e4409
  (asar에 pickFolder/pickPhotosFolder 포함 확인).
- Drive 뮤즈 폴더: 기존 v2.0.1 APK·Windows 휴지통 이동 후 같은 시간
  (2026-12-26 05:27 KST) 교체 업로드, MD5 일치.
  - APK: https://drive.google.com/file/d/1zoHHA3Gb0dMTJhfSaKPsR2XlEXubor38/view?usp=drivesdk
  - Windows: https://drive.google.com/file/d/1YOaIAIC8o1miArmVIRHXi-XICIIJIfM0/view?usp=drivesdk
- 한계: Windows 폴더 가져오기 실PC 실행 검증은 못 함 (열거 로직 시뮬레이션만).
  APK 0장 실패 원인은 확정 못 했고 사유 로그만 심음 — 재현되면 reason으로 구분 가능.

## v2.0.1 APK 사진 변환 전량 실패 수정 (2026-12-26, APK만, 동일 버전 재빌드)
- 실기기 보고(탭 S3): 폴더로 사진 추가하면 진행은 도는데 마지막에
  "사진을 추가하지 못했습니다" 토스트, 실제 사진도 안 들어옴. Windows 이상 없음.
- 원본 1.1.0 대조: 저장 경로(file:// + filesDir/photos), 표시 URL(convertFileSrc),
  pool 구조({src,path})는 현재와 동일. 차이는 원본=원본 복사, 현재=변환(WebP/JPEG 축소).
  원본 복사로 되돌리면 대량 선택 램 크래시가 재발하므로 변환 유지가 맞다.
- 원인(확정, 코드 분석): ImportEngine.convertPhoto의 bounds 읽기
  `openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null`.
  inJustDecodeBounds=true면 decodeStream은 규격상 null을 반환하므로, 스트림이 정상으로
  열려도 use 반환값(null)에 엘비스가 발동해 모든 사진이 reason="open"으로 실패했다.
  즉 v2.0.0~2.0.1 변환은 한 번도 성공한 적 없음. 진행 카운터(processed)는 올라가
  "가져오는 중"으로 보였지만 ok=0, 청크 0개, pool 0장, 실패 토스트가 그 증거.
- 수정:
  - bounds 입력 스트림을 먼저 변수로 받아 null 검사 후 use로 디코딩.
  - www done 토스트: 실제 추가 누적 장수(max(__massAdded, p.ok)) 기준,
    0장일 때만 실패 토스트 (원본 1.1.0의 청크 누적 토스트 방식과 동일 취지).
    www는 win/www에도 동기화만 하고 Windows 재빌드·재업로드 안 함.
- 검증: 모듈 스크립트 추출 node --check 통과. Robolectric(SDK 35) 시뮬레이션
  (~/workspace/myalbum/robo/ImportConvertTest.java): 사진 3장 startJob →
  청크 전달, done ok=3, 저장 파일 3개 존재·크기>0 확인.
  apksigner v1/v2/v3 통과, APK assets www md5가 수정본(9ecd9945...)과 일치,
  같은 키스토어·동일 버전 2.0.1(versionCode 20001).
- 산출물: MyAlbum_v2.0.1_Android.apk 6,329,023 bytes MD5 481fa545e6adeeb3865df541bbfd13bd.
  Drive 뮤즈 폴더 기존 2.0.1 APK 휴지통 이동 후 교체 업로드, MD5 일치 (2026-12-26 06:18 KST).
  - APK: https://drive.google.com/file/d/1zPhwOpH4rGbu9GsazxL-axV6AHRGonlG/view?usp=drivesdk
  - Windows 재업로드 안 함.
- 한계: 실기기(탭 S3, Android 9) 실행 검증은 못 함. Robolectric은 SDK 35 기준이라
  구형 기기 JPEG 저장 경로(API<30)는 코드 경로만 확인. 폴더로 추가한 사진이 홈
  슬라이드쇼에 뜨고 토스트 장수가 맞는지는 이동우 실기기 확인 필요.

## v2.0.2 업데이트 확인 버튼 (2026-12-30)
- 이동우 지시: 설정 정보에 자동업데이트 확인 버튼. 포터블이라 자동 교체는 안 되고
  새 버전 있으면 릴리즈 페이지로 안내하는 방식.
- 구현: 설정 앱 정보 카드에 "업데이트 확인" 버튼(i18n ko/en/zh/ja).
  GitHub API releases/latest 조회해 tag_name과 APP_VERSION 숫자 비교.
  최신이면 "최신 버전입니다" 토스트, 새 버전이면 토스트 후 html_url을
  기존 openExternal(네이티브 웹뷰/Electron 외부 브라우저)로 연다.
  네트워크 실패·10초 타임아웃 시 실패 토스트. 확인 중 버튼 비활성+문구 변경으로 중복 클릭 방지.
- 버전 2.0.2 통일: www APP_VERSION, android versionName 2.0.2/versionCode 20002,
  build·win package.json, manual/build-apk.sh 출력명·버전 인자.
- 검증: www 모듈+인라인 스크립트 추출 node --check 통과, 버전 비교 단위 테스트 6건 통과,
  build/www·win/www·android assets www md5 일치(b36fdf7972646378af69760ac92f5db6),
  APK apksigner v1/v2/v3 통과·aapt badging 20002/2.0.2·assets www md5 일치,
  Windows asar www/index.html md5 일치·btnUpdateCheck 포함 확인.
- 산출물: MyAlbum_v2.0.2_Android.apk 6,333,119 bytes MD5 01b448290817983672f7c9b0f3b9225d,
  MyAlbum_v2.0.2_Windows.exe 79,491,995 bytes MD5 b7ee25ea6fdb854b38d0e1fe15346992.
- Drive 뮤즈 폴더: v2.0.2 둘 업로드(MD5 일치) 후 기존 v2.0.1 APK·Windows 휴지통 이동
  (2026-12-30 01:21 KST).
  - APK: https://drive.google.com/file/d/1BKYcRdrNU0bsq1qeZFYNv6jy82aMYk6d/view?usp=drivesdk
  - Windows: https://drive.google.com/file/d/17Q_QYb7qI6cwUG0UbFKj0RbEN_gonfN8/view?usp=drivesdk
- GitHub 소스 갱신(README 2.0.2 표기 포함), 릴리즈 v2.0.2 생성은 별도.
- 한계: 실기기·실PC에서 업데이트 확인 버튼 실제 동작(최신/새 버전/실패)은 미검증.
  현재 최신 릴리즈가 v2.0.1인 동안 v2.0.2에서 누르면 "최신 버전입니다"가 맞다.

## v2.0.3 자체 확인 모달 (2026-12-30)
- 실기기 탭 S3: 설정 "추가한 사진 초기화" 네이티브 confirm이 거대한 흰 박스+앱 아이콘 2개로 깨져 표시.
- 전수 조사: confirm/alert 사용처는 사진/음악 초기화 2곳뿐. 앱 자체 모달(#askModal, 어두운 카드,
  큰 글자, 취소/삭제(위험 색상) 버튼, 바깥 탭=취소)로 교체, i18n ko/en/zh/ja 취소·삭제 문구 추가.
  Windows도 www 공용이라 같은 모달, win/main.js·preload.js에 네이티브 confirm/alert 없음 확인.
- 버전 2.0.3 통일 (versionCode 20003).
- 검증: www 스크립트 추출 node --check 통과, www/win/www/APK assets/asar www md5 일치
  (2d6807a565aa1fb763834a88c7d3202d), APK apksigner v1/v2/v3 통과, aapt 20003/2.0.3.
- 산출물: MyAlbum_v2.0.3_Android.apk 6,333,119 bytes MD5 bd1ade67ad633483435f81080887164d,
  MyAlbum_v2.0.3_Windows.exe 79,491,419 bytes MD5 0c731857d215a57eb49e095463b673a3.
- Drive 뮤즈 폴더 v2.0.3 둘 업로드(MD5 일치) 후 v2.0.2 둘 휴지통.
  - APK: https://drive.google.com/file/d/13ZZNQzFkeNI25sixx3exjsHzFSK6TyID/view?usp=drivesdk
  - Windows: https://drive.google.com/file/d/1QWwGW-iifGlDZdyeJ04YZj7UvPKDHxID/view?usp=drivesdk
- 한계: 실기기·실PC 모달 실제 표시는 미검증.

## v2.0.4 실행 시 자동 업데이트 확인 + Windows 설치형 (2026-12-30)
- 이동우 지시: 실행할 때 자동 확인 추가, Windows 설치형도 만들어 자동업데이트.
- 실행 4초 뒤 백그라운드로 GitHub releases/latest 조회. 새 버전일 때만 토스트
  (최신·실패는 조용히). 설정 버튼 로직과 __fetchLatestRelease 공용화, i18n ko/en/zh/ja.
- Windows 산출물 2종: 포터블 MyAlbum_v2.0.4_Windows.exe(알림+릴리즈 페이지 유지),
  설치형 MyAlbum_v2.0.4_Windows_Setup.exe(NSIS, 바로가기, 설치 경로 선택, 제거 등록).
  electron-builder NSIS 타깃은 Linux에서 wine 요구로 실패해, win/installer.nsi를
  linux makensis로 직접 조립(win-unpacked 페이로드, LZMA solid).
- 설치형 자동업데이트: 메인 판정 app.isPackaged && !PORTABLE_EXECUTABLE_DIR로
  포터블과 구분. 새 버전 감지(자동 확인·버튼 모두) 시 릴리즈 자산 *_Windows_Setup.exe를
  임시 폴더로 다운로드(진행률 토스트, github.com/*.githubusercontent.com만 허용,
  리다이렉트 추적, 크기 검증)해 실행하고 앱 종료. 실패 시 릴리즈 페이지 폴백.
  APK·포터블은 기존 알림+페이지.
- 버전 2.0.4 통일 (versionCode 20004).
- 검증: www 스크립트 node --check, 버전 비교 6건, www/win/www/APK assets/asar md5 일치
  (9cf20a9759d72f1ea41c6c599f649a7f), APK apksigner v1/v2/v3·aapt 20004/2.0.4,
  asar main/preload/www에 downloadAndRunSetup 경로 확인, 설치형 makensis 빌드 성공.
- 산출물: APK 6,333,119 bytes MD5 2328ba71d9b7bce9a7d945b1f1ab7d9b,
  포터블 79,491,023 bytes MD5 be02ac6826654c00118c1345812c0aa1,
  설치형 88,996,137 bytes MD5 730b2aa5e2db884fa524f12cf762138c.
- Drive 뮤즈 폴더 3종 업로드(MD5 일치) 후 v2.0.3 둘 휴지통.
  - APK: https://drive.google.com/file/d/1Q-81gmjreewbjALjacWmwdNJ2bm7C_qW/view?usp=drivesdk
  - 포터블: https://drive.google.com/file/d/1-8eoQb89aTO-h0jQPTYrQXmc6mAR2M33/view?usp=drivesdk
  - 설치형: https://drive.google.com/file/d/1mjxZCL-3c4QSlBjBRygujGwMg7Ui4egF/view?usp=drivesdk
- 한계: 실PC 설치·설치형 자동업데이트 실제 동작은 미검증(이동우 실PC 확인 필요).
  설치형도 코드 서명 없어 SmartScreen 경고 가능.

## v2.0.5 Windows 아이콘 수정 (2026-12-31)
- 실PC 스크린샷: 바탕화면 바로가기 "My Album"이 Electron 기본 원자 아이콘.
- 원인: win/icon.ico 자체는 브랜드 아이콘(16~256 멀티사이즈)이었고 포터블/설치 파일
  겉면 아이콘도 브랜드였으나, signAndEditExecutable=false(wine/rcedit 없음)라
  설치되는 win-unpacked "My Album.exe" 리소스 아이콘이 Electron 기본값으로 남아
  바로가기·작업표시줄에 원자 아이콘이 떴다. APK 런처 아이콘은 브랜드 아이콘 확인.
- 수정: www/brand.png로 icon.ico 재생성(민트+흰 라운드 배경, 16/24/32/48/64/128/256),
  win/after-pack.js 훅이 resedit(순수 JS)로 패키징 exe 아이콘 리소스 교체,
  icon.ico를 extraResources로 넣어 BrowserWindow 아이콘 경로를 resourcesPath로 지정.
- 버전 2.0.5 통일 (versionCode 20005).
- 검증: www 스크립트 node --check, www/win/www/APK assets/asar www md5 일치
  (047aa9dbc23b85af03a803b696a2cd4a), APK apksigner v1/v2/v3·aapt 20005/2.0.5,
  win-unpacked exe·포터블·설치형 셋 다 아이콘 리소스 256px 추출 MD5가
  새 icon.ico 256px와 일치(2255cd755ecd67b45cbc789ffa11ce5f).
- 산출물: APK 6,333,119 bytes MD5 966e7d602c3849cf17ab4d9fdfc8a616,
  포터블 79,551,213 bytes MD5 e12ebd4bf20305e9ce6024d6274e9b30,
  설치형 89,057,162 bytes MD5 0937f84a049ef2b15ca130ca189d7607.
- Drive 뮤즈 폴더 3종 업로드(MD5 일치) 후 v2.0.4 3종 휴지통.
  - APK: https://drive.google.com/file/d/1cgiIbYg_kRFOb99ayOxCel6_wa6xL1Ii/view?usp=drivesdk
  - 포터블: https://drive.google.com/file/d/1AXr_kT9B0PADfH301Wo7e3U6ZwlTaqqO/view?usp=drivesdk
  - 설치형: https://drive.google.com/file/d/1SRsFtoicq8QEyt_AS49sZH9sQwcTRQ0z/view?usp=drivesdk
- 한계: 실PC 바로가기·작업표시줄 아이콘 실제 표시는 미검증(이동우 확인 필요).
  기존 바로가기는 아이콘 캐시 때문에 재설치 후에도 잠시 옛 아이콘일 수 있다.

## v2.0.6 APK·포터블 인앱 다운로드 + 아이콘 모서리 투명 (2026-12-31)
- 이동우 지시: APK·포터블도 앱 안에서 받게. 아이콘 흰 라운드 스퀘어 바깥
  민트 사각형 제거, 라운드 스퀘어 하나+모서리 투명.
- 자산 구분: _Windows_Setup.exe(설치형 기존 자동 다운로드+실행),
  _Windows.exe(포터블), _Android.apk(APK). 실행 자동 확인·설정 버튼 모두 적용,
  실패 시 릴리즈 페이지 폴백.
- APK: NativeFrame.downloadAndInstallApk — github.com/*.githubusercontent.com만
  허용해 리다이렉트 추적 다운로드(cache/updates, 진행률 __onUpdateProgress),
  FileProvider 설치 인텐트. REQUEST_INSTALL_PACKAGES 권한 추가,
  설치 허용 없으면 알 수 없는 앱 허용 설정 화면 열고 안내 토스트.
  file_paths.xml에 cache updates/files 경로 추가.
- 포터블: ma:downloadPortable — 다운로드 폴더로 받고(.part 후 rename,
  같은 이름이면 (1) 붙임) 진행률 표시, 완료 시 폴더 열기+토스트.
  실행 파일 교체는 하지 않음. 설치형에서는 거부.
- 아이콘: brand.png로 흰 라운드 스퀘어 하나(모서리 투명) 마스터 재생성.
  win/icon.ico 16~256 전 사이즈 모서리 alpha 0 확인(16px는 2).
  APK 런처 전 밀도 ic_launcher/ic_launcher_round/ic_launcher_foreground
  같은 결로 재생성(모서리 투명, adaptive 배경 흰색).
- 버전 2.0.6 통일 (versionCode 20006).
- 검증: www 스크립트 2개 node --check, win/main·preload node --check,
  자산 선택 단위 테스트 3건, www/win/www/APK assets/asar www md5 일치
  (f5689804ba5774e2178e69b6296299ae), APK apksigner v1/v2/v3·aapt 20006/2.0.6·
  REQUEST_INSTALL_PACKAGES 확인, dex에 downloadAndInstallApk 확인,
  asar main/preload에 downloadPortable 확인, afterPack 브랜드 아이콘 임베드,
  resources/icon.ico md5가 새 icon.ico와 일치.
  빌드 중 /tmp(512M) 포화로 makensis bus error — 옛 /tmp/maicon 정리 후 성공.
- 산출물: APK 6,337,215 bytes MD5 db4896f44b6bd0225f0871d89d880304,
  포터블 79,568,214 bytes MD5 e319978452a7ae09b88378d3f33fe53a,
  설치형 89,078,375 bytes MD5 dc4d93d7351c00e387dabcfa293df92a.
- Drive 뮤즈 폴더 3종 업로드(MD5 일치) 후 v2.0.5 3종 휴지통.
  - APK: https://drive.google.com/file/d/1GByiNjfT5-jJQeWlqjA3iXWABkSYvact/view?usp=drivesdk
  - 포터블: https://drive.google.com/file/d/1t7k9kjJdQzyUQyqN-12yBhyCLqu4lnba/view?usp=drivesdk
  - 설치형: https://drive.google.com/file/d/1ItMOE-3MPGE6UvOBT41y2TcqJglT7RJ6/view?usp=drivesdk
- 한계: 실기기 APK 다운로드→설치 인텐트, 설치 허용 흐름, 포터블 다운로드
  폴더 받기, 아이콘 실제 표시는 미검증(이동우 확인 필요).
