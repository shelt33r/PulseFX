#!/system/bin/sh
# PulseFX CoreDSP Universal Module Installer
# Compatible with Magisk (v20.4-v28+), KernelSU (v0.6-v3.0+ metamodules),
# KernelSU Next (meta-overlayfs / meta-magic_mount / hybrid_mount / nomount),
# APatch (OverlayFS / Magic Mount / metamodule), and AML (v4/v5+).
# Android 9-15+ (API 28-35+). No Magisk-specific paths or magisk --sqlite calls.

LIB_NAME="pulsefx"
LIB_FILE="libpulsefx_effect.so"
EFFECT_NAME="pulsefx_coredsp"
EFFECT_UUID="b8e4c190-8b2d-11ef-9a21-0242ac120002"

ui_print "****************************************"
ui_print "  PulseFX CoreDSP Audio Engine Module   "
ui_print "****************************************"

API=$(getprop ro.build.version.sdk)
ABI=$(getprop ro.product.cpu.abi)
ABILIST=$(getprop ro.product.cpu.abilist)
ui_print "- Android API: ${API:-unknown}"
ui_print "- Primary ABI: ${ABI:-unknown}"
ui_print "- ABI List:    ${ABILIST:-unknown}"

# Detect root manager & KernelSU 3.0.0+ metamodule / nomount environment
detect_metamodule() {
  META_FOUND=""
  if [ -e /data/adb/metamodule ]; then
    META_TARGET=$(readlink /data/adb/metamodule 2>/dev/null)
    if [ -n "$META_TARGET" ] && [ -f "$META_TARGET/module.prop" ]; then
      META_FOUND=$(grep '^id=' "$META_TARGET/module.prop" 2>/dev/null | head -n 1 | cut -d= -f2)
    elif [ -f /data/adb/metamodule/module.prop ]; then
      META_FOUND=$(grep '^id=' /data/adb/metamodule/module.prop 2>/dev/null | head -n 1 | cut -d= -f2)
    else
      META_FOUND="active"
    fi
  fi

  if [ -z "$META_FOUND" ]; then
    for PROP in /data/adb/modules/*/module.prop /data/adb/modules_update/*/module.prop; do
      [ -f "$PROP" ] || continue
      if grep -q '^metamodule=1$' "$PROP" 2>/dev/null; then
        MOD_DIR="${PROP%/*}"
        if [ ! -f "$MOD_DIR/disable" ] && [ ! -f "$MOD_DIR/remove" ]; then
          META_FOUND=$(grep '^id=' "$PROP" 2>/dev/null | head -n 1 | cut -d= -f2)
          [ -n "$META_FOUND" ] && break
        fi
      fi
    done
  fi
}

if [ "$KSU" = "true" ] || [ -n "$KSU_VER" ]; then
  ui_print "- Manager:     KernelSU ${KSU_VER:-unknown} (${KSU_VER_CODE:-0})"
  detect_metamodule
  if [ -n "$META_FOUND" ]; then
    ui_print "- Metamodule:  $META_FOUND (OverlayFS / MagicMount / Hybrid / NoMount compatible)"
  else
    KSU_CODE_NUM=$(printf '%s' "${KSU_VER_CODE:-0}" | tr -cd '0-9')
    [ -z "$KSU_CODE_NUM" ] && KSU_CODE_NUM=0
    if [ "$KSU_CODE_NUM" -ge 12000 ]; then
      ui_print "! WARNING: KernelSU 3.0+ detected without an active metamodule!"
      ui_print "! Install meta-overlayfs, hybrid_mount, or nomount so system/vendor mounts work."
    else
      ui_print "- Mount mode:  KernelSU built-in OverlayFS"
    fi
  fi
elif [ "$APATCH" = "true" ] || [ -n "$APATCH_VER" ]; then
  ui_print "- Manager:     APatch ${APATCH_VER:-unknown} (${APATCH_VER_CODE:-0})"
  detect_metamodule
  [ -n "$META_FOUND" ] && ui_print "- Metamodule:  $META_FOUND"
elif [ -n "$MAGISK_VER" ]; then
  ui_print "- Manager:     Magisk ${MAGISK_VER} (${MAGISK_VER_CODE:-0})"
else
  ui_print "- Manager:     Unknown (standard MODPATH layout)"
fi

# Never set SKIPMOUNT=true — keep $MODPATH/system clean for NoMount / VFS redirection.

# Install native effect libraries based on device ABI and existing soundfx directories.
INSTALL_64=0
INSTALL_32=0

case ",$ABILIST,$ABI," in
  *arm64-v8a*) INSTALL_64=1 ;;
esac
case ",$ABILIST,$ABI," in
  *armeabi-v7a*) INSTALL_32=1 ;;
esac

# Also check actual soundfx directories (Android 9-12 often run 32-bit audio HAL on 64-bit OS).
if [ -d /vendor/lib64/soundfx ] || [ -d /system/vendor/lib64/soundfx ]; then
  [ -f "$MODPATH/libs/arm64-v8a/$LIB_FILE" ] && INSTALL_64=1
fi
if [ -d /vendor/lib/soundfx ] || [ -d /system/vendor/lib/soundfx ]; then
  [ -f "$MODPATH/libs/armeabi-v7a/$LIB_FILE" ] && INSTALL_32=1
fi

if [ "$INSTALL_64" -eq 1 ] && [ -f "$MODPATH/libs/arm64-v8a/$LIB_FILE" ]; then
  mkdir -p "$MODPATH/system/vendor/lib64/soundfx"
  cp -f "$MODPATH/libs/arm64-v8a/$LIB_FILE" "$MODPATH/system/vendor/lib64/soundfx/$LIB_FILE"
  ui_print "- Installed 64-bit library: system/vendor/lib64/soundfx/$LIB_FILE"
fi

if [ "$INSTALL_32" -eq 1 ] && [ -f "$MODPATH/libs/armeabi-v7a/$LIB_FILE" ]; then
  mkdir -p "$MODPATH/system/vendor/lib/soundfx"
  cp -f "$MODPATH/libs/armeabi-v7a/$LIB_FILE" "$MODPATH/system/vendor/lib/soundfx/$LIB_FILE"
  ui_print "- Installed 32-bit library: system/vendor/lib/soundfx/$LIB_FILE"
fi

# Remove temporary staging directory so nothing extraneous stays in $MODPATH.
rm -rf "$MODPATH/libs"

if [ ! -f "$MODPATH/system/vendor/lib64/soundfx/$LIB_FILE" ] && [ ! -f "$MODPATH/system/vendor/lib/soundfx/$LIB_FILE" ]; then
  abort "! Failed to install $LIB_FILE for ABI $ABI ($ABILIST)"
fi

# Detect AML (Audio Modification Library) — never overwrite AML's merged file.
if [ -d /data/adb/modules/aml ] || [ -d /data/adb/modules_update/aml ]; then
  ui_print "- AML detected: keeping patched XML inside module path for automatic merging."
fi

# Resolve /odm mount target (some ROMs symlink /odm -> /vendor/odm).
ODM_LINK=$(readlink /odm 2>/dev/null)
case "$ODM_LINK" in
  /vendor/odm|vendor/odm) ODM_MOD_BASE="$MODPATH/system/vendor/odm" ;;
  *)                      ODM_MOD_BASE="$MODPATH/system/odm" ;;
esac

# Idempotent XML patcher supporting both HIDL (audio_effects.xml) and AIDL (audio_effects_config.xml).
patch_audio_effects_xml() {
  SRC="$1"
  DST="$2"

  [ -f "$SRC" ] || return 1

  DST_DIR="${DST%/*}"
  mkdir -p "$DST_DIR"

  # Skip re-insertion if already present.
  if grep -q "$EFFECT_UUID" "$SRC" 2>/dev/null || grep -q "$LIB_FILE" "$SRC" 2>/dev/null; then
    cp -f "$SRC" "$DST"
    ui_print "- Already registered in: $SRC"
    return 0
  fi

  awk -v lib_name="$LIB_NAME" -v lib_file="$LIB_FILE" -v eff_name="$EFFECT_NAME" -v eff_uuid="$EFFECT_UUID" '
    {
      if (!lib_done && $0 ~ /<\/libraries>/) {
        print "        <library name=\"" lib_name "\" path=\"" lib_file "\"/>"
        lib_done = 1
      }
      if (!eff_done && $0 ~ /<\/effects>/) {
        print "        <effect name=\"" eff_name "\" library=\"" lib_name "\" uuid=\"" eff_uuid "\"/>"
        eff_done = 1
      }
      print $0
    }
  ' "$SRC" > "$DST"

  if [ -s "$DST" ] && grep -q "$EFFECT_UUID" "$DST" 2>/dev/null; then
    ui_print "- Patched: $SRC -> ${DST#$MODPATH}"
    return 0
  else
    rm -f "$DST"
    ui_print "! Warning: could not patch $SRC"
    return 1
  fi
}

PATCHED_COUNT=0
FOUND_HIDL=0
FOUND_AIDL=0

# Scan /vendor/etc, /vendor/etc/audio, /vendor/etc/audio/sku_*, /odm/etc, and /system/etc
# for both HIDL (audio_effects.xml) and AIDL (audio_effects_config.xml) configs.
for XML_NAME in audio_effects.xml audio_effects_config.xml; do
  if [ -f "/vendor/etc/$XML_NAME" ]; then
    if patch_audio_effects_xml "/vendor/etc/$XML_NAME" "$MODPATH/system/vendor/etc/$XML_NAME"; then
      PATCHED_COUNT=$((PATCHED_COUNT + 1))
      [ "$XML_NAME" = "audio_effects.xml" ] && FOUND_HIDL=1 || FOUND_AIDL=1
    fi
  fi

  if [ -f "/vendor/etc/audio/$XML_NAME" ]; then
    if patch_audio_effects_xml "/vendor/etc/audio/$XML_NAME" "$MODPATH/system/vendor/etc/audio/$XML_NAME"; then
      PATCHED_COUNT=$((PATCHED_COUNT + 1))
      [ "$XML_NAME" = "audio_effects.xml" ] && FOUND_HIDL=1 || FOUND_AIDL=1
    fi
  fi

  for SKU_XML in /vendor/etc/audio/sku_*/"$XML_NAME"; do
    [ -f "$SKU_XML" ] || continue
    REL_PATH="${SKU_XML#/vendor/}"
    if patch_audio_effects_xml "$SKU_XML" "$MODPATH/system/vendor/$REL_PATH"; then
      PATCHED_COUNT=$((PATCHED_COUNT + 1))
      [ "$XML_NAME" = "audio_effects.xml" ] && FOUND_HIDL=1 || FOUND_AIDL=1
    fi
  done

  if [ -f "/odm/etc/$XML_NAME" ]; then
    if patch_audio_effects_xml "/odm/etc/$XML_NAME" "$ODM_MOD_BASE/etc/$XML_NAME"; then
      PATCHED_COUNT=$((PATCHED_COUNT + 1))
      [ "$XML_NAME" = "audio_effects.xml" ] && FOUND_HIDL=1 || FOUND_AIDL=1
    fi
  fi

  if [ -f "/system/etc/$XML_NAME" ]; then
    if patch_audio_effects_xml "/system/etc/$XML_NAME" "$MODPATH/system/etc/$XML_NAME"; then
      PATCHED_COUNT=$((PATCHED_COUNT + 1))
      [ "$XML_NAME" = "audio_effects.xml" ] && FOUND_HIDL=1 || FOUND_AIDL=1
    fi
  fi
done

if [ "$PATCHED_COUNT" -eq 0 ]; then
  ui_print "! Warning: no audio_effects*.xml found in /vendor/etc, /odm/etc, or /system/etc."
else
  ui_print "- Successfully patched $PATCHED_COUNT audio effects config(s)."
  if [ "$FOUND_AIDL" -eq 1 ] && [ "$FOUND_HIDL" -eq 0 ]; then
    ui_print "! Note: AIDL-only audio_effects_config.xml detected."
    ui_print "! If your ROM dropped legacy AELI effect loading, use PulseFX Standard or Full CoreDSP mode."
  fi
fi

# Permissions and explicit SELinux contexts (required for OverlayFS, Magic Mount, and NoMount VFS redirection)
set_perm_recursive "$MODPATH" 0 0 0755 0644

if [ -d "$MODPATH/system/vendor/lib64/soundfx" ]; then
  set_perm_recursive "$MODPATH/system/vendor/lib64/soundfx" 0 0 0755 0644 u:object_r:vendor_file:s0
  set_perm "$MODPATH/system/vendor/lib64/soundfx/$LIB_FILE" 0 0 0644 u:object_r:vendor_file:s0
  chcon -R u:object_r:vendor_file:s0 "$MODPATH/system/vendor/lib64/soundfx" 2>/dev/null || true
fi

if [ -d "$MODPATH/system/vendor/lib/soundfx" ]; then
  set_perm_recursive "$MODPATH/system/vendor/lib/soundfx" 0 0 0755 0644 u:object_r:vendor_file:s0
  set_perm "$MODPATH/system/vendor/lib/soundfx/$LIB_FILE" 0 0 0644 u:object_r:vendor_file:s0
  chcon -R u:object_r:vendor_file:s0 "$MODPATH/system/vendor/lib/soundfx" 2>/dev/null || true
fi

for XML_PATH in \
  "$MODPATH/system/vendor/etc/audio_effects.xml" \
  "$MODPATH/system/vendor/etc/audio_effects_config.xml" \
  "$MODPATH/system/vendor/etc/audio/audio_effects.xml" \
  "$MODPATH/system/vendor/etc/audio/audio_effects_config.xml" \
  "$MODPATH/system/vendor/etc/audio"/sku_*/audio_effects.xml \
  "$MODPATH/system/vendor/etc/audio"/sku_*/audio_effects_config.xml \
  "$MODPATH/system/vendor/odm/etc/audio_effects.xml" \
  "$MODPATH/system/vendor/odm/etc/audio_effects_config.xml" \
  "$MODPATH/system/odm/etc/audio_effects.xml" \
  "$MODPATH/system/odm/etc/audio_effects_config.xml"; do
  if [ -f "$XML_PATH" ]; then
    set_perm "$XML_PATH" 0 0 0644 u:object_r:vendor_configs_file:s0
    chcon u:object_r:vendor_configs_file:s0 "$XML_PATH" 2>/dev/null || true
  fi
done

for XML_PATH in \
  "$MODPATH/system/etc/audio_effects.xml" \
  "$MODPATH/system/etc/audio_effects_config.xml"; do
  if [ -f "$XML_PATH" ]; then
    set_perm "$XML_PATH" 0 0 0644 u:object_r:system_file:s0
    chcon u:object_r:system_file:s0 "$XML_PATH" 2>/dev/null || true
  fi
done

ui_print "- Reboot to activate PulseFX CoreDSP in AudioFlinger."
ui_print "- In PulseFX app: Settings -> Engine -> CoreDSP Module."
