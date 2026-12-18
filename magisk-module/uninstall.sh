#!/system/bin/sh
if [ -x /system/bin/fm_tuner ]; then
    /system/bin/fm_tuner stop >/dev/null 2>&1 || true
fi
rm -f /data/local/tmp/fm_tuner.pid /data/local/tmp/fm_tuner.state /data/local/tmp/fm_tuner.cmd /data/local/tmp/fm_app.log /data/local/tmp/fm_ui.log
