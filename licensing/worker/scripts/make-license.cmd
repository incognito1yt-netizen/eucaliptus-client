@echo off
rem Convenience wrapper for make-license.ps1 (works from cmd.exe).
rem   make-license.cmd
rem   make-license.cmd -Count 5 -Plan standard -Days 365 -Email buyer@example.com
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0make-license.ps1" %*