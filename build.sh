#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "$0")" && pwd)"
PLUGIN_YML="$SCRIPT_DIR/src/main/resources/plugin.yml"
POM="$SCRIPT_DIR/pom.xml"
JAR="$SCRIPT_DIR/build-target/ArrowV2.jar"

if ! command -v mvn >/dev/null 2>&1; then
    printf '%s\n' 'Maven was not found on PATH. Install Maven and make the mvn command available.' >&2
    exit 1
fi
MAVEN="$(command -v mvn)"

if [[ ! -f "$PLUGIN_YML" ]]; then
    printf 'Missing plugin.yml: %s\n' "$PLUGIN_YML" >&2
    exit 1
fi

read_plugin_version() {
    local line
    while IFS= read -r line || [[ -n "$line" ]]; do
        line="${line%$'\r'}"
        if [[ "$line" =~ ^version:[[:blank:]]*([a-z]{5})[[:blank:]]*$ ]]; then
            printf '%s' "${BASH_REMATCH[1]}"
            return 0
        fi
    done < "$PLUGIN_YML"
    return 1
}

current_version="$(read_plugin_version)" || {
    printf '%s\n' 'plugin.yml must contain a five-letter lowercase version, for example: version: aaaaf' >&2
    exit 1
}

next_version="$current_version"
alphabet='abcdefghijklmnopqrstuvwxyz'
position=4
while (( position >= 0 )); do
    current_letter="${next_version:position:1}"
    if [[ "$current_letter" == z ]]; then
        next_version="${next_version:0:position}a${next_version:position+1}"
        position=$((position - 1))
        continue
    fi

    remaining_letters=${alphabet#*"$current_letter"}
    next_letter="${remaining_letters:0:1}"
    next_version="${next_version:0:position}${next_letter}${next_version:position+1}"
    break
done

if (( position < 0 )); then
    printf '%s\n' 'The five-letter build code space is exhausted.' >&2
    exit 1
fi

backup_file="$(mktemp)"
cp -p -- "$PLUGIN_YML" "$backup_file"
build_succeeded=0

restore_plugin_yml() {
    if (( build_succeeded == 0 )); then
        cp -p -- "$backup_file" "$PLUGIN_YML"
    fi
    rm -f -- "$backup_file"
}
trap restore_plugin_yml EXIT

sed -i -E "s/^(version:[[:blank:]]*)$current_version([[:blank:]]*\\r?)$/\\1$next_version\\2/" "$PLUGIN_YML"
updated_version="$(read_plugin_version)" || {
    printf '%s\n' 'Could not update the version in plugin.yml.' >&2
    exit 1
}
if [[ "$updated_version" != "$next_version" ]]; then
    printf '%s\n' 'Could not update the version in plugin.yml.' >&2
    exit 1
fi

if "$MAVEN" -f "$POM" package -DskipTests; then
    :
else
    maven_status=$?
    printf 'Maven package failed with exit code %s. Restored the previous plugin.yml version.\n' "$maven_status" >&2
    exit "$maven_status"
fi

if [[ ! -f "$JAR" ]]; then
    printf '%s\n' 'Maven completed without producing build-target/ArrowV2.jar. Restored the previous plugin.yml version.' >&2
    exit 1
fi

build_succeeded=1
printf 'Built build-target/ArrowV2.jar (version %s)\n' "$next_version"
