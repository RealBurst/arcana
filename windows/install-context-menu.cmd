@echo off
rem Adds the "Arcana" menu to the right-click menu of Windows Explorer (current
rem user only, no administrator rights needed):
rem   on files:   Extract here, Extract to a folder named after the archive,
rem               Add to archive..., List content, Information
rem   on folders: Add to archive...
rem The entries of Arcana 1.2 (Arcana Unpack / List / Info) are removed.
rem The texts follow the Windows display language (English, French, Dutch,
rem German, Spanish). Keep this script next to Arcana-vX.Y.Z.jar; run it again
rem after moving the Arcana folder (not after replacing the jar by a new version).
rem On Windows 11 the menu is under "Show more options" (or Shift+F10).
setlocal
set "DIR=%~dp0"
if not exist "%DIR%Arcana-v*.jar" (
    echo No Arcana jar found in "%DIR%": keep this script next to Arcana-vX.Y.Z.jar.
    pause
    exit /b 1
)
where javaw >nul 2>nul
if errorlevel 1 (
    echo javaw.exe not found: install Java 8 or later, or add its bin folder to the PATH.
    pause
    exit /b 1
)
rem The folder is passed without its last backslash (a backslash before a quote escapes it)
start "" javaw -cp "%DIR%*" be.stef.arcana.explorer.ExplorerMain install "%DIR:~0,-1%"
