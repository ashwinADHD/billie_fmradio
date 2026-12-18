#!/system/bin/sh
MODDIR="${0%/*}"

if [ -z "$MMRL" ] && [ -n "$MAGISKTMP" ]; then
    pm path io.github.a13e300.ksuwebui > /dev/null 2>&1 && {
        echo "- Launching billie FM Radio WebUI..."
        am start -n "io.github.a13e300.ksuwebui/.WebUIActivity" -e id "billie-fm-enabler"
        exit 0
    }
    pm path com.dergoogler.mmrl.wx > /dev/null 2>&1 && {
        echo "- Launching billie FM Radio WebUI..."
        am start -n "com.dergoogler.mmrl.wx/.ui.activity.webui.WebUIActivity" -e MOD_ID "billie-fm-enabler"
        exit 0
    }
fi

echo "billie FM Radio CLI (no WebUI app detected):"
echo "  su -c 'LD_LIBRARY_PATH=/system_ext/lib64:/system/lib64:/apex/com.android.art/lib64 fm_tuner scan'"
echo "  su -c 'LD_LIBRARY_PATH=/system_ext/lib64:/system/lib64:/apex/com.android.art/lib64 fm_tuner speaker 102300 0 50'"
echo "  su -c 'LD_LIBRARY_PATH=/system_ext/lib64:/system/lib64:/apex/com.android.art/lib64 fm_tuner headphones 102300 0 50'"
echo "  su -c 'fm_tuner stop'"
