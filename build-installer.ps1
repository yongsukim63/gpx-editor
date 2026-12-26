# Windows 설치 파일을 만든다. 먼저 mvn package로 jar를 만들어 둔다.
# 필요한 것: JDK 21(jpackage), Inno Setup 6 이상.
#   powershell -ExecutionPolicy Bypass -File build-installer.ps1 [-Iscc "...\ISCC.exe"]
param([string]$Iscc = "${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe")
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
if (-not (Test-Path $Iscc)) { throw "Inno Setup을 찾지 못했습니다. -Iscc로 ISCC.exe의 위치를 알려 주세요: $Iscc" }
$version = ([xml](Get-Content pom.xml -Encoding UTF8)).project.version
$jar = "gpx-editor-$version.jar"
if (-not (Test-Path "target\$jar")) { throw "target\$jar 가 없습니다. 먼저 mvn package를 하세요." }

$work = "target\installer"
if (Test-Path $work) { Remove-Item $work -Recurse -Force }
New-Item -ItemType Directory "$work\input" | Out-Null
Copy-Item "target\$jar" "$work\input"

# 실행 파일과 폴더 이름은 한글을 못 읽는 Windows에서도 열리도록 영문으로 한다.
# jdk.crypto.ec는 https 접속, jdk.charsets는 EUC-KR로 적힌 GPX, jdk.localedata는 한국어 표시에 필요하다.
& jpackage --type app-image --name GPXEditor --app-version $version --vendor yongsukim63 --description "GPX Editor" `
    --icon src\main\package\gpx-editor.ico --input "$work\input" --main-jar $jar --main-class com.example.gpxeditor.App `
    --java-options -Xmx1024m --dest $work `
    --add-modules "java.base,java.desktop,java.logging,java.management,java.net.http,jdk.crypto.ec,jdk.charsets,jdk.localedata" `
    --jlink-options "--strip-debug --no-header-files --no-man-pages --strip-native-commands --include-locales=ko,en"
if ($LASTEXITCODE) { throw 'jpackage가 실패했습니다.' }

$image = "$work\GPXEditor"
Copy-Item "docs\GPX편집기-사용설명서.pdf" $image
Copy-Item src\main\package\licenses "$image\licenses" -Recurse
Copy-Item LICENSE "$image\licenses\GPX편집기.txt"

# 이미 만든 설치 파일을 덮어쓰지 않게 그날의 다음 번호를 붙인다.
$number = 1
do { $name = "GPX편집기-Setup-$version-$(Get-Date -Format yyyyMMdd)-$number"; $number++ } while (Test-Path "dist\$name.exe")
& $Iscc /Q "/DVersion=$version" "/DSource=$((Resolve-Path $image).Path)" "/DOutput=$PSScriptRoot\dist" "/DName=$name" src\main\package\setup.iss
if ($LASTEXITCODE) { throw 'Inno Setup이 실패했습니다.' }
Get-Item "dist\$name.exe"
