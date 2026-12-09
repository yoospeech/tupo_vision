# ixi-Overlap 설치·빌드 안내

Windows PC에서 프로젝트를 처음 열고, Android 휴대폰에 앱을 실행한 뒤, 전달용 APK를 만드는 순서입니다. 안경 연결과 실제 대화는 **Android 12 이상 휴대폰과 Ray-Ban Meta 안경**에서 확인합니다. PC와 휴대폰을 연결할 데이터 전송용 USB 케이블도 준비해 주세요.

## 1. 빌드 환경 준비

1. [Android Studio 공식 다운로드](https://developer.android.com/studio)에서 Windows 설치 프로그램을 내려받아 실행합니다. 첫 실행의 Setup Wizard에서 **Standard**를 선택하고 SDK 다운로드를 마칩니다.
2. 팀 저장소에 접근할 수 있는 GitHub 계정으로 로그인합니다. Android Studio 시작 화면의 **Get from VCS** 또는 **Clone Repository**에서 저장소 URL을 입력해 내려받습니다. 이미 내려받았다면 **Open**을 선택하고 `settings.gradle.kts`와 `gradlew.bat`가 있는 폴더를 엽니다.
3. **Git → Branches**에서 작업 브랜치 `feature/ixi-overlap-executive-ui`를 체크아웃합니다. 로컬 목록에 없으면 원격 브랜치 목록에서 `origin/feature/ixi-overlap-executive-ui`를 선택합니다.
4. **Tools → SDK Manager**에서 **SDK Platforms → Android API 36**을 설치합니다. **SDK Tools**에서는 **Android SDK Platform-Tools**가 설치되어 있는지 확인합니다. Windows에서 USB 기기가 인식되지 않으면 기기 제조사의 USB 드라이버도 확인해 주세요.
5. **File → Settings → Build, Execution, Deployment → Build Tools → Gradle**에서 **Gradle JDK**를 Android Studio 내장 JDK로 설정합니다. JDK 17 이상을 사용합니다.
6. **File → Sync Project with Gradle Files**를 실행합니다. 처음에는 Gradle과 의존성을 내려받으므로 인터넷 연결이 필요합니다. 아래 **Build** 창에서 동기화가 끝났는지 확인해 주세요.

Android Studio 밖의 PowerShell에서 Gradle을 실행할 때만, 필요한 경우 `JAVA_HOME`을 별도로 설정합니다. Android Studio를 기본 경로에 설치했다면 다음 경로를 사용할 수 있습니다.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
```

## 2. Gemini API 키 설정

저장소 루트의 `local.properties`를 엽니다. Android Studio가 만든 `sdk.dir` 등 기존 설정을 유지하고 아래 줄의 `=` 오른쪽에 발급받은 키 원문을 넣습니다.

```properties
IXI_EXECUTIVE_GEMINI_API_KEY=
```

`local.properties`는 Git에서 제외됩니다. 같은 이름의 환경 변수에 값이 있으면 Gradle이 환경 변수를 우선 사용합니다. 키 형식 오류가 계속되면 PowerShell에서 아래 명령으로 현재 세션의 환경 변수 값을 지우고 다시 빌드하세요.

```powershell
Remove-Item Env:IXI_EXECUTIVE_GEMINI_API_KEY -ErrorAction SilentlyContinue
```

## 3. 휴대폰에 Meta AI 설치 및 안경 연결

1. **앱을 실행할 Android 휴대폰**에서 Google Play를 열고 **Meta AI**를 설치합니다. Meta 계정으로 로그인하고 휴대폰의 Bluetooth를 켭니다. [Meta AI Google Play 페이지](https://play.google.com/store/apps/details?id=com.facebook.stella)
2. 안경을 켜고 Meta AI의 기기 추가 안내에 따라 페어링합니다. 안경이나 충전 케이스를 조작하라는 안내가 나오면 앱에 표시되는 순서를 따릅니다. 완료되면 안경을 착용한 상태에서 Meta AI의 기기 화면에 **연결됨**이 표시되는지 확인합니다.
3. Meta AI에서 **설정 → 앱 정보(App info)**로 이동합니다. **앱 버전(App version)**을 다섯 번 탭하고 **Developer Mode**를 켠 뒤 **Enable**을 누릅니다.
4. 같은 화면에서 **Device Access Toolkit** 옆에 **Install**이 표시되면 눌러 설치합니다. 메뉴가 보이지 않으면 Meta AI 업데이트 여부와 안경 연결 상태부터 확인해 주세요. 메뉴 표기는 앱 버전과 언어에 따라 다를 수 있습니다. [Meta Wearables 공식 안내](https://developers.meta.com/wearables/faq/)

## 4. Android Studio에서 Gradle 빌드 후 휴대폰에 실행

1. 휴대폰에서 **설정 → 휴대전화 정보**의 **빌드 번호**를 일곱 번 탭해 개발자 옵션을 엽니다. Galaxy는 보통 **휴대전화 정보 → 소프트웨어 정보 → 빌드 번호**에 있습니다. **설정 → 개발자 옵션 → USB 디버깅**을 켭니다.
2. USB 케이블로 PC와 휴대폰을 연결합니다. 휴대폰의 잠금을 풀고 **USB 디버깅을 허용하시겠습니까?**가 표시되면 연결한 PC를 확인한 뒤 허용합니다. Android Studio 상단의 기기 목록에 휴대폰 이름이 보이면 연결된 상태입니다.
3. **View → Tool Windows → Build Variants**를 열고 `:app`의 **Active Build Variant**를 **release**로 선택합니다. 상무님용 **ixi-Overlap** 화면을 확인하려면 이 변형을 선택해야 합니다.
4. **Build → Assemble Project**를 실행합니다. 버전에 따라 **Make Project**가 표시될 수 있습니다. 아래 **Build** 창에서 성공을 확인한 뒤 다음 단계로 진행합니다.
5. 상단 실행 구성에서 **app**, 기기 목록에서 연결한 휴대폰을 선택합니다. 초록색 ▶ **Run 'app'**을 누릅니다. Android Studio가 필요한 Gradle 작업을 실행하고 앱을 설치한 뒤 휴대폰에서 엽니다. [Android Studio 빌드 및 실행 안내](https://developer.android.com/studio/run/index.html)
6. 휴대폰에 **ixi-Overlap**이 열리면 **시작하기**를 누릅니다. **연결 및 설정 → 안경 연결**에서 Meta AI의 연결 요청을 승인합니다. 대화를 시작할 때 연결 안내가 먼저 뜨면 승인 후 앱으로 돌아와 **대화 시작**을 다시 누릅니다.
7. 앱이 요청하면 **마이크**와 **주변 기기**를 허용합니다. 안경 영상까지 사용하려면 Meta AI에서 표시되는 **안경 카메라 접근** 요청도 승인합니다. 위치 공유는 선택 사항입니다. 권한 요청 창을 닫았다면 **연결 및 설정 → 권한 관리** 또는 휴대폰의 **설정 → 앱 → ixi-Overlap → 권한**에서 다시 설정할 수 있습니다.

Gradle의 전체 빌드와 검사도 실행하려면 Android Studio 아래 **Terminal**에서 `.\gradlew.bat :app:build`를 실행합니다. 이 명령은 기기에 앱을 설치하지 않으므로, 성공한 뒤 상단의 ▶ **Run 'app'**을 눌러 주세요.

실행이 멈추면 아래 **Build** 또는 **Run** 창의 첫 오류를 확인해 주세요. 기기 목록이 비어 있으면 휴대폰 잠금, USB 디버깅 승인, USB 케이블 순서로 확인합니다. 화면이 일반 개발용 Tupo Vision으로 열리면 `:app`의 Build Variant가 `release`인지 확인합니다.

## 5. 전달용 APK 만들기

**Android Studio 메뉴에서 만들기**

1. **Build Variants**에서 `:app`이 **release**인지 확인합니다.
2. **Build → Generate Bundle(s) / APK(s) → Generate APK(s)**를 선택합니다. 버전에 따라 **Build Bundle(s) / APK(s) → Build APK(s)**로 표시됩니다.
3. 성공 알림의 **Locate**를 누르거나 아래 산출물 경로를 엽니다. [Android Studio APK 생성 안내](https://developer.android.com/build/build-for-release)

**Gradle 명령으로 만들기**

Android Studio 아래쪽 **Terminal**을 열고 작업 위치에 `gradlew.bat`가 있는지 확인한 뒤 PowerShell에서 실행합니다.

```powershell
.\gradlew.bat :app:assembleRelease
```

`BUILD SUCCESSFUL`이 표시되면 `app/build/outputs/apk/release/app-release.apk`를 상무님께 승인된 비공개 경로로 전달합니다. USB 디버깅이 켜진 기기에 직접 설치할 때는 아래 명령을 실행합니다.

```powershell
adb install -r .\app\build\outputs\apk\release\app-release.apk
```

로컬 빌드는 별도 서명 설정이 없으면 디버그 키로 서명합니다. 같은 앱이 다른 키로 서명된 상태로 설치되어 있으면 업데이트가 거부됩니다. 기존 앱을 제거하면 기기에 저장된 앱 데이터가 삭제될 수 있습니다.

릴리스 APK에 Gemini API 키가 포함되므로 APK를 받은 사람은 키를 추출할 수 있습니다. 현재 앱에는 상무님 계정으로 사용을 제한하는 인증이 없으므로 APK를 공개 릴리스나 공유 폴더에 올리지 마세요.

## 개발용 빌드

일반 개발 화면을 확인할 때는 `assembleDebug`를 실행합니다. 이 빌드에는 상무님용 Gemini 키가 포함되지 않습니다.

```powershell
.\gradlew.bat :app:assembleDebug
```

산출물은 `app/build/outputs/apk/debug/app-debug.apk`입니다.
