# 상무님용 Android APK 빌드 안내

## 1. 빌드 환경 준비

1. Android Studio에서 이 저장소의 루트 폴더를 엽니다.
2. SDK Manager에서 **Android SDK Platform 36**을 설치합니다.
3. PowerShell에서 JDK 17 이상을 사용할 수 있도록 `JAVA_HOME`을 설정합니다. Android Studio를 기본 경로에 설치했다면 내장 JDK를 사용할 수 있습니다.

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

## 3. 릴리스 APK 빌드 및 설치

저장소 루트에서 실행합니다.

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
