@echo off
echo Checking Gradle installation...
if exist C:\gradle\gradle-8.11\bin\gradle.bat (
    echo GRADLE ALREADY INSTALLED
    C:\gradle\gradle-8.11\bin\gradle.bat --version
) else (
    echo Gradle not yet installed. Waiting for download to complete...
    timeout /t 60
    if exist C:\gradle\gradle-8.11\bin\gradle.bat (
        echo GRADLE INSTALLED SUCCESSFULLY
        C:\gradle\gradle-8.11\bin\gradle.bat --version
    ) else (
        echo ERROR: Gradle still not found after timeout
    )
)

