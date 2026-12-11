@echo off
setlocal EnableExtensions
rem Compiles the Vulkan SPIR-V shaders in src\Engines. DXC is resolved from DXC_PATH, VULKAN_SDK, then PATH.
rem Set SPV_OUT_DIR to write compiled files to a different directory.
set "FAILED=0"
set "PUSHED="
set "DXC="
set "OUTPUT_DIR=%~dp0src\Engines"
if defined SPV_OUT_DIR set "OUTPUT_DIR=%SPV_OUT_DIR%"
for %%D in ("%OUTPUT_DIR%") do set "OUTPUT_DIR=%%~fD"

if defined DXC_PATH if exist "%DXC_PATH%" set "DXC=%DXC_PATH%"
if not defined DXC if defined VULKAN_SDK if exist "%VULKAN_SDK%\Bin\dxc.exe" set "DXC=%VULKAN_SDK%\Bin\dxc.exe"
if not defined DXC for /f "delims=" %%D in ('where dxc 2^>nul') do if not defined DXC set "DXC=%%D"
if not defined DXC (
    echo [ERROR] DXC was not found. Set DXC_PATH, install the Vulkan SDK, or add dxc.exe to PATH.
    set "FAILED=1"
    goto :finish
)

if not exist "%OUTPUT_DIR%\" (
    mkdir "%OUTPUT_DIR%"
    if errorlevel 1 (
        echo [ERROR] Cannot create output folder: "%OUTPUT_DIR%"
        set "FAILED=1"
        goto :finish
    )
)

if not exist "%~dp0src\Engines\" (
    echo [ERROR] Shader folder not found: "%~dp0src\Engines"
    set "FAILED=1"
    goto :finish
)
pushd "%~dp0src\Engines"
if errorlevel 1 (
    echo [ERROR] Cannot enter the shader folder: "%~dp0src\Engines"
    set "FAILED=1"
    goto :finish
)
set "PUSHED=1"

call :build DDAEngine dda_render
call :build Raster3DEngine r3d_render
call :build SRCEngine src_render
call :build RayMarchingEngine rm_render
call :build MoriartyEngine mo_render
call :build RayTracingEngine rt_render

:finish
if defined PUSHED popd
if "%FAILED%"=="0" (
    echo All shaders compiled successfully.
) else (
    echo One or more shaders failed to compile.
)
set "RESULT=%FAILED%"
if /i "%~1"=="--pause" pause
endlocal & exit /b %RESULT%

:build
echo Compiling %~1 ^(%~2^)...
"%DXC%" -spirv -T cs_6_0 -E %~2 -fspv-target-env=vulkan1.1 -fvk-t-shift 1 0 -fvk-u-shift 17 0 -O3 -Fo "%OUTPUT_DIR%\%~1.spv.tmp" "%~1.hlsl"
if errorlevel 1 goto :build_failed
if not exist "%OUTPUT_DIR%\%~1.spv.tmp" goto :build_failed
move /y "%OUTPUT_DIR%\%~1.spv.tmp" "%OUTPUT_DIR%\%~1.spv" >nul
if errorlevel 1 goto :build_failed
echo [OK] %OUTPUT_DIR%\%~1.spv
exit /b 0

:build_failed
echo [ERROR] Failed to compile %~1 (%~2).
if exist "%OUTPUT_DIR%\%~1.spv.tmp" del /q "%OUTPUT_DIR%\%~1.spv.tmp"
set "FAILED=1"
exit /b 1
