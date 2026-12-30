#!/system/bin/sh
# Audio Modification Library (AML & AML Ryuki Mod v1.4_RM+) integration hook.
# Sourced by AML with `patch_cfgs` and `$libdir` defined in scope.
patch_cfgs pulsefx_coredsp b8e4c190-8b2d-11ef-9a21-0242ac120002 pulsefx "${libdir:-/vendor}/lib/soundfx/libpulsefx_effect.so"
