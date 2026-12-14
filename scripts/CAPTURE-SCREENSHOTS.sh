#!/usr/bin/env bash
# ------------------------------------------------------------------
# CAPTURE-SCREENSHOTS.sh
#
# Automated screenshot capture pipeline for README.md, Nextra docs,
# and Google Play Store assets.
#
# Drives ScreenshotCaptureAndroidTest on an AVD (default:
# Medium_Phone_API_35) or connected physical device with Android
# System UI Demo Mode enabled, pulls captured PNGs, converts docs
# assets to JPEG in docs/public/images/, and refreshes PNGs in
# docs/public/images/4playstore/.
#
# Usage:
#   ./scripts/CAPTURE-SCREENSHOTS.sh [options]
#
# Options:
#   -e, --emulator-name <avd>   AVD name to launch (default: Medium_Phone_API_35)
#   -d, --real-device           Use an already connected physical device / emulator
#   -S, --serial <id>           Target a specific adb device serial
#   -s, --show-emulator         Launch emulator with a visible window
#   -l, --lang <en|fr>          App UI language (default: en; fr writes to fr/ subfolders with -fr suffix)
#   -o, --only <filter>         Comma-separated substring filter (e.g. presets,curl)
#   -p, --playstore-only        Capture and update only the 11 Play Store PNGs (skips docs JPEGs)
#       --no-playstore          Skip refreshing docs/public/images/4playstore/*.png
#   -k, --keep-emulator         Keep auto-started emulator running on exit
#   -h, --help                  Show this help message
#
# Examples:
#   ./scripts/CAPTURE-SCREENSHOTS.sh
#   ./scripts/CAPTURE-SCREENSHOTS.sh -e Medium_Phone_API_35 --show-emulator
#   ./scripts/CAPTURE-SCREENSHOTS.sh --only presets,bulk_comparison --no-playstore
#   ./scripts/CAPTURE-SCREENSHOTS.sh --playstore-only --lang fr
#   ./scripts/CAPTURE-SCREENSHOTS.sh --real-device --lang fr
# ------------------------------------------------------------------

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

APP_ID="io.github.mobilutils.ntp_dig_ping_more"
TEST_CLASS="${APP_ID}.ScreenshotCaptureAndroidTest"
REMOTE_REL_DIR="files/screenshots"
RAW_OUT_DIR="${REPO_ROOT}/build/screenshots/raw"
DOCS_IMG_DIR="${REPO_ROOT}/docs/public/images"
PLAYSTORE_IMG_DIR="${DOCS_IMG_DIR}/4playstore"

AVD_NAME="Medium_Phone_API_35"
REAL_DEVICE=false
SHOW_EMULATOR=false
LANG_CODE="en"
FILTER=""
UPDATE_PLAYSTORE=true
PLAYSTORE_ONLY=false
KEEP_EMULATOR=false

EMULATOR_PID=""
STARTED_EMULATOR=false
SERIAL=""
TARGET_SERIAL=""
ORIG_WINDOW_SCALE="1.0"
ORIG_TRANSITION_SCALE="1.0"
ORIG_ANIMATOR_SCALE="1.0"
ORIG_STAY_ON=""

show_help() {
    sed -n '2,34p' "$0" | sed 's/^# \{0,1\}//'
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        -e|--emulator-name)
            AVD_NAME="$2"; shift 2 ;;
        -d|--real-device)
            REAL_DEVICE=true; shift ;;
        -S|--serial)
            TARGET_SERIAL="$2"; shift 2 ;;
        -s|--show-emulator)
            SHOW_EMULATOR=true; shift ;;
        -l|--lang)
            LANG_CODE="$2"; shift 2 ;;
        -o|--only)
            FILTER="$2"; shift 2 ;;
        -p|--playstore-only)
            PLAYSTORE_ONLY=true; shift ;;
        --no-playstore)
            UPDATE_PLAYSTORE=false; shift ;;
        -k|--keep-emulator)
            KEEP_EMULATOR=true; shift ;;
        -h|--help)
            show_help; exit 0 ;;
        *)
            echo "Unknown option: $1" >&2
            show_help >&2
            exit 1 ;;
    esac
done

if [[ "$LANG_CODE" != "en" && "$LANG_CODE" != "fr" ]]; then
    echo "Unsupported --lang '$LANG_CODE' (expected 'en' or 'fr')." >&2
    exit 1
fi

if [[ "$PLAYSTORE_ONLY" == true && "$UPDATE_PLAYSTORE" == false ]]; then
    echo "Error: Cannot combine --playstore-only with --no-playstore." >&2
    exit 1
fi

PLAYSTORE_FILTER="1_screencap_ntp,2_screencap_dig,3_screencap_ping,5_screencap_settings_top,6_screencap_bulkactions_comparison,7_screencap_traceroute,11_screencap_checkcert_expired,11_screencap_checkcert_chain,13_screencap_curl_good,14_screencap_applogs,15_screencap_presets_tab"
EFFECTIVE_FILTER="$FILTER"
if [[ "$PLAYSTORE_ONLY" == true && -z "$EFFECTIVE_FILTER" ]]; then
    EFFECTIVE_FILTER="$PLAYSTORE_FILTER"
fi

LANG_SUFFIX=""
LANG_SUBDIR=""
if [[ "$LANG_CODE" == "fr" ]]; then
    LANG_SUFFIX="-fr"
    LANG_SUBDIR="/fr"
fi
DOCS_OUT_DIR="${DOCS_IMG_DIR}${LANG_SUBDIR}"
PLAYSTORE_OUT_DIR="${PLAYSTORE_IMG_DIR}${LANG_SUBDIR}"

# Locate Android SDK tools
SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
ADB_BIN="$(command -v adb || true)"
if [[ -z "$ADB_BIN" && -x "$SDK_ROOT/platform-tools/adb" ]]; then
    ADB_BIN="$SDK_ROOT/platform-tools/adb"
fi
EMU_BIN="$(command -v emulator || true)"
if [[ -z "$EMU_BIN" && -x "$SDK_ROOT/emulator/emulator" ]]; then
    EMU_BIN="$SDK_ROOT/emulator/emulator"
fi

if [[ -z "$ADB_BIN" ]]; then
    echo "Error: 'adb' not found on PATH or under '$SDK_ROOT/platform-tools'." >&2
    exit 1
fi

cleanup() {
    if [[ -n "$SERIAL" ]]; then
        "$ADB_BIN" -s "$SERIAL" shell am broadcast -a com.android.systemui.demo -e command exit >/dev/null 2>&1 || true
        "$ADB_BIN" -s "$SERIAL" shell settings put global window_animation_scale "${ORIG_WINDOW_SCALE:-1.0}" >/dev/null 2>&1 || true
        "$ADB_BIN" -s "$SERIAL" shell settings put global transition_animation_scale "${ORIG_TRANSITION_SCALE:-1.0}" >/dev/null 2>&1 || true
        "$ADB_BIN" -s "$SERIAL" shell settings put global animator_duration_scale "${ORIG_ANIMATOR_SCALE:-1.0}" >/dev/null 2>&1 || true
        if [[ -n "$ORIG_STAY_ON" && "$ORIG_STAY_ON" != "null" ]]; then
            "$ADB_BIN" -s "$SERIAL" shell settings put global stay_on_while_plugged_in "$ORIG_STAY_ON" >/dev/null 2>&1 || true
        else
            "$ADB_BIN" -s "$SERIAL" shell svc power stayon false >/dev/null 2>&1 || true
        fi
    fi
    if [[ "$STARTED_EMULATOR" == true && "$KEEP_EMULATOR" == false && -n "$SERIAL" ]]; then
        echo "Stopping emulator ($SERIAL)..."
        "$ADB_BIN" -s "$SERIAL" emu kill >/dev/null 2>&1 || true
    fi
}
trap cleanup EXIT

# Select or boot target device
if [[ -n "$TARGET_SERIAL" ]]; then
    SERIAL="$TARGET_SERIAL"
elif [[ "$REAL_DEVICE" == true ]]; then
    # Prefer an actual physical device before falling back to any running emulator.
    SERIAL="$("$ADB_BIN" devices | awk '$1 !~ /^emulator-/ && $2 == "device" { print $1; exit }')"
    if [[ -z "$SERIAL" ]]; then
        SERIAL="$("$ADB_BIN" devices | awk '$2 == "device" { print $1; exit }')"
    fi
    if [[ -z "$SERIAL" ]]; then
        echo "Error: No connected device found in 'device' state." >&2
        exit 1
    fi
else
    SERIAL="$("$ADB_BIN" devices | awk '$1 ~ /^emulator-/ && $2 == "device" { print $1; exit }')"
    if [[ -z "$SERIAL" ]]; then
        if [[ -z "$EMU_BIN" ]]; then
            echo "Error: 'emulator' binary not found on PATH or under '$SDK_ROOT/emulator'." >&2
            exit 1
        fi
        echo "Starting AVD '$AVD_NAME'..."
        EMU_ARGS=(-avd "$AVD_NAME" -no-snapshot-save -no-boot-anim)
        if [[ "$SHOW_EMULATOR" == false ]]; then
            EMU_ARGS+=(-no-window)
        fi
        "$EMU_BIN" "${EMU_ARGS[@]}" >/tmp/capture-emulator.log 2>&1 &
        EMULATOR_PID=$!
        STARTED_EMULATOR=true

        echo "Waiting for emulator to appear in adb..."
        for _ in $(seq 1 60); do
            SERIAL="$("$ADB_BIN" devices | awk '$1 ~ /^emulator-/ && $2 == "device" { print $1; exit }')"
            if [[ -n "$SERIAL" ]]; then
                break
            fi
            sleep 2
        done
        if [[ -z "$SERIAL" ]]; then
            echo "Error: Emulator failed to come online. Check /tmp/capture-emulator.log" >&2
            exit 1
        fi
    fi
fi

echo "Using device: $SERIAL"
"$ADB_BIN" -s "$SERIAL" wait-for-device
echo "Waiting for Android boot completion..."
until [[ "$("$ADB_BIN" -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == "1" ]]; do
    sleep 2
done
sleep 2

# Prepare clean display, wake lock, Wi-Fi connectivity (AVDs), animations, and System UI Demo Mode
read_global_setting() {
    local val
    val="$("$ADB_BIN" -s "$SERIAL" shell settings get global "$1" 2>/dev/null | tr -d '\r')"
    if [[ -z "$val" || "$val" == "null" ]]; then
        echo "$2"
    else
        echo "$val"
    fi
}
ORIG_WINDOW_SCALE="$(read_global_setting window_animation_scale 1.0)"
ORIG_TRANSITION_SCALE="$(read_global_setting transition_animation_scale 1.0)"
ORIG_ANIMATOR_SCALE="$(read_global_setting animator_duration_scale 1.0)"
ORIG_STAY_ON="$(read_global_setting stay_on_while_plugged_in "")"

"$ADB_BIN" -s "$SERIAL" shell svc power stayon true >/dev/null 2>&1 || true
if [[ "$REAL_DEVICE" == false && "$SERIAL" == emulator-* ]]; then
    "$ADB_BIN" -s "$SERIAL" shell svc wifi enable >/dev/null 2>&1 || true
    for _ in $(seq 1 20); do
      if "$ADB_BIN" -s "$SERIAL" shell ip -4 addr show wlan0 2>/dev/null | grep -q "inet " && \
         "$ADB_BIN" -s "$SERIAL" shell dumpsys connectivity 2>/dev/null | grep -q "WIFI.*CONNECTED"; then
        break
      fi
      sleep 1
    done
fi
"$ADB_BIN" -s "$SERIAL" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
"$ADB_BIN" -s "$SERIAL" shell wm dismiss-keyguard >/dev/null 2>&1 || true
"$ADB_BIN" -s "$SERIAL" shell settings put global window_animation_scale 0.0 >/dev/null 2>&1 || true
"$ADB_BIN" -s "$SERIAL" shell settings put global transition_animation_scale 0.0 >/dev/null 2>&1 || true
"$ADB_BIN" -s "$SERIAL" shell settings put global animator_duration_scale 0.0 >/dev/null 2>&1 || true

"$ADB_BIN" -s "$SERIAL" shell settings put global sysui_demo_allowed 1 >/dev/null 2>&1 || true
"$ADB_BIN" -s "$SERIAL" shell am broadcast -a com.android.systemui.demo -e command enter >/dev/null 2>&1 || true
"$ADB_BIN" -s "$SERIAL" shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1200 >/dev/null 2>&1 || true
"$ADB_BIN" -s "$SERIAL" shell am broadcast -a com.android.systemui.demo -e command network -e airplane hide -e nosim false >/dev/null 2>&1 || true
"$ADB_BIN" -s "$SERIAL" shell am broadcast -a com.android.systemui.demo -e command network -e wifi show -e level 4 -e fully true >/dev/null 2>&1 || true
"$ADB_BIN" -s "$SERIAL" shell am broadcast -a com.android.systemui.demo -e command network -e mobile show -e datatype 5g -e level 4 -e fully true >/dev/null 2>&1 || true
"$ADB_BIN" -s "$SERIAL" shell am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false >/dev/null 2>&1 || true
"$ADB_BIN" -s "$SERIAL" shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false >/dev/null 2>&1 || true

# Install debug & androidTest APKs, clear app state, and run am instrument directly
# (connectedDebugAndroidTest uninstalls APKs after completion, which wipes app storage).
echo "Building and installing debug + androidTest APKs..."
(
    cd "$REPO_ROOT"
    ANDROID_SERIAL="$SERIAL" ./gradlew installDebug installDebugAndroidTest
)

# Clear previous app state after install so history/settings/logs are deterministic
"$ADB_BIN" -s "$SERIAL" shell pm clear "$APP_ID" >/dev/null 2>&1 || true
"$ADB_BIN" -s "$SERIAL" shell "run-as ${APP_ID} rm -rf ${REMOTE_REL_DIR}" >/dev/null 2>&1 || true

echo "Running ScreenshotCaptureAndroidTest (lang=$LANG_CODE, playstore_only=$PLAYSTORE_ONLY, filter=${EFFECTIVE_FILTER:-<all>})..."
INSTR_ARGS=(
    -w
    -e class "${TEST_CLASS}"
    -e captureScreenshots true
    -e screenshotLang "${LANG_CODE}"
)
if [[ -n "$EFFECTIVE_FILTER" ]]; then
    INSTR_ARGS+=(-e screenshotFilter "${EFFECTIVE_FILTER}")
fi

INSTR_OUTPUT="$("$ADB_BIN" -s "$SERIAL" shell am instrument "${INSTR_ARGS[@]}" "${APP_ID}.test/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r')"
echo "$INSTR_OUTPUT"
if echo "$INSTR_OUTPUT" | grep -qE "FAILURES!!!|Process crashed|INSTRUMENTATION_FAILED"; then
    echo "Error: ScreenshotCaptureAndroidTest failed." >&2
    exit 1
fi

# Pull raw PNGs from app private storage via run-as (works cleanly on API 26-37)
rm -rf "$RAW_OUT_DIR"
mkdir -p "$RAW_OUT_DIR"
REMOTE_FILES="$("$ADB_BIN" -s "$SERIAL" shell "run-as ${APP_ID} ls ${REMOTE_REL_DIR}" | tr -d '\r' || true)"
if [[ -z "$REMOTE_FILES" ]]; then
    echo "Diagnostic listing of app data directory:" >&2
    "$ADB_BIN" -s "$SERIAL" shell "run-as ${APP_ID} ls -la files" >&2 || true
fi
for fname in $REMOTE_FILES; do
    if [[ "$fname" == *.png ]]; then
        "$ADB_BIN" -s "$SERIAL" exec-out "run-as ${APP_ID} cat ${REMOTE_REL_DIR}/${fname}" > "${RAW_OUT_DIR}/${fname}"
    fi
done

shopt -s nullglob
CAPTURED_PNGS=("$RAW_OUT_DIR"/*.png)
if [[ ${#CAPTURED_PNGS[@]} -eq 0 ]]; then
    echo "Error: No PNG files were pulled from ${REMOTE_REL_DIR} on ${APP_ID}" >&2
    exit 1
fi

convert_to_jpg() {
    local src_png="$1"
    local dst_jpg="$2"
    if command -v sips >/dev/null 2>&1; then
        sips -s format jpeg -s formatOptions 85 "$src_png" --out "$dst_jpg" >/dev/null
    elif command -v magick >/dev/null 2>&1; then
        magick "$src_png" -quality 85 "$dst_jpg"
    elif command -v convert >/dev/null 2>&1; then
        convert "$src_png" -quality 85 "$dst_jpg"
    else
        echo "Error: Neither 'sips' (macOS) nor ImageMagick ('magick'/'convert') is available to convert PNG -> JPG." >&2
        exit 1
    fi
}

if [[ "$PLAYSTORE_ONLY" == false ]]; then
    mkdir -p "$DOCS_OUT_DIR"
    echo "Converting ${#CAPTURED_PNGS[@]} screenshot(s) to JPEG in $DOCS_OUT_DIR..."
    for png in "${CAPTURED_PNGS[@]}"; do
        base="$(basename "$png" .png)"
        out_name="${base}${LANG_SUFFIX}.jpg"
        convert_to_jpg "$png" "${DOCS_OUT_DIR}/${out_name}"
        echo "  -> docs/public/images${LANG_SUBDIR}/${out_name}"
    done
fi

if [[ "$UPDATE_PLAYSTORE" == true ]]; then
    mkdir -p "$PLAYSTORE_OUT_DIR"
    rm -f "${PLAYSTORE_IMG_DIR}/2026-06-11_06-30-46.png"

    copy_playstore() {
        local src_name="$1"
        local dst_name="$2"
        local dst_base="${dst_name%.png}"
        local out_file="${dst_base}${LANG_SUFFIX}.png"
        if [[ -f "${RAW_OUT_DIR}/${src_name}" ]]; then
            cp "${RAW_OUT_DIR}/${src_name}" "${PLAYSTORE_OUT_DIR}/${out_file}"
            echo "  -> docs/public/images/4playstore${LANG_SUBDIR}/${out_file}"
        fi
    }

    echo "Updating Play Store PNGs in $PLAYSTORE_OUT_DIR..."
    copy_playstore "1_screencap_ntp.png" "1_screencap_ntp.png"
    copy_playstore "2_screencap_dig.png" "2_screencap_dig.png"
    copy_playstore "3_screencap_ping.png" "3_screencap_ping.png"
    copy_playstore "5_screencap_settings_top.png" "5_screencap_settings.png"
    if [[ -f "${RAW_OUT_DIR}/6_screencap_bulkactions_comparison.png" ]]; then
        copy_playstore "6_screencap_bulkactions_comparison.png" "6_screencap_bulkactions.png"
    else
        copy_playstore "6_screencap_bulkactions.png" "6_screencap_bulkactions.png"
    fi
    copy_playstore "7_screencap_traceroute.png" "7_screencap_traceroute.png"
    copy_playstore "11_screencap_checkcert_expired.png" "11_screencap_badssl.png"
    copy_playstore "11_screencap_checkcert_chain.png" "11_screencap_httpcheckcert.png"
    copy_playstore "13_screencap_curl_good.png" "13_screencap_curl.png"
    copy_playstore "14_screencap_applogs.png" "14_screencap_applogs.png"
    copy_playstore "15_screencap_presets_tab.png" "15_screencap_presets.png"
fi

echo "Done! Captured ${#CAPTURED_PNGS[@]} screen(s)."
