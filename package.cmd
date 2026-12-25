@echo off
setlocal
cd /d "%~dp0"
if exist dist (echo Please move the existing dist folder before building. & exit /b 1)
if not exist target\township-incentive.jar (echo Run mvn clean package first. & exit /b 1)
mkdir dist
jlink --add-modules java.se,jdk.unsupported,jdk.crypto.ec,jdk.charsets,jdk.localedata,jdk.management,jdk.naming.dns,jdk.zipfs --include-locales=en,zh,zh-CN --strip-debug --no-header-files --no-man-pages --compress=2 --output dist\runtime || exit /b 1
%SystemRoot%\Microsoft.NET\Framework\v4.0.30319\csc.exe /nologo /codepage:65001 /target:winexe /out:dist\township-incentive.exe Launcher.cs || exit /b 1
for %%f in (target\township-incentive.jar debug.cmd README.md init-mysql.sql) do copy %%f dist\ || exit /b 1
echo Package ready: dist
