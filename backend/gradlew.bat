@echo off
setlocal
set "WRAPPER_DIR=%~dp0"
set "JAVA_EXEC=java.exe"
if defined JAVA_HOME set "JAVA_EXEC=%JAVA_HOME%\bin\java.exe"
"%JAVA_EXEC%" -classpath "%WRAPPER_DIR%gradle\wrapper\gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain %*
exit /b %ERRORLEVEL%
