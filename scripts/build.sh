#!/usr/bin/env bash
set -euo pipefail

JDK=""
ZOMBIE_BUDDY=""
VIEWPOINT=""
GAME=""
SKIP_PACKAGE=false

print_usage() {
	cat <<EOF
Usage: $(basename "$0") --jdk <path> --zombie-buddy <path> --viewpoint <path> --game <path> [--skip-package]

Required arguments:
  --jdk <path>            Path to JDK root directory (must contain bin/javac and bin/jar)
  --zombie-buddy <path>   Path to ZombieBuddy jar or class directory
  --viewpoint <path>      Path to Viewpoint jar or class directory
  --game <path>           Path to Project Zomboid jar or class directory

Optional arguments:
  --skip-package          Only build staged JAR without copying to 42/media/java/client/
  -h, --help              Show this help message
EOF
}

error_exit() {
	echo "Error: $1" >&2
	exit 1
}

while [[ $# -gt 0 ]]; do
	case "$1" in
	--jdk)
		[[ $# -lt 2 ]] && error_exit "Option --jdk requires a path argument."
		JDK="$2"
		shift 2
		;;
	--zombie-buddy)
		[[ $# -lt 2 ]] && error_exit "Option --zombie-buddy requires a path argument."
		ZOMBIE_BUDDY="$2"
		shift 2
		;;
	--viewpoint)
		[[ $# -lt 2 ]] && error_exit "Option --viewpoint requires a path argument."
		VIEWPOINT="$2"
		shift 2
		;;
	--game)
		[[ $# -lt 2 ]] && error_exit "Option --game requires a path argument."
		GAME="$2"
		shift 2
		;;
	--skip-package)
		SKIP_PACKAGE=true
		shift
		;;
	-h | --help)
		print_usage
		exit 0
		;;
	*)
		echo "Error: Unknown option '$1'" >&2
		print_usage
		exit 1
		;;
	esac
done

[[ -z "$JDK" ]] && error_exit "Missing required argument: --jdk <path>"
[[ -z "$ZOMBIE_BUDDY" ]] && error_exit "Missing required argument: --zombie-buddy <path>"
[[ -z "$VIEWPOINT" ]] && error_exit "Missing required argument: --viewpoint <path>"
[[ -z "$GAME" ]] && error_exit "Missing required argument: --game <path>"

[[ ! -d "$JDK" ]] && error_exit "JDK directory does not exist: $JDK"

JAVAC="$JDK/bin/javac"
JAR="$JDK/bin/jar"

[[ ! -f "$JAVAC" ]] && error_exit "javac not found at: $JAVAC"
[[ ! -x "$JAVAC" ]] && error_exit "javac is not executable: $JAVAC"
[[ ! -f "$JAR" ]] && error_exit "jar not found at: $JAR"
[[ ! -x "$JAR" ]] && error_exit "jar is not executable: $JAR"

for dep_name in "ZombieBuddy:$ZOMBIE_BUDDY" "Viewpoint:$VIEWPOINT" "Game:$GAME"; do
	name="${dep_name%%:*}"
	path="${dep_name#*:}"
	if [[ ! -e "$path" ]]; then
		error_exit "$name dependency not found at: $path"
	fi
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(realpath "$SCRIPT_DIR/..")"
SRC_DIR="$REPO/java/src"

[[ ! -d "$SRC_DIR" ]] && error_exit "Source directory not found: $SRC_DIR"

mapfile -t SOURCES < <(find "$SRC_DIR" -type f -name '*.java')
if [[ ${#SOURCES[@]} -eq 0 ]]; then
	error_exit "No .java source files found in: $SRC_DIR"
fi

BUILD_ROOT="$REPO/java/build"
CLASSES="$BUILD_ROOT/classes"
STAGED="$BUILD_ROOT/OldPoint.jar"
OUTPUT="$(realpath -m "$SCRIPT_DIR/../42/media/java/client/OldPoint.jar")"

if [[ "$(realpath -m "$CLASSES")" != "$(realpath -m "$BUILD_ROOT/classes")" ]]; then
	error_exit "Unexpected build output path: $CLASSES"
fi

rm -rf "$CLASSES"
mkdir -p "$CLASSES"

echo "Compiling ${#SOURCES[@]} Java source files..."
if ! "$JAVAC" --release 17 -encoding UTF-8 -classpath "$ZOMBIE_BUDDY:$VIEWPOINT:$GAME" -d "$CLASSES" "${SOURCES[@]}"; then
	error_exit "OldPoint Java compilation failed."
fi

echo "Packaging JAR..."
if ! "$JAR" --create --file "$STAGED" -C "$CLASSES" .; then
	error_exit "OldPoint JAR packaging failed."
fi

if [[ "$SKIP_PACKAGE" == false ]]; then
	mkdir -p "$(dirname "$OUTPUT")"
	cp -f "$STAGED" "$OUTPUT"
	echo "Success! Packaged: $OUTPUT"
else
	echo "Success! Built staged JAR: $STAGED"
fi
