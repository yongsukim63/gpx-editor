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
ChangesAssociations=yes

[Languages]
Name: "korean"; MessagesFile: "compiler:Languages\Korean.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"
Name: "gpx"; Description: "GPX 파일을 두 번 클릭하면 GPX편집기로 열기"

[InstallDelete]
; 예전 버전의 jar가 남지 않게 한다.
Type: files; Name: "{app}\app\*.jar"

[Files]
Source: "{#Source}\*"; DestDir: "{app}"; Flags: recursesubdirs ignoreversion

[Icons]
Name: "{autoprograms}\GPX편집기"; Filename: "{app}\GPXEditor.exe"
Name: "{autoprograms}\GPX편집기 사용설명서"; Filename: "{app}\GPX편집기-사용설명서.pdf"
Name: "{autodesktop}\GPX편집기"; Filename: "{app}\GPXEditor.exe"; Tasks: desktopicon

[Registry]
; 고르지 않아도 '연결 프로그램' 목록에는 나오게 한다.
Root: HKA; Subkey: "Software\Classes\GPXEditor.gpx"; ValueType: string; ValueData: "GPX 파일"; Flags: uninsdeletekey
Root: HKA; Subkey: "Software\Classes\GPXEditor.gpx\DefaultIcon"; ValueType: string; ValueData: "{app}\GPXEditor.exe,0"
Root: HKA; Subkey: "Software\Classes\GPXEditor.gpx\shell\open\command"; ValueType: string; ValueData: """{app}\GPXEditor.exe"" ""%1"""
; 제거할 때 값은 [Code]에서 아직 이 앱일 때만 지운다. 제거는 거꾸로 하므로 아래 줄보다 먼저 적어야 빈 키가 남지 않는다.
Root: HKA; Subkey: "Software\Classes\.gpx"; ValueType: string; ValueData: "GPXEditor.gpx"; Flags: uninsdeletekeyifempty; Tasks: gpx
Root: HKA; Subkey: "Software\Classes\.gpx\OpenWithProgids"; ValueType: string; ValueName: "GPXEditor.gpx"; Flags: uninsdeletevalue uninsdeletekeyifempty

[Run]
Filename: "{app}\GPXEditor.exe"; Description: "{cm:LaunchProgram,GPX편집기}"; Flags: nowait postinstall skipifsilent

[Code]
// 사용자가 Windows에서 직접 고른 연결은 설치 프로그램이 바꿀 수 없으므로, 바꾸는 방법을 알려 준다.
function OtherAppChosen(): Boolean;
var
  Chosen: String;
begin
  Result := RegQueryStringValue(HKCU, 'Software\Microsoft\Windows\CurrentVersion\Explorer\FileExts\.gpx\UserChoice', 'ProgId', Chosen)
    and (CompareText(Chosen, 'GPXEditor.gpx') <> 0);
end;

procedure CurPageChanged(CurPageID: Integer);
begin
  if (CurPageID = wpFinished) and WizardIsTaskSelected('gpx') and OtherAppChosen() then begin
    WizardForm.FinishedLabel.Caption := 'GPX편집기를 설치했습니다.' + #13#10#13#10 +
      '이 PC에서는 GPX 파일을 열 프로그램이 이미 다른 앱으로 정해져 있습니다. 바꾸려면 GPX 파일을 오른쪽 클릭하고 ' +
      '연결 프로그램 > 다른 앱 선택에서 GPX편집기를 고른 뒤, 항상 이 앱을 쓰도록 정해 주세요.';
    WizardForm.FinishedLabel.AdjustHeight();
    WizardForm.RunList.Top := WizardForm.FinishedLabel.Top + WizardForm.FinishedLabel.Height + ScaleY(12);
  end;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
var
  Current: String;
begin
  if (CurUninstallStep = usUninstall) and RegQueryStringValue(HKA, 'Software\Classes\.gpx', '', Current)
      and (Current = 'GPXEditor.gpx') then begin
    RegDeleteValue(HKA, 'Software\Classes\.gpx', '');
  end;
end;
