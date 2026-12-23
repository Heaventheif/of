#!/usr/bin/env bash
# Runs the OpenFileManager test suites against a source tree.
# Test staging is recoverable after ordinary failures and abrupt process death.
set -euo pipefail

PKG=$(cd "$(dirname "$0")" && pwd)
SOURCE=${1:-}
if [ -z "$SOURCE" ]; then
    echo "usage: $0 <source-dir> [--all]" >&2
    exit 2
fi
SOURCE=$(cd "$SOURCE" && pwd)
ALL=0
[ "${2:-}" = "--all" ] && ALL=1

BACKUP="$PKG/.backup"
LOCK="$PKG/.run.lock"

# Serialize staging runs. A stale lock left by SIGKILL is reclaimed only
# when its recorded owner PID is demonstrably no longer alive.
if ! mkdir "$LOCK" 2>/dev/null; then
    owner=""
    [ -f "$LOCK/pid" ] && owner=$(cat "$LOCK/pid" 2>/dev/null || true)
    if [[ "$owner" =~ ^[0-9]+$ ]] && kill -0 "$owner" 2>/dev/null; then
        echo "another test run is active (pid $owner); refusing to modify the source tree" >&2
        exit 2
    fi
    if [ -n "$owner" ]; then
        rm -rf "$LOCK"
        mkdir "$LOCK" 2>/dev/null || {
            echo "could not reclaim stale test-run lock" >&2
            exit 2
        }
    else
        echo "test-run lock exists without a readable owner; inspect $LOCK before retrying" >&2
        exit 2
    fi
fi
printf '%s\n' "$$" > "$LOCK/pid"


recover_previous_run() {
    [ -d "$BACKUP" ] || return 0
    local state="$BACKUP/staged-modules"
    if [ ! -f "$state" ]; then
        echo "recovery data exists without a state file: $BACKUP; refusing destructive cleanup" >&2
        return 1
    fi
    local entry module had_original target saved
    while IFS= read -r entry || [ -n "$entry" ]; do
        [ -n "$entry" ] || continue
        module=${entry%%:*}
        had_original=${entry##*:}
        case "$module" in app|core|imageedit|ops|reader|ui) ;; *)
            echo "invalid module in recovery state: $module" >&2; return 1;;
        esac
        target="$SOURCE/$module/src/test"
        saved="$BACKUP/$module/test"
        if [ -d "$saved" ]; then
            rm -rf "$target"
            mkdir -p "$(dirname "$target")"
            mv "$saved" "$target"
        elif [ "$had_original" = "0" ]; then
            # The source had no test tree before staging; remove only our staged copy.
            rm -rf "$target"
        elif [ "$had_original" = "1" ]; then
            # Backup copy was not atomically committed; the original source
            # tree was deliberately left in place until that commit completed.
            :
        else
            echo "invalid recovery state for $module" >&2
            return 1
        fi
    done < "$state"
    rm -rf "$BACKUP"
}

restore() {
    local status=$?
    trap - EXIT INT TERM
    if ! recover_previous_run; then
        echo "WARNING: test staging recovery is incomplete; preserved $BACKUP for manual recovery" >&2
        status=1
    fi
    rm -rf "$LOCK"
    exit "$status"
}
trap restore EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

# Recover a previous interrupted run before checking the source manifest.
recover_previous_run
python3 "$PKG/verify_manifest.py" "$SOURCE"

mkdir -p "$BACKUP"
: > "$BACKUP/staged-modules"

for module in app core imageedit ops reader ui; do
    suite="$PKG/suites/$module/src/test"
    [ -d "$suite" ] || continue
    target="$SOURCE/$module/src/test"
    mkdir -p "$(dirname "$target")"
    had_original=0
    { [ -e "$target" ] || [ -L "$target" ]; } && had_original=1
    # Persist intent before touching the source. Copy to a temporary sibling
    # and rename only after a complete copy, leaving the original untouched
    # if the copy is interrupted.
    printf '%s:%s\n' "$module" "$had_original" >> "$BACKUP/staged-modules"
    if [ "$had_original" = "1" ]; then
        mkdir -p "$BACKUP/$module"
        tmp="$BACKUP/$module/test.tmp.$$"
        rm -rf "$tmp"
        cp -a "$target" "$tmp"
        mv "$tmp" "$BACKUP/$module/test"
        rm -rf "$target"
    fi
    cp -a "$suite" "$target"
done

cd "$SOURCE"
if [ -x ./gradlew ]; then
    GRADLE=(./gradlew)
else
    GRADLE=(bash ./gradlew)
fi
if [ "$ALL" = 1 ]; then
    "${GRADLE[@]}" --no-daemon :core:test :ops:test \
        :app:testDebugUnitTest :reader:testDebugUnitTest \
        :imageedit:testDebugUnitTest :ui:testDebugUnitTest
else
    "${GRADLE[@]}" --no-daemon :core:test :ops:test
fi
