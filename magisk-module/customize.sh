SKIPUNZIP=0

SOC="$(getprop persist.vendor.qcom.bluetooth.soc)"
DEV="$(getprop ro.product.device)"
SKU="$(getprop ro.boot.product.hardware.sku)"

ui_print "- Device: ${DEV:-unknown} (SKU: ${SKU:-unknown})"
ui_print "- BT/FM SoC: ${SOC:-unknown}"

if [ "$SOC" != "cherokee" ]; then
    abort "! Unsupported Bluetooth/FM SoC: '$SOC' (expected 'cherokee')."
fi

if [ "$DEV" != "OnePlusN10" ] && [ "$DEV" != "billie" ]; then
    ui_print "! Warning: This module was built for OnePlus Nord N10 5G (billie/OnePlusN10)."
fi

ui_print "- Setting permissions and SELinux contexts..."
set_perm_recursive "$MODPATH/system/vendor/lib64/hw" 0 0 0755 0644 u:object_r:vendor_file:s0
set_perm_recursive "$MODPATH/system/vendor/etc/vintf/manifest" 0 0 0755 0644 u:object_r:vendor_configs_file:s0
set_perm_recursive "$MODPATH/system/system_ext/lib64" 0 0 0755 0644 u:object_r:system_lib_file:s0
set_perm "$MODPATH/system/bin/fm_tuner" 0 0 0755 u:object_r:system_file:s0
set_perm "$MODPATH/action.sh" 0 0 0755
set_perm "$MODPATH/uninstall.sh" 0 0 0755
ui_print "- Installed! Reboot to activate vendor.qti.hardware.fm@1.0::IFmHci/default."
