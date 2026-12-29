# Shared by the skill scripts. Works in Git Bash on Windows, and on Linux and macOS.
export MSYS_NO_PATHCONV=1
cd "$(dirname "${BASH_SOURCE[0]}")/../../../.." || exit 1

if [ -z "$JAVA_HOME" ] && [ -d "/c/Program Files/Android/Android Studio/jbr" ]; then
  export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
fi

# Reads only the SDK folder. The other lines of this file are secret.
SDK=$(sed -n 's/^sdk\.dir=//p' local.properties | tr -d '\r' | sed 's/\\\(.\)/\1/g; s#\\#/#g')
[ -n "$SDK" ] || SDK=$ANDROID_HOME
[ -d "$SDK" ] || { echo "The Android SDK wasn't found. Set sdk.dir in local.properties."; exit 1; }
tool() { if [ -f "$SDK/$1.exe" ]; then echo "$SDK/$1.exe"; else echo "$SDK/$1"; fi; }
ADB=$(tool platform-tools/adb)
LOGS=build/skill-logs
mkdir -p "$LOGS"

# Runs Gradle with its long output in a file, and shows only what matters.
gradle_run() {
  local log=$LOGS/gradle.log result
  ./gradlew "$@" --continue --console=plain > "$log" 2>&1
  result=$?
  grep -E '^e: |FAILED|^BUILD|What went wrong' "$log" | cut -c1-250
  [ $result = 0 ] || echo "Gradle failed. Full output: $log"
  return $result
}
