#!/system/bin/sh
# Watchdog-gated launcher for OmaSnap Bare-Metal OS (/system/bin/omasnap-watchdog.sh)
# Auto-falls back to stock Android FabScreen after 2 consecutive failed boots.

STATE_DIR="/data/omasnap/state"
COUNT_FILE="$STATE_DIR/boot_fail_count"
DISABLE_FILE="$STATE_DIR/disable_baremetal"

mkdir -p "$STATE_DIR"

if [ -f "$DISABLE_FILE" ]; then
    exit 0
fi

FAILS=0
if [ -f "$COUNT_FILE" ]; then
    FAILS=$(cat "$COUNT_FILE" 2>/dev/null || echo 0)
fi

if [ "$FAILS" -ge 2 ]; then
    # Fallback: leave stock Android SurfaceFlinger + Zygote running
    exit 0
fi

# Increment failure counter before taking over fb0
echo $((FAILS + 1)) > "$COUNT_FILE"
sync

# Keep vendor bionic daemons alive (wcnss_service, wpa_supplicant, rmt_storage, adbd)
# Only stop Android UI stack (~500 MB RAM freed)
stop surfaceflinger
stop zygote

start omasnapd
sleep 1
start omasnap_ui

# Wait up to 15s for omasnapd :8081/ping to confirm healthy boot
TRIES=0
while [ "$TRIES" -lt 15 ]; do
    if /system/bin/toybox nc -z 127.0.0.1 8081 2>/dev/null; then
        echo 0 > "$COUNT_FILE"
        sync
        exit 0
    fi
    sleep 1
    TRIES=$((TRIES + 1))
done

# Health check failed: restore stock Android immediately
stop omasnap_ui
stop omasnapd
start zygote
start surfaceflinger
exit 1
