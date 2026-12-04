@echo off
setlocal EnableExtensions EnableDelayedExpansion
rem ============================================================================
rem  Issue license keys through the admin API.
rem
rem    issue-key.bat [ile] [email] [dni_waznosci] [plan]
rem
rem  Przyklady:
rem    issue-key.bat                          1 klucz, bezterminowy, standard
rem    issue-key.bat 5                        5 kluczy
rem    issue-key.bat 1 kupujacy@x.pl 365      1 klucz na rok
rem    issue-key.bat 1 kupujacy@x.pl 365 lifetime
rem
rem  ADMIN_SECRET jest czytany z .dev.vars lezacego obok tego pliku, wiec nie
rem  trafia do repo. Nadpiszesz go zmienn srodowiskowa ADMIN_SECRET.
rem  Adres workera: zmienna EUCA_WORKER albo wartosc domyslna ponizej.
rem ============================================================================

set "WORKER=https://eucaliptus-license.euca-lic-9f3k.workers.dev"
if not "%EUCA_WORKER%"=="" set "WORKER=%EUCA_WORKER%"

set "COUNT=%~1"
if "%COUNT%"=="" set "COUNT=1"

set "EMAIL=%~2"

set "DAYS=%~3"
if "%DAYS%"=="" set "DAYS=0"

set "PLAN=%~4"
if "%PLAN%"=="" set "PLAN=standard"

rem --- admin secret: zmienna srodowiskowa ma pierwszenstwo -------------------
if "%ADMIN_SECRET%"=="" (
    if not exist "%~dp0.dev.vars" (
        echo [BLAD] Brak .dev.vars obok issue-key.bat i pusty ADMIN_SECRET.
        echo        Ustaw ADMIN_SECRET w zmiennych srodowiskowych albo uruchom
        echo        node scripts/setup-local.mjs.
        goto :koniec
    )
    for /f "usebackq tokens=1* delims==" %%A in ("%~dp0.dev.vars") do (
        if /i "%%A"=="ADMIN_SECRET" (
            set "ADMIN_SECRET=%%B"
            set "ADMIN_SECRET=!ADMIN_SECRET:"=!"
        )
    )
)

if "%ADMIN_SECRET%"=="" (
    echo [BLAD] Nie znaleziono ADMIN_SECRET.
    goto :koniec
)

rem --- cialo zadania do pliku tymczasowego: nie ma problemow z cudzyslowami ---
set "BODY=%TEMP%\euca-key-%RANDOM%%RANDOM%.json"
> "%BODY%" echo {"count":%COUNT%,"email":"%EMAIL%","expiresInDays":%DAYS%,"plan":"%PLAN%"}

echo.
echo Worker : %WORKER%
echo Klucze : %COUNT%   Plan: %PLAN%   Waznosc: %DAYS% dni   Email: %EMAIL%
echo.

curl.exe -sS -X POST "%WORKER%/admin/keys" ^
    -H "X-Admin-Secret: %ADMIN_SECRET%" ^
    -H "content-type: application/json" ^
    -d "@%BODY%"

set "CURL_EXIT=%ERRORLEVEL%"
del "%BODY%" >nul 2>&1

if not "%CURL_EXIT%"=="0" (
    echo.
    echo [BLAD] curl zwrocil kod %CURL_EXIT%.
)

echo.
echo --- co zrobic z kluczem -------------------------------------------------
echo W grze:  .license ECA-XXXX-XXXX-XXXX-XXXX
echo Klucz zostaje przypisany do maszyny przy pierwszym uruchomieniu.

:koniec
rem Zatrzymaj okno, gdy plik odpalono dwuklikiem. findstr.exe jest w System32,
rem wiec nie zostanie przepisany przez POSIX-owy find z Git Bash.
echo %cmdcmdline% | findstr.exe /i /c:"%~nx0" >nul 2>&1 && pause
endlocal
