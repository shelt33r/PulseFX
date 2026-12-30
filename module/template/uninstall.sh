#!/system/bin/sh
# PulseFX CoreDSP Clean Uninstall Script
MODDIR=${0%/*}

# Nothing outside the module directory is modified at install time
# (AML merges dynamically when present). The module manager removes $MODDIR.
rm -rf "$MODDIR/system/vendor/lib64/soundfx/libpulsefx_effect.so" 2>/dev/null || true
rm -rf "$MODDIR/system/vendor/lib/soundfx/libpulsefx_effect.so" 2>/dev/null || true
