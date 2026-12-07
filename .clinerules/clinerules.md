## Окружение и сборка (Windows)
- Для команд проекта (git, gradle, adb) используй ТОЛЬКО встроенный инструмент `run_commands`, НЕ используй `desktop-commander`.
- Инструменты на диске D:
  - JAVA_HOME: `D:\jdk-17.0.12`
  - ANDROID_HOME: `D:\android-sdk`
  - ADB: `D:\android-sdk\platform-tools\adb.exe`
  - Gradle: используй `.\gradlew.bat` из корня проекта (если его нет — `D:\gradle-9.9.0\bin\gradle.bat`).
- Перед запуском сборки или adb в PowerShell выставляй переменные окружения в той же команде:
  `$env:JAVA_HOME="D:\jdk-17.0.12"; $env:ANDROID_HOME="D:\android-sdk"; $env:Path="D:\jdk-17.0.12\bin;D:\android-sdk\platform-tools;$env:Path"; .\gradlew.bat :app:assembleDebug`
- После любых правок кода обязательно запускай сборку `:app:assembleDebug` и убеждайся, что билд зелёный.