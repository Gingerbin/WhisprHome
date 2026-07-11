@ECHO OFF
SETLOCAL
SET DIR=%~dp0
SET JAR=%DIR%gradle\wrapper\gradle-wrapper.jar
IF NOT EXIST "%JAR%" (
  ECHO Missing gradle-wrapper.jar. Open android\ in Android Studio to sync the project.
  EXIT /B 1
)
java -classpath "%JAR%" org.gradle.wrapper.GradleWrapperMain %*
