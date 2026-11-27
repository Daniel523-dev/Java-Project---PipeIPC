@echo off
setlocal EnableExtensions
cd /d "%~dp0"

if not defined MSVC_DIR set "MSVC_DIR=%OneDrive%\APPS\MSVC"
if exist "%MSVC_DIR%\setup_x64.bat" call "%MSVC_DIR%\setup_x64.bat" || goto :err
where cl >nul 2>&1 || (echo cl.exe not found. Run from an MSVC developer prompt.&goto :err)
where curl >nul 2>&1 || (echo curl.exe not found.&goto :err)

if not defined JAVA_HOME (
  for /f "delims=" %%I in ('where javac 2^>nul') do if not defined JAVA_HOME set "JAVA_HOME=%%~dpI.."
)
if not defined JAVA_HOME (echo JAVA_HOME is not set and javac was not found.&goto :err)
for %%I in ("%JAVA_HOME%") do set "JAVA_HOME=%%~fI"
set "JBIN=%JAVA_HOME%\bin"
if not exist "%JBIN%\javac.exe" (echo JDK javac.exe not found.&goto :err)
if not exist "%JAVA_HOME%\include\jni.h" (echo JDK JNI headers not found.&goto :err)

if exist build rmdir /s /q build
mkdir build\blake3 || goto :err
pushd build

echo Fetching BLAKE3...
curl -fsSL "https://raw.githubusercontent.com/BLAKE3-team/BLAKE3/1.5.5/c/blake3.h" -o blake3\blake3.h || goto :fail
curl -fsSL "https://raw.githubusercontent.com/BLAKE3-team/BLAKE3/1.5.5/c/blake3_impl.h" -o blake3\blake3_impl.h || goto :fail
curl -fsSL "https://raw.githubusercontent.com/BLAKE3-team/BLAKE3/1.5.5/c/blake3.c" -o blake3\blake3.c || goto :fail
curl -fsSL "https://raw.githubusercontent.com/BLAKE3-team/BLAKE3/1.5.5/c/blake3_dispatch.c" -o blake3\blake3_dispatch.c || goto :fail
curl -fsSL "https://raw.githubusercontent.com/BLAKE3-team/BLAKE3/1.5.5/c/blake3_portable.c" -o blake3\blake3_portable.c || goto :fail

echo Compiling native transport...
cl /nologo /c /TC /O2 /MD /DBLAKE3_NO_SSE2 /DBLAKE3_NO_SSE41 /DBLAKE3_NO_AVX2 /DBLAKE3_NO_AVX512 /Iblake3 blake3\blake3.c blake3\blake3_dispatch.c blake3\blake3_portable.c || goto :fail
cl /nologo /c /std:c++20 /O2 /EHsc /MD /W3 /permissive- /DNOMINMAX /DWIN32_LEAN_AND_MEAN /I..\src /Iblake3 ..\src\pipeipc.cpp || goto :fail

echo Building JNI library...
cl /nologo /LD /std:c++20 /O2 /EHsc /MD /W3 /DNOMINMAX /DWIN32_LEAN_AND_MEAN /I..\src /Iblake3 /I"%JAVA_HOME%\include" /I"%JAVA_HOME%\include\win32" ..\src\jni.cpp pipeipc.obj blake3.obj blake3_dispatch.obj blake3_portable.obj bcrypt.lib ole32.lib /Fe:pipeipc_jni.dll || goto :fail

echo Compiling Java API...
mkdir java
"%JBIN%\javac.exe" -Xlint:unchecked -d java ..\src\MessageListener.java ..\src\Message.java ..\src\Server.java ..\src\Client.java ..\src\SharedVarsBackend.java ..\src\SharedVars.java ..\src\JavaExample.java || goto :fail
echo Running integration example...
"%JBIN%\java.exe" "-Djava.library.path=%CD%" -cp java JavaExample || goto :fail
"%JBIN%\jar.exe" cf pipeipc.jar -C java . || goto :fail

popd
copy /y build\pipeipc_jni.dll . >nul || goto :err
copy /y build\pipeipc.jar . >nul || goto :err
rmdir /s /q build
echo Build successful.
exit /b 0

:fail
echo Build FAILED.
popd
exit /b 1

:err
echo Build FAILED.
exit /b 1
