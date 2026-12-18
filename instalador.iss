; Instalador do Omn9 (Inno Setup) - instala por usuario, sem admin.
; Dados ficam em %APPDATA%\Omn9 e sobrevivem a atualizar/desinstalar.
#define MyAppName "Omn9"
#define MyAppVersion "1.9.1"
#define MyAppPublisher "Eduardo Alves"
#define MyAppExeName "Omn9.exe"

[Setup]
AppId={{8E7B2C4A-9D31-4F6E-A5B2-0123456789AB}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppPublisher={#MyAppPublisher}
DefaultDirName={localappdata}\Programs\Omn9
DefaultGroupName=Omn9
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
OutputDir=dist
OutputBaseFilename=Omn9-Instalador
SetupIconFile=omn9.ico
UninstallDisplayIcon={app}\{#MyAppExeName}
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes
RestartApplications=no

[Languages]
Name: "brazilianportuguese"; MessagesFile: "compiler:Languages\BrazilianPortuguese.isl"

[Tasks]
Name: "desktopicon"; Description: "Criar atalho na área de trabalho"; GroupDescription: "Atalhos:"
Name: "autostart"; Description: "Iniciar o Omn9 com o Windows (na bandeja)"; GroupDescription: "Inicialização:"; Flags: unchecked

[Files]
Source: "dist\Omn9.exe"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{group}\Omn9"; Filename: "{app}\{#MyAppExeName}"
Name: "{autodesktop}\Omn9"; Filename: "{app}\{#MyAppExeName}"; Tasks: desktopicon

[Registry]
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "Omn9"; ValueData: """{app}\{#MyAppExeName}"" --bandeja"; Tasks: autostart; Flags: uninsdeletevalue

[Run]
Filename: "{app}\{#MyAppExeName}"; Description: "Abrir o Omn9 agora"; Flags: nowait postinstall skipifsilent
