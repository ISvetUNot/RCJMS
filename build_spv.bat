@echo off
rem Compiles src\Engines\*.hlsl to *.spv for the Vulkan backend (needs dxc from the Vulkan SDK).
rem Put this file next to the "src" folder. DXC is taken from DXC_PATH, then VULKAN_SDK, then PATH.
setlocal
set "DXC=dxc"
if defined VULKAN_SDK if exist "%VULKAN_SDK%\Bin\dxc.exe" set "DXC=%VULKAN_SDK%\Bin\dxc.exe"
if defined DXC_PATH set "DXC=%DXC_PATH%"
cd /d "%~dp0src\Engines"
set FAILED=0
call :build DDAEngine dda_render
call :build Raster3DEngine r3d_render
call :build SRCEngine src_render
call :build RayMarchingEngine rm_render
call :build MoriartyEngine mo_render
call :build RayTracingEngine rt_render
if "%FAILED%"=="0" (echo All shaders compiled.) else (echo Some shaders FAILED.)
pause
exit /b %FAILED%

:build
echo Compiling %1 (%2)...
"%DXC%" -spirv -T cs_6_0 -E %2 -fspv-target-env=vulkan1.1 -fvk-t-shift 1 0 -fvk-u-shift 17 0 -O3 -Fo "%1.spv" "%1.hlsl"
if errorlevel 1 set FAILED=1
exit /b
