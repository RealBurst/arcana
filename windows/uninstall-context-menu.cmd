@echo off
rem Removes the Arcana menu from the Explorer context menu (current user), and
rem the entries of Arcana 1.2 if any. Works without Java.
for %%K in (Arcana Arcana1Unpack Arcana2List Arcana3Info) do reg delete "HKCU\Software\Classes\*\shell\%%K" /f >nul 2>&1
reg delete "HKCU\Software\Classes\Directory\shell\Arcana" /f >nul 2>&1
echo Arcana menu removed from the Explorer context menu.
pause
