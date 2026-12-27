#!/bin/bash
# Ручной запуск JVM unit-тестов в одном процессе: песочница убивает дочерние
# JVM Gradle Test Executor, поэтому гоняем JUnitCore напрямую по скомпилированным классам.
# Перед этим: bash build-local.sh compileDebugUnitTestKotlin
set -u
cd "$(dirname "$0")/app" || exit 1
JAVA="$HOME/workspace/toolchain/jdk-17.0.21.1+2/bin/java"
LM="$HOME/workspace/local-maven"
CP="build/tmp/kotlin-classes/debugUnitTest:build/tmp/kotlin-classes/debug"
CP="$CP:$LM/junit/junit/4.13.2/junit-4.13.2.jar"
CP="$CP:$LM/org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar"
CP="$CP:$LM/org/json/json/20240303/json-20240303.jar"
CP="$CP:$LM/org/jetbrains/kotlin/kotlin-stdlib/2.0.21/kotlin-stdlib-2.0.21.jar"
CP="$CP:$LM/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.9.0/kotlinx-coroutines-core-jvm-1.9.0.jar"
CP="$CP:$LM/org/jetbrains/kotlinx/kotlinx-coroutines-android/1.9.0/kotlinx-coroutines-android-1.9.0.jar"
CP="$CP:$LM/com/google/zxing/core/3.5.3/core-3.5.3.jar"
CP="$CP:$HOME/workspace/android-sdk/platforms/android-35/android.jar"
CLASSES=$(cd build/tmp/kotlin-classes/debugUnitTest && find com/questhorror -maxdepth 1 -name "*Test.class" | sed 's|/|.|g;s|\.class$||' | sort)
echo "Тестовые классы: $CLASSES"
"$JAVA" -Xmx900m -cp "$CP" org.junit.runner.JUnitCore $CLASSES
