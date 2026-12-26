; build-installer.ps1이 Version, Source, Output, Name을 넣어 부른다.
[Setup]
; 이 값이 같아야 새 버전이 예전 것 위에 설치된다. 바꾸지 않는다.
AppId={{B7E2F4A9-6C13-4D85-A0E7-2F9B58D1C364}
AppName=GPX편집기
AppVersion={#Version}
AppPublisher=yongsukim63
AppPublisherURL=https://github.com/yongsukim63/gpx-editor
DefaultDirName={autopf}\GPXEditor
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir={#Output}
OutputBaseFilename={#Name}
SetupIconFile=gpx-editor.ico
UninstallDisplayIcon={app}\GPXEditor.exe
Compression=lzma2/normal
SolidCompression=yes
WizardStyle=modern

[Languages]
Name: "korean"; MessagesFile: "compiler:Languages\Korean.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"

[InstallDelete]
; 예전 버전의 jar가 남지 않게 한다.
Type: files; Name: "{app}\app\*.jar"

[Files]
Source: "{#Source}\*"; DestDir: "{app}"; Flags: recursesubdirs ignoreversion

[Icons]
Name: "{autoprograms}\GPX편집기"; Filename: "{app}\GPXEditor.exe"
Name: "{autoprograms}\GPX편집기 사용설명서"; Filename: "{app}\GPX편집기-사용설명서.pdf"
Name: "{autodesktop}\GPX편집기"; Filename: "{app}\GPXEditor.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\GPXEditor.exe"; Description: "{cm:LaunchProgram,GPX편집기}"; Flags: nowait postinstall skipifsilent
