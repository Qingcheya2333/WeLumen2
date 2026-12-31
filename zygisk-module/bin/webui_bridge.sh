#!/system/bin/sh
# DX WebUI Root Bridge

MODDIR="/data/adb/modules/dx_zygisk"
DATADIR="/data/adb/dx_zygisk"
CFG="$DATADIR/config.prop"
LOGFILE="$DATADIR/dx_zygisk.log"
SCHED_STAGE="$DATADIR/.sched_b64.tmp"
V2_ACTIVE_ZIP="$DATADIR/v2_active.zip"
V2_META_PROP="$DATADIR/v2_meta.prop"
V2_META_JSON="$DATADIR/v2_meta.json"
V2_SCAN_DIR="/sdcard/Download/DX_2"
V2_MAX_BYTES=41943040

mkdir -p "$DATADIR"

ensure_config() {
  if [ ! -f "$CFG" ]; then
    cat > "$CFG" <<'EOF'
INJECT_ENABLED=1
INJECT_PRIMARY=1
INJECT_DUAL=1
INJECT_MAIN=1
INJECT_PUSH=1
TRUST_DEX=1
LOG_FILE_ENABLED=1
SCHEDULE_ENABLED=1
PICKUP_AUTO_ENABLED=1
PICKUP_SMS_ENABLED=1
PICKUP_NOTIF_ENABLED=1
EOF
    chmod 0644 "$CFG"
  else
    grep -q '^INJECT_PRIMARY=' "$CFG" 2>/dev/null || printf 'INJECT_PRIMARY=1\n' >> "$CFG"
    grep -q '^INJECT_DUAL=' "$CFG" 2>/dev/null || printf 'INJECT_DUAL=1\n' >> "$CFG"
    grep -q '^SCHEDULE_ENABLED=' "$CFG" 2>/dev/null || printf 'SCHEDULE_ENABLED=1\n' >> "$CFG"
    grep -q '^PICKUP_AUTO_ENABLED=' "$CFG" 2>/dev/null || printf 'PICKUP_AUTO_ENABLED=1\n' >> "$CFG"
    grep -q '^PICKUP_SMS_ENABLED=' "$CFG" 2>/dev/null || printf 'PICKUP_SMS_ENABLED=1\n' >> "$CFG"
    grep -q '^PICKUP_NOTIF_ENABLED=' "$CFG" 2>/dev/null || printf 'PICKUP_NOTIF_ENABLED=1\n' >> "$CFG"
  fi
}

read_prop() {
  local key="$1"
  local def="$2"
  local val
  val="$(grep -E "^${key}=" "$CFG" 2>/dev/null | tail -n 1 | cut -d'=' -f2-)"
  if [ -z "$val" ]; then
    echo "$def"
  else
    echo "$val"
  fi
}

sync_hub_toggle_to_users() {
  local key="$1"
  local val="$2"
  local target_dir target_file
  for target_dir in /storage/emulated/*/Android/media/com.tencent.mm/dx/state; do
    [ -d "${target_dir%/dx/state}" ] || continue
    mkdir -p "$target_dir" 2>/dev/null || continue
    target_file="$target_dir/zygisk_hub_toggles.prop"
    printf '%s=%s\n' "$key" "$val" >> "$target_file" 2>/dev/null || true
    chmod 0666 "$target_file" 2>/dev/null || true
  done
}

set_prop() {
  local key="$1"
  local val="$2"
  ensure_config
  case "$key" in
    INJECT_ENABLED|INJECT_PRIMARY|INJECT_DUAL|INJECT_MAIN|INJECT_PUSH|TRUST_DEX|LOG_FILE_ENABLED|SCHEDULE_ENABLED|PICKUP_AUTO_ENABLED|PICKUP_SMS_ENABLED|PICKUP_NOTIF_ENABLED) ;;
    *) echo "ERR=INVALID_KEY"; exit 1 ;;
  esac
  case "$val" in
    0|1) ;;
    *) echo "ERR=INVALID_VAL"; exit 1 ;;
  esac
  local tmp="${CFG}.tmp.$$"
  grep -v -E "^${key}=" "$CFG" > "$tmp" 2>/dev/null || true
  printf '%s=%s\n' "$key" "$val" >> "$tmp"
  mv -f "$tmp" "$CFG"
  chmod 0644 "$CFG"
  printf '%s [WEBUI] SET %s=%s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$key" "$val" >> "$LOGFILE"
  case "$key" in
    SCHEDULE_ENABLED|PICKUP_AUTO_ENABLED)
      sync_hub_toggle_to_users "$key" "$val"
      ;;
  esac
  # Default anti-detection cleanup whenever module injection is turned OFF
  if [ "$val" = "0" ]; then
    case "$key" in
      INJECT_ENABLED|INJECT_PRIMARY|INJECT_DUAL)
        cleanup_trace_files >/dev/null 2>&1 || true
        ;;
    esac
  fi
  echo "OK=${key}=${val}"
}

cleanup_trace_files() {
  local removed=0 f d
  for d in /data/user/*/com.tencent.mm/code_cache /data/user/*/com.tencent.mm/cache; do
    [ -d "$d" ] || continue
    for f in "$d"/*dexkit* "$d"/dx_temp* "$d"/dx_*.tmp "$d"/dx_anchor_cache.json; do
      [ -e "$f" ] || continue
      rm -rf "$f" 2>/dev/null && removed=$((removed + 1))
    done
  done
  for f in /storage/emulated/*/Android/media/com.tencent.mm/dx/dx-report.json /storage/emulated/*/Android/media/com.tencent.mm/dx/*.tmp; do
    [ -e "$f" ] || continue
    rm -f "$f" 2>/dev/null && removed=$((removed + 1))
  done
  printf '%s [WEBUI] Cleanup traces removed=%d\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$removed" >> "$LOGFILE"
  echo "OK_CLEANUP=$removed"
}

cmd_import_schedule_begin() {
  rm -f "$SCHED_STAGE"
  : > "$SCHED_STAGE"
  chmod 0600 "$SCHED_STAGE"
  echo "OK=BEGIN"
}

cmd_import_schedule_chunk() {
  local chunk="$1"
  if [ -z "$chunk" ]; then
    echo "ERR=EMPTY_CHUNK"
    exit 1
  fi
  printf '%s' "$chunk" >> "$SCHED_STAGE"
  echo "OK=CHUNK"
}

cmd_import_schedule_commit() {
  if [ ! -s "$SCHED_STAGE" ]; then
    echo "ERR=NO_STAGED_DATA"
    exit 1
  fi
  local decoded_tmp="$DATADIR/.sched_decoded.$$"
  if base64 -d "$SCHED_STAGE" > "$decoded_tmp" 2>/dev/null; then
    :
  elif toybox base64 -d "$SCHED_STAGE" > "$decoded_tmp" 2>/dev/null; then
    :
  else
    rm -f "$SCHED_STAGE" "$decoded_tmp"
    echo "ERR=BASE64_DECODE_FAILED"
    exit 1
  fi
  rm -f "$SCHED_STAGE"

  if [ ! -s "$decoded_tmp" ]; then
    rm -f "$decoded_tmp"
    echo "ERR=EMPTY_DECODED"
    exit 1
  fi

  local copied=0 target_dir target_file
  for target_dir in /storage/emulated/*/Android/media/com.tencent.mm/dx/state; do
    [ -d "${target_dir%/dx/state}" ] || continue
    mkdir -p "$target_dir" 2>/dev/null || continue
    target_file="$target_dir/zygisk_schedule_inbox.json"
    if cp -f "$decoded_tmp" "$target_file" 2>/dev/null; then
      chmod 0666 "$target_file" 2>/dev/null || true
      copied=$((copied + 1))
    fi
  done
  if [ "$copied" -eq 0 ]; then
    mkdir -p /sdcard/Android/media/com.tencent.mm/dx/state 2>/dev/null || true
    if cp -f "$decoded_tmp" /sdcard/Android/media/com.tencent.mm/dx/state/zygisk_schedule_inbox.json 2>/dev/null; then
      chmod 0666 /sdcard/Android/media/com.tencent.mm/dx/state/zygisk_schedule_inbox.json 2>/dev/null || true
      copied=1
    fi
  fi
  rm -f "$decoded_tmp"
  set_prop SCHEDULE_ENABLED 1 >/dev/null 2>&1 || true
  printf '%s [WEBUI] Standalone schedule staged to %d user(s)\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$copied" >> "$LOGFILE"
  echo "OK_SCHEDULE_IMPORT=$copied"
}

cmd_sync_pickup_sms() {
  # Root-powered SMS & Notification pickup code sync for Zygisk standalone users (zero DX APK needed!)
  ensure_config
  local sms_on notif_on raw_sms="" raw_notif="" combined count=0 code station carrier target_dir target_file
  sms_on="$(read_prop PICKUP_SMS_ENABLED 1)"
  notif_on="$(read_prop PICKUP_NOTIF_ENABLED 1)"

  if [ "$sms_on" = "1" ]; then
    raw_sms="$(content query --uri content://sms/inbox --projection body --sort 'date DESC' 2>/dev/null | head -n 50)"
  fi
  if [ "$notif_on" = "1" ]; then
    raw_notif="$(dumpsys notification --noredact 2>/dev/null | grep -iE '取件码|取货码|提货码|驿站|丰巢|菜鸟|快递柜|兔喜|妈妈驿站|近邻宝' | head -n 50)"
  fi
  combined="$(printf '%s\n%s\n' "$raw_sms" "$raw_notif")"

  local codes_tmp="$DATADIR/.pickup_scan.$$"
  : > "$codes_tmp"
  printf '%s\n' "$combined" | while IFS= read -r line; do
    # Strictly skip OTP verification codes unless explicitly carrying parcel pickup keywords
    case "$line" in
      *验证码*|*校验码*|*动态密码*|*登录密码*|*支付密码*|*授权码*|*安全码*|*切勿泄露*)
        case "$line" in
          *取件码*|*驿站*) ;;
          *) continue ;;
        esac
        ;;
    esac
    case "$line" in
      *取件码*|*取货码*|*提货码*|*菜鸟*|*丰巢*|*驿站*|*快递柜*|*兔喜*|*近邻宝*)
        code="$(printf '%s' "$line" | grep -oE '[A-Za-z]?[0-9]{1,3}-[0-9]{1,3}-[0-9]{2,5}|[A-Za-z]-[0-9]{1,3}-[0-9]{2,5}|[0-9]{6,8}' | head -n 1)"
        if [ -n "$code" ]; then
          # Filter out YYYY-MM-DD dates
          case "$code" in
            20[0-9][0-9]-[0-9]*-[0-9]*) continue ;;
          esac
          station="快递驿站"
          carrier="快递"
          case "$line" in
            *菜鸟*) station="菜鸟驿站"; carrier="菜鸟" ;;
            *丰巢*) station="丰巢快递柜"; carrier="丰巢" ;;
            *妈妈驿站*) station="妈妈驿站"; carrier="快递" ;;
            *兔喜*) station="兔喜生活"; carrier="兔喜" ;;
            *近邻宝*) station="近邻宝快递柜"; carrier="快递" ;;
            *京东*) station="京东快递"; carrier="京东" ;;
            *顺丰*) station="顺丰速运"; carrier="顺丰" ;;
            *圆通*) carrier="圆通" ;;
            *中通*) carrier="中通" ;;
            *申通*) carrier="申通" ;;
            *韵达*) carrier="韵达" ;;
            *极兔*) carrier="极兔" ;;
          esac
          printf '%s|%s|%s\n' "$code" "$station" "$carrier" >> "$codes_tmp"
        fi
        ;;
    esac
  done

  if [ -s "$codes_tmp" ]; then
    local dedup_tmp="$DATADIR/.pickup_dedup.$$"
    sort -u "$codes_tmp" | head -n 15 > "$dedup_tmp"
    count="$(wc -l < "$dedup_tmp" | tr -d ' ')"
    for target_dir in /storage/emulated/*/Android/media/com.tencent.mm/dx/state; do
      [ -d "${target_dir%/dx/state}" ] || continue
      mkdir -p "$target_dir" 2>/dev/null || continue
      target_file="$target_dir/zygisk_pickup_inbox.tsv"
      cp -f "$dedup_tmp" "$target_file" 2>/dev/null
      chmod 0666 "$target_file" 2>/dev/null || true
    done
    rm -f "$dedup_tmp"
  fi
  rm -f "$codes_tmp"
  printf '%s [WEBUI] Synced SMS/Notification pickup codes count=%s (sms=%s notif=%s)\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$count" "$sms_on" "$notif_on" >> "$LOGFILE"
  echo "OK_PICKUP_SYNC=$count"
}

cmd_status() {
  ensure_config
  local enabled primary dual main push trust logf sched_on pickup_auto pickup_sms pickup_notif
  enabled="$(read_prop INJECT_ENABLED 1)"
  primary="$(read_prop INJECT_PRIMARY 1)"
  dual="$(read_prop INJECT_DUAL 1)"
  main="$(read_prop INJECT_MAIN 1)"
  push="$(read_prop INJECT_PUSH 1)"
  trust="$(read_prop TRUST_DEX 1)"
  logf="$(read_prop LOG_FILE_ENABLED 1)"
  sched_on="$(read_prop SCHEDULE_ENABLED 1)"
  pickup_auto="$(read_prop PICKUP_AUTO_ENABLED 1)"
  pickup_sms="$(read_prop PICKUP_SMS_ENABLED 1)"
  pickup_notif="$(read_prop PICKUP_NOTIF_ENABLED 1)"

  local wc_pid="" wc_primary_pid="" wc_dual_pid="" wc_dual_user="" wc_dual_users="" wc_push_pid=""
  local p u d uid_dir
  for p in $(pidof com.tencent.mm 2>/dev/null); do
    [ -z "$wc_pid" ] && wc_pid="$p"
    u="$(awk '/^Uid:/{print $2; exit}' "/proc/$p/status" 2>/dev/null)"
    if [ -n "$u" ]; then
      if [ "$u" -ge 100000 ] 2>/dev/null; then
        [ -z "$wc_dual_pid" ] && wc_dual_pid="$p"
        [ -z "$wc_dual_user" ] && wc_dual_user="$((u / 100000))"
      else
        [ -z "$wc_primary_pid" ] && wc_primary_pid="$p"
      fi
    fi
  done
  wc_push_pid="$(pidof com.tencent.mm:push 2>/dev/null | awk '{print $1}')"

  for d in /data/user/*; do
    [ -d "$d" ] || continue
    uid_dir="${d##*/}"
    case "$uid_dir" in
      ''|0|*[!0-9]*) continue ;;
    esac
    if [ -d "$d/com.tencent.mm" ]; then
      wc_dual_users="${wc_dual_users:+$wc_dual_users,}$uid_dir"
    fi
  done

  # 1. Detect Zygisk implementation (Zygisk Next / ReZygisk / NeoZygisk / Magisk Zygisk / none)
  local zy_impl="none" zy_ver=""
  if [ -d "/data/adb/modules/zygisksu" ] && [ ! -f "/data/adb/modules/zygisksu/disable" ]; then
    zy_ver="$(grep -E '^version=' /data/adb/modules/zygisksu/module.prop 2>/dev/null | head -n 1 | cut -d'=' -f2-)"
    zy_impl="Zygisk Next${zy_ver:+ $zy_ver}"
  elif [ -d "/data/adb/zygisksu" ] || [ -n "$(pidof zn-daemon64 zn-daemon 2>/dev/null)" ]; then
    zy_impl="Zygisk Next"
  elif [ -d "/data/adb/modules/rezygisk" ] && [ ! -f "/data/adb/modules/rezygisk/disable" ]; then
    zy_ver="$(grep -E '^version=' /data/adb/modules/rezygisk/module.prop 2>/dev/null | head -n 1 | cut -d'=' -f2-)"
    zy_impl="ReZygisk${zy_ver:+ $zy_ver}"
  elif [ -d "/data/adb/rezygisk" ] || [ -n "$(pidof rezygiskd 2>/dev/null)" ]; then
    zy_impl="ReZygisk"
  elif [ -d "/data/adb/modules/neozygisk" ] && [ ! -f "/data/adb/modules/neozygisk/disable" ]; then
    zy_ver="$(grep -E '^version=' /data/adb/modules/neozygisk/module.prop 2>/dev/null | head -n 1 | cut -d'=' -f2-)"
    zy_impl="NeoZygisk${zy_ver:+ $zy_ver}"
  elif [ -n "$(pidof zygiskd 2>/dev/null)" ]; then
    zy_impl="Magisk Zygisk"
  elif command -v magisk >/dev/null 2>&1; then
    if magisk --sqlite "SELECT value FROM settings WHERE key='zygisk'" 2>/dev/null | grep -q 'value=1'; then
      zy_impl="Magisk Zygisk"
    fi
  fi

  # 2. Live Zygisk loader probe across modules_info, daemon maps, WeChat maps, and boot logcat
  local zn_info_exists="0" zn_info_hit="0" rezy_info_hit="0" daemon_maps_hit="0" wc_maps_hit="0" logcat_hit="0"
  if [ -s "/data/adb/zygisksu/modules_info" ]; then
    zn_info_exists="1"
    if grep -q "dx_zygisk" /data/adb/zygisksu/modules_info 2>/dev/null; then
      zn_info_hit="1"
    fi
  fi
  if [ -s "/data/adb/rezygisk/modules_info" ]; then
    if grep -q "dx_zygisk" /data/adb/rezygisk/modules_info 2>/dev/null; then
      rezy_info_hit="1"
    fi
  fi
  local dpid
  for dpid in $(pidof zn-daemon64 zn-daemon rezygiskd zygiskd 2>/dev/null); do
    if grep -q "dx_zygisk" "/proc/$dpid/maps" 2>/dev/null; then
      daemon_maps_hit="1"
      break
    fi
  done
  for p in $(pidof com.tencent.mm com.tencent.mm:push 2>/dev/null); do
    if grep -q "dx_zygisk" "/proc/$p/maps" 2>/dev/null; then
      wc_maps_hit="1"
      break
    fi
  done
  if logcat -d -s DXZygisk:* 2>/dev/null | grep -qE 'preAppSpecialize:|postAppSpecialize:|LSPlant\(A17\)|companion: ARM'; then
    logcat_hit="1"
  fi

  local zy_loaded="0"
  if [ "$zn_info_hit" = "1" ] || [ "$rezy_info_hit" = "1" ] || [ "$daemon_maps_hit" = "1" ] || [ "$wc_maps_hit" = "1" ] || [ "$logcat_hit" = "1" ]; then
    zy_loaded="1"
  fi

  # 3. Detect pending updates, hot_install_helper ("SSQ热安装"), and post-boot module mtime
  local pending_update="0"
  if [ -f "$MODDIR/update" ] || [ -d "/data/adb/modules_update/dx_zygisk" ]; then
    pending_update="1"
  fi

  local hot_helper="0" hdir
  for hdir in /data/adb/modules/hot_install_helper /data/adb/modules/*hot_install* /data/adb/modules/*ssq*; do
    if [ -d "$hdir" ] && [ ! -f "$hdir/disable" ] && [ ! -f "$hdir/remove" ]; then
      hot_helper="1"
      break
    fi
  done

  local now_sec uptime_sec boot_epoch="0" zy_start_epoch="0" mod_mtime="0" f f_mtime inst_ts
  now_sec="$(date +%s 2>/dev/null)"
  uptime_sec="$(awk '{print int($1)}' /proc/uptime 2>/dev/null)"
  if [ -n "$now_sec" ] && [ -n "$uptime_sec" ] && [ "$now_sec" -gt "$uptime_sec" ] 2>/dev/null; then
    boot_epoch="$((now_sec - uptime_sec))"
    zy_start_epoch="$boot_epoch"
  fi
  # Account for soft reboot: check Zygisk daemon / Zygote restart time and modules_info mtime
  if [ -f "/data/adb/zygisksu/modules_info" ]; then
    f_mtime="$(stat -c %Y /data/adb/zygisksu/modules_info 2>/dev/null || toybox stat -c %Y /data/adb/zygisksu/modules_info 2>/dev/null || echo 0)"
    if [ -n "$f_mtime" ] && [ "$f_mtime" -gt "$zy_start_epoch" ] 2>/dev/null; then
      zy_start_epoch="$f_mtime"
    fi
  fi
  local zproc zpid proc_ts
  for zproc in zn-daemon zygiskd zygiskd64 rezygiskd zygote64; do
    zpid="$(pidof "$zproc" 2>/dev/null | awk '{print $1}')"
    if [ -n "$zpid" ] && [ -d "/proc/$zpid" ]; then
      proc_ts="$(stat -c %Y "/proc/$zpid" 2>/dev/null || toybox stat -c %Y "/proc/$zpid" 2>/dev/null || echo 0)"
      if [ -n "$proc_ts" ] && [ "$proc_ts" -gt "$zy_start_epoch" ] 2>/dev/null; then
        zy_start_epoch="$proc_ts"
      fi
    fi
  done

  for f in "$MODDIR/zygisk/arm64-v8a.so" "$MODDIR/dx_payload.bin" "$MODDIR/module.prop"; do
    [ -f "$f" ] || continue
    f_mtime="$(stat -c %Y "$f" 2>/dev/null || toybox stat -c %Y "$f" 2>/dev/null || echo 0)"
    if [ -n "$f_mtime" ] && [ "$f_mtime" -gt "$mod_mtime" ] 2>/dev/null; then
      mod_mtime="$f_mtime"
    fi
  done
  if [ -f "$DATADIR/.installed_at" ]; then
    inst_ts="$(cat "$DATADIR/.installed_at" 2>/dev/null | tr -dc '0-9')"
    if [ -n "$inst_ts" ] && [ "$inst_ts" -gt "$mod_mtime" ] 2>/dev/null; then
      mod_mtime="$inst_ts"
    fi
  fi

  local installed_after_boot="0"
  if [ "$zy_start_epoch" -gt 0 ] 2>/dev/null && [ "$mod_mtime" -gt $((zy_start_epoch + 15)) ] 2>/dev/null; then
    installed_after_boot="1"
  fi

  local hot_needs_reboot="0" diag_reason="OK"
  if [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ]; then
    diag_reason="MODULE_DISABLED"
  elif [ "$zy_impl" = "none" ]; then
    diag_reason="NO_ZYGISK_IMPL"
  elif [ "$zy_loaded" = "0" ]; then
    if [ "$installed_after_boot" = "1" ] || [ "$hot_helper" = "1" ]; then
      hot_needs_reboot="1"
      diag_reason="HOT_INSTALL_NOT_LOADED"
    elif [ "$pending_update" = "1" ]; then
      hot_needs_reboot="1"
      diag_reason="PENDING_UPDATE_REBOOT"
    elif [ "$zn_info_exists" = "1" ] && [ "$zn_info_hit" = "0" ]; then
      hot_needs_reboot="1"
      diag_reason="ZYGISK_DAEMON_NOT_LOADED"
    elif [ -n "$wc_pid" ]; then
      hot_needs_reboot="1"
      diag_reason="ZYGISK_NOT_INJECTED_REBOOT"
    else
      hot_needs_reboot="0"
      diag_reason="ZYGISK_PENDING_WECHAT_LAUNCH"
    fi
  else
    if [ "$installed_after_boot" = "1" ]; then
      hot_needs_reboot="1"
      diag_reason="HOT_UPDATE_NEEDS_REBOOT"
    elif [ "$pending_update" = "1" ]; then
      diag_reason="OK_PENDING_UPDATE"
    else
      diag_reason="OK"
    fi
  fi

  # 4. Detect ACTUAL LSPosed + DX APK dual-module conflict
  #    ONLY report conflict when:
  #      (a) KSU dx_zygisk itself is ENABLED (INJECT_ENABLED=1 and no disable/remove marker), AND
  #      (b) LSPosed itself is active (module dir exists WITHOUT disable/remove), AND
  #      (c) DX APK is installed, AND
  #      (d) DX module is ENABLED in LSPosed DB AND WeChat (com.tencent.mm) is checked in its scope!
  local ksu_dx_active="0"
  if [ "$enabled" = "1" ] && [ ! -f "$MODDIR/disable" ] && [ ! -f "$MODDIR/remove" ]; then
    ksu_dx_active="1"
  fi
  local lsposed_active="0" lsposed_disabled_dir="0" dx_apk_installed="0" dx_lsposed_enabled="0" dual_conflict="0" ldir lprop
  for ldir in /data/adb/modules/*; do
    [ -d "$ldir" ] || continue
    case "${ldir##*/}" in
      *lsposed*|*LSPosed*|*lspd*) ;;
      *)
        lprop="$ldir/module.prop"
        [ -f "$lprop" ] && grep -qiE '^(id|name)=.*lsposed' "$lprop" 2>/dev/null || continue
        ;;
    esac
    if [ -f "$ldir/disable" ] || [ -f "$ldir/remove" ]; then
      lsposed_disabled_dir="1"
    else
      lsposed_active="1"
      break
    fi
  done
  if [ "$lsposed_active" = "0" ] && [ "$lsposed_disabled_dir" = "0" ]; then
    if pidof lspd >/dev/null 2>&1 || grep -qi "lsposed" /data/adb/zygisksu/modules_info 2>/dev/null; then
      lsposed_active="1"
    fi
  fi
  if pm path io.github.fllbyx.dxwechat 2>/dev/null | grep -q '^package:' || pm path com.zxjd 2>/dev/null | grep -q '^package:' || [ -d "/data/user/0/io.github.fllbyx.dxwechat" ] || [ -d "/data/user/0/com.zxjd" ]; then
    dx_apk_installed="1"
  fi
  if [ "$lsposed_active" = "1" ] && [ "$dx_apk_installed" = "1" ]; then
    local lspd_db="/data/adb/lspd/config/modules_config.db"
    local sqlite_bin="" lsp_cnt=""
    if command -v sqlite3 >/dev/null 2>&1; then
      sqlite_bin="sqlite3"
    elif [ -x "/data/adb/ksu/bin/sqlite3" ]; then
      sqlite_bin="/data/adb/ksu/bin/sqlite3"
    elif [ -x "/data/adb/ap/bin/sqlite3" ]; then
      sqlite_bin="/data/adb/ap/bin/sqlite3"
    fi
    if [ -f "$lspd_db" ] && [ -n "$sqlite_bin" ]; then
      # Modern LSPosed schema: modules_state(module_pkg_name, user_id, enabled, ...) + scope(module_pkg_name, app_pkg_name, user_id)
      lsp_cnt="$("$sqlite_bin" "$lspd_db" "SELECT COUNT(*) FROM modules_state ms INNER JOIN scope sc ON sc.module_pkg_name = ms.module_pkg_name AND sc.user_id = ms.user_id WHERE (ms.module_pkg_name='io.github.fllbyx.dxwechat' OR ms.module_pkg_name='com.zxjd') AND ms.enabled=1 AND sc.app_pkg_name='com.tencent.mm';" 2>/dev/null | tr -dc '0-9')"
      # Legacy LSPosed schema fallback: modules(mid, module_pkg_name, enabled) + scope(mid, app_pkg_name, user_id)
      if [ -z "$lsp_cnt" ]; then
        lsp_cnt="$("$sqlite_bin" "$lspd_db" "SELECT COUNT(*) FROM modules m INNER JOIN scope sc ON sc.mid = m.mid WHERE (m.module_pkg_name='io.github.fllbyx.dxwechat' OR m.module_pkg_name='com.zxjd') AND m.enabled=1 AND sc.app_pkg_name='com.tencent.mm';" 2>/dev/null | tr -dc '0-9')"
      fi
      if [ -z "$lsp_cnt" ]; then
        lsp_cnt="$("$sqlite_bin" "$lspd_db" "SELECT COUNT(*) FROM modules m INNER JOIN scope sc ON sc.module_pkg_name = m.module_pkg_name WHERE (m.module_pkg_name='io.github.fllbyx.dxwechat' OR m.module_pkg_name='com.zxjd') AND m.enabled=1 AND sc.app_pkg_name='com.tencent.mm';" 2>/dev/null | tr -dc '0-9')"
      fi
      if [ -n "$lsp_cnt" ] && [ "$lsp_cnt" -gt 0 ] 2>/dev/null; then
        dx_lsposed_enabled="1"
        [ "$ksu_dx_active" = "1" ] && dual_conflict="1"
      else
        dx_lsposed_enabled="0"
        dual_conflict="0"
      fi
    elif pidof lspd >/dev/null 2>&1; then
      # Cannot read LSPosed DB (no sqlite3): only report conflict if lspd is actively running AND logged DX hook
      if logcat -d -s LSPosedFramework:* 2>/dev/null | grep -qE 'io\.github\.fllbyx\.dxwechat|com\.zxjd'; then
        dx_lsposed_enabled="1"
        [ "$ksu_dx_active" = "1" ] && dual_conflict="1"
      fi
    fi
  fi

  local mod_selinux payload_perm
  mod_selinux="$(ls -Z "$MODDIR/zygisk/arm64-v8a.so" 2>/dev/null | awk '{print $1}')"
  payload_perm="$(stat -c %a "$MODDIR/dx_payload.bin" 2>/dev/null || toybox stat -c %a "$MODDIR/dx_payload.bin" 2>/dev/null || echo unknown)"

  local hub_file="/sdcard/Android/media/com.tencent.mm/dx/state/personal_hub.json"
  local course_cnt="0" pickup_cnt="0"
  if [ -f "$hub_file" ]; then
    course_cnt="$(grep -c '"dayOfWeek":' "$hub_file" 2>/dev/null | tr -dc '0-9')"
    pickup_cnt="$(grep -c '"pickedUp": false' "$hub_file" 2>/dev/null | tr -dc '0-9')"
  fi

  local mod_ver android_ver sdk_ver kernel_ver wc_ver wc_code
  mod_ver="$(grep -E '^version=' "$MODDIR/module.prop" 2>/dev/null | cut -d'=' -f2-)"
  android_ver="$(getprop ro.build.version.release)"
  sdk_ver="$(getprop ro.build.version.sdk)"
  kernel_ver="$(uname -r)"
  wc_ver="$(dumpsys package com.tencent.mm 2>/dev/null | grep -m1 'versionName=' | sed 's/.*versionName=//')"
  wc_code="$(dumpsys package com.tencent.mm 2>/dev/null | grep -m1 'versionCode=' | sed 's/.*versionCode=\([0-9]*\).*/\1/')"

  cat <<EOF
INJECT_ENABLED=$enabled
INJECT_PRIMARY=$primary
INJECT_DUAL=$dual
INJECT_MAIN=$main
INJECT_PUSH=$push
TRUST_DEX=$trust
LOG_FILE_ENABLED=$logf
SCHEDULE_ENABLED=$sched_on
PICKUP_AUTO_ENABLED=$pickup_auto
PICKUP_SMS_ENABLED=$pickup_sms
PICKUP_NOTIF_ENABLED=$pickup_notif
SCHEDULE_COURSE_COUNT=${course_cnt:-0}
PICKUP_PENDING_COUNT=${pickup_cnt:-0}
WECHAT_PID=${wc_pid:-}
WECHAT_PRIMARY_PID=${wc_primary_pid:-}
WECHAT_DUAL_PID=${wc_dual_pid:-}
WECHAT_DUAL_USER=${wc_dual_user:-}
WECHAT_DUAL_USERS=${wc_dual_users:-}
WECHAT_PUSH_PID=${wc_push_pid:-}
RUNTIME_READY=$zy_loaded
ZYGISK_LOADED=$zy_loaded
ZYGISK_IMPL=$zy_impl
HOT_INSTALL_NEEDS_REBOOT=$hot_needs_reboot
HOT_INSTALL_HELPER=$hot_helper
INSTALLED_AFTER_BOOT=$installed_after_boot
WECHAT_MAPS_LOADED=$wc_maps_hit
DIAG_REASON=$diag_reason
LSPOSED_INSTALLED=$lsposed_active
DX_APK_INSTALLED=$dx_apk_installed
DX_LSPOSED_ENABLED=$dx_lsposed_enabled
DUAL_MODULE_CONFLICT=$dual_conflict
MOD_SELINUX_CTX=${mod_selinux:-unknown}
PAYLOAD_PERM=${payload_perm:-unknown}
PENDING_UPDATE=$pending_update
MODULE_VERSION=${mod_ver:-1.0.3}
ANDROID_VERSION=${android_ver:-unknown}
SDK_VERSION=${sdk_ver:-0}
KERNEL_VERSION=${kernel_ver:-unknown}
WECHAT_VERSION=${wc_ver:-unknown}
WECHAT_VERSION_CODE=${wc_code:-0}
EOF
}

cmd_logs() {
  local src="${1:-all}"
  local filter="${2:-all}"
  case "$src" in
    module)
      if [ -f "$LOGFILE" ]; then
        if [ "$filter" = "err" ]; then
          grep -iE '\[ERROR\]|\[WARN\]|FAIL|ERR' "$LOGFILE" | tail -n 160
        else
          tail -n 160 "$LOGFILE"
        fi
      else
        echo "(暂无模块运行日志，启动微信后自动生成)"
      fi
      ;;
    logcat)
      if [ "$filter" = "err" ]; then
        logcat -d -v time -s DXZygisk:W DX:W AndroidRuntime:E | tail -n 160
      else
        logcat -d -v time -s DXZygisk:* DX:* | tail -n 160
      fi
      ;;
    all|*)
      echo "===== [模块运行日志] ====="
      if [ -f "$LOGFILE" ]; then
        if [ "$filter" = "err" ]; then
          grep -iE '\[ERROR\]|\[WARN\]|FAIL|ERR' "$LOGFILE" | tail -n 90
        else
          tail -n 90 "$LOGFILE"
        fi
      else
        echo "(暂无模块运行日志)"
      fi
      echo ""
      echo "===== [实时系统日志] ====="
      if [ "$filter" = "err" ]; then
        logcat -d -v time -s DXZygisk:W DX:W AndroidRuntime:E DEBUG:I art:F libc:F | tail -n 160
      else
        logcat -d -v time -s DXZygisk:* DX:* AndroidRuntime:E DEBUG:I art:F libc:F | tail -n 160
      fi
      ;;
  esac
}

cmd_clear_logs() {
  : > "$LOGFILE"
  chmod 0644 "$LOGFILE"
  logcat -c 2>/dev/null || true
  printf '%s [WEBUI] Logs cleared\n' "$(date '+%Y-%m-%d %H:%M:%S')" >> "$LOGFILE"
  echo "OK=CLEARED"
}

cmd_export_logs() {
  local ts out
  ts="$(date '+%Y%m%d_%H%M%S')"
  out="/sdcard/Download/DX_log_${ts}.txt"
  mkdir -p /sdcard/Download
  {
    echo "===== DX 1.0.3 Diagnostics & Runtime Log ====="
    echo "ExportedAt: $(date '+%Y-%m-%d %H:%M:%S')"
    echo "Author: 阿詀"
    echo ""
    echo "----- Status Snapshot -----"
    cmd_status
    echo ""
    echo "----- Zygisk Loader & Module Permissions -----"
    if [ -f "/data/adb/zygisksu/modules_info" ]; then
      echo "[/data/adb/zygisksu/modules_info]"
      cat "/data/adb/zygisksu/modules_info" 2>/dev/null
    fi
    if [ -f "/data/adb/rezygisk/modules_info" ]; then
      echo "[/data/adb/rezygisk/modules_info]"
      cat "/data/adb/rezygisk/modules_info" 2>/dev/null
    fi
    echo "[Module Files & SELinux]"
    ls -laZ "$MODDIR" "$MODDIR/zygisk" "$MODDIR/assets" 2>/dev/null || ls -la "$MODDIR" "$MODDIR/zygisk" "$MODDIR/assets" 2>/dev/null
    echo ""
    if [ -f "/sdcard/Android/media/com.tencent.mm/dx/last_crash.txt" ]; then
      echo "----- Last Uncaught Crash -----"
      cat "/sdcard/Android/media/com.tencent.mm/dx/last_crash.txt"
      echo ""
    fi
    if [ -f "/sdcard/Android/media/com.tencent.mm/dx/exit_reasons.txt" ]; then
      echo "----- Historical Process Exit Reasons -----"
      cat "/sdcard/Android/media/com.tencent.mm/dx/exit_reasons.txt"
      echo ""
    fi
    if [ -f "/sdcard/Android/media/com.tencent.mm/dx/diagnostics.txt" ]; then
      echo "----- WeChat Diagnostics Report -----"
      cat "/sdcard/Android/media/com.tencent.mm/dx/diagnostics.txt"
      echo ""
    fi
    cmd_logs all all
  } > "$out" 2>&1
  chmod 0644 "$out" 2>/dev/null || true
  if [ -s "$out" ]; then
    echo "OK_EXPORT=$out"
  else
    echo "ERR=EXPORT_FAILED"
    exit 1
  fi
}

cmd_wechat() {
  local act="${1:-restart}"
  case "$act" in
    stop)
      am force-stop --user all com.tencent.mm 2>/dev/null || am force-stop com.tencent.mm
      printf '%s [WEBUI] Stopped WeChat\n' "$(date '+%Y-%m-%d %H:%M:%S')" >> "$LOGFILE"
      echo "OK=STOPPED"
      ;;
    restart)
      am force-stop --user all com.tencent.mm 2>/dev/null || am force-stop com.tencent.mm
      sleep 1
      monkey -p com.tencent.mm -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
      printf '%s [WEBUI] Restarted WeChat\n' "$(date '+%Y-%m-%d %H:%M:%S')" >> "$LOGFILE"
      echo "OK=RESTARTED"
      ;;
    *)
      echo "ERR=INVALID_ACTION"; exit 1 ;;
  esac
}

cmd_reset_config() {
  rm -f "$CFG"
  ensure_config
  printf '%s [WEBUI] Config reset to defaults\n' "$(date '+%Y-%m-%d %H:%M:%S')" >> "$LOGFILE"
  echo "OK=RESET"
}

# ── Dual-Track V2 Module-Level Theme / Framework Pack Commands ────────────────

v2_read_prop() {
  local key="$1" def="$2" val
  if [ ! -f "$V2_META_PROP" ]; then
    echo "$def"
    return
  fi
  val="$(grep -E "^${key}=" "$V2_META_PROP" 2>/dev/null | tail -n 1 | cut -d'=' -f2-)"
  if [ -z "$val" ]; then echo "$def"; else echo "$val"; fi
}

v2_json_escape() {
  printf '%s' "$1" | sed 's/\\/\\\\/g; s/"/\\"/g' | tr '\n\r\t' '   '
}

v2_json_get_str() {
  local json="$1" key="$2"
  printf '%s' "$json" | tr '\n\r' '  ' | sed -n "s/.*\"${key}\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p" | head -n 1
}

v2_json_get_num() {
  local json="$1" key="$2"
  printf '%s' "$json" | tr '\n\r' '  ' | sed -n "s/.*\"${key}\"[[:space:]]*:[[:space:]]*\([0-9][0-9]*\).*/\1/p" | head -n 1
}

v2_json_get_bool() {
  local json="$1" key="$2"
  printf '%s' "$json" | tr '\n\r' '  ' | sed -n "s/.*\"${key}\"[[:space:]]*:[[:space:]]*\(true\|false\).*/\1/p" | head -n 1
}

v2_read_magic4() {
  local f="$1" m=""
  if command -v od >/dev/null 2>&1; then
    m="$(od -An -tx1 -N4 "$f" 2>/dev/null | tr -d ' \n\r\t' | tr 'A-F' 'a-f')"
  elif command -v toybox >/dev/null 2>&1; then
    m="$(toybox od -An -tx1 -N4 "$f" 2>/dev/null | tr -d ' \n\r\t' | tr 'A-F' 'a-f')"
  elif command -v hexdump >/dev/null 2>&1; then
    m="$(hexdump -vn4 -e '4/1 "%02x"' "$f" 2>/dev/null | tr 'A-F' 'a-f')"
  fi
  echo "$m"
}

v2_file_size() {
  local f="$1" sz=""
  sz="$(stat -c %s "$f" 2>/dev/null || toybox stat -c %s "$f" 2>/dev/null || wc -c < "$f" 2>/dev/null | tr -dc '0-9')"
  echo "${sz:-0}"
}

v2_sha256() {
  local f="$1" h=""
  if command -v sha256sum >/dev/null 2>&1; then
    h="$(sha256sum "$f" 2>/dev/null | awk '{print $1}')"
  elif command -v toybox >/dev/null 2>&1; then
    h="$(toybox sha256sum "$f" 2>/dev/null | awk '{print $1}')"
  fi
  echo "$h"
}

v2_write_meta_files() {
  local enabled="$1" pack_id="$2" pack_name="$3" pack_ver="$4" takeover="$5" sha="$6" sz="$7" imp_at="$8" clear_seq="$9"
  local tmp_prop="${V2_META_PROP}.tmp.$$"
  cat > "$tmp_prop" <<EOF
V2_ENABLED=$enabled
V2_PACK_ID=$pack_id
V2_PACK_NAME=$pack_name
V2_PACK_VERSION=$pack_ver
V2_TAKEOVER_MODE=$takeover
V2_SHA256=$sha
V2_SIZE_BYTES=$sz
V2_IMPORTED_AT=$imp_at
V2_CLEAR_TRIP_SEQ=$clear_seq
EOF
  mv -f "$tmp_prop" "$V2_META_PROP"
  chmod 0644 "$V2_META_PROP"

  local en_bool="false"
  [ "$enabled" = "1" ] && en_bool="true"
  local esc_id esc_name esc_ver esc_mode esc_sha
  esc_id="$(v2_json_escape "$pack_id")"
  esc_name="$(v2_json_escape "$pack_name")"
  esc_ver="$(v2_json_escape "$pack_ver")"
  esc_mode="$(v2_json_escape "$takeover")"
  esc_sha="$(v2_json_escape "$sha")"

  local tmp_json="${V2_META_JSON}.tmp.$$"
  cat > "$tmp_json" <<EOF
{
  "enabled": $en_bool,
  "packId": "$esc_id",
  "packName": "$esc_name",
  "packVersion": "$esc_ver",
  "takeoverMode": "$esc_mode",
  "sha256": "$esc_sha",
  "sizeBytes": ${sz:-0},
  "importedAt": ${imp_at:-0},
  "clearTripSeq": ${clear_seq:-0},
  "source": "ksu_webui"
}
EOF
  mv -f "$tmp_json" "$V2_META_JSON"
  chmod 0644 "$V2_META_JSON"
}

v2_sync_to_all_users() {
  local copy_zip="${1:-1}" clear_trips="${2:-0}"
  local synced=0 media_root v2_dir tmp_z tmp_m
  for media_root in /storage/emulated/*/Android/media/com.tencent.mm; do
    [ -d "$media_root" ] || continue
    v2_dir="$media_root/dx/v2"
    mkdir -p "$v2_dir" 2>/dev/null || continue
    chmod 0755 "$media_root/dx" "$v2_dir" 2>/dev/null || true
    if [ "$copy_zip" = "1" ] && [ -f "$V2_ACTIVE_ZIP" ]; then
      tmp_z="$v2_dir/.active_v2.zip.tmp.$$"
      if cp -f "$V2_ACTIVE_ZIP" "$tmp_z" 2>/dev/null; then
        chmod 0644 "$tmp_z" 2>/dev/null || true
        mv -f "$tmp_z" "$v2_dir/active_v2.zip" 2>/dev/null || rm -f "$tmp_z"
      fi
    fi
    if [ -f "$V2_META_JSON" ]; then
      tmp_m="$v2_dir/.v2_meta.json.tmp.$$"
      if cp -f "$V2_META_JSON" "$tmp_m" 2>/dev/null; then
        chmod 0644 "$tmp_m" 2>/dev/null || true
        mv -f "$tmp_m" "$v2_dir/v2_meta.json" 2>/dev/null || rm -f "$tmp_m"
      fi
    fi
    if [ "$clear_trips" = "1" ]; then
      rm -f "$v2_dir/v2_tripped.json" "$v2_dir/v2_boot_guard.json" 2>/dev/null || true
    fi
    synced=$((synced + 1))
  done

  if [ "$synced" -eq 0 ]; then
    v2_dir="/sdcard/Android/media/com.tencent.mm/dx/v2"
    mkdir -p "$v2_dir" 2>/dev/null || true
    if [ "$copy_zip" = "1" ] && [ -f "$V2_ACTIVE_ZIP" ]; then
      tmp_z="$v2_dir/.active_v2.zip.tmp.$$"
      if cp -f "$V2_ACTIVE_ZIP" "$tmp_z" 2>/dev/null; then
        chmod 0644 "$tmp_z" 2>/dev/null || true
        mv -f "$tmp_z" "$v2_dir/active_v2.zip" 2>/dev/null || rm -f "$tmp_z"
      fi
    fi
    if [ -f "$V2_META_JSON" ]; then
      tmp_m="$v2_dir/.v2_meta.json.tmp.$$"
      if cp -f "$V2_META_JSON" "$tmp_m" 2>/dev/null; then
        chmod 0644 "$tmp_m" 2>/dev/null || true
        mv -f "$tmp_m" "$v2_dir/v2_meta.json" 2>/dev/null || rm -f "$tmp_m"
      fi
    fi
    if [ "$clear_trips" = "1" ]; then
      rm -f "$v2_dir/v2_tripped.json" "$v2_dir/v2_boot_guard.json" 2>/dev/null || true
    fi
    [ -f "$v2_dir/v2_meta.json" ] && synced=1
  fi
  echo "$synced"
}

cmd_v2_status() {
  local installed="0" enabled="0" pack_id="" pack_name="" pack_ver="" takeover="skin" sha="" sz="0" imp_at="0"
  if [ -f "$V2_ACTIVE_ZIP" ] && [ -f "$V2_META_PROP" ]; then
    installed="1"
    enabled="$(v2_read_prop V2_ENABLED 1)"
    pack_id="$(v2_read_prop V2_PACK_ID '')"
    pack_name="$(v2_read_prop V2_PACK_NAME '')"
    pack_ver="$(v2_read_prop V2_PACK_VERSION '1.0.0')"
    takeover="$(v2_read_prop V2_TAKEOVER_MODE 'skin')"
    sha="$(v2_read_prop V2_SHA256 '')"
    sz="$(v2_read_prop V2_SIZE_BYTES '0')"
    imp_at="$(v2_read_prop V2_IMPORTED_AT '0')"
  fi

  local tripped="0" trip_reason="" rt_active="0" rt_summary="" f raw t_bool r_txt a_bool s_txt
  for f in /storage/emulated/*/Android/media/com.tencent.mm/dx/v2/v2_tripped.json /sdcard/Android/media/com.tencent.mm/dx/v2/v2_tripped.json; do
    [ -f "$f" ] || continue
    raw="$(cat "$f" 2>/dev/null)"
    t_bool="$(v2_json_get_bool "$raw" tripped)"
    if [ "$t_bool" = "true" ]; then
      tripped="1"
      r_txt="$(v2_json_get_str "$raw" reason)"
      trip_reason="${r_txt:-连续两次启动未稳定，已自动熔断并回退默认 DL-UI}"
      break
    fi
  done

  for f in /storage/emulated/*/Android/media/com.tencent.mm/dx/v2/v2_runtime_diag.json /sdcard/Android/media/com.tencent.mm/dx/v2/v2_runtime_diag.json; do
    [ -f "$f" ] || continue
    raw="$(cat "$f" 2>/dev/null)"
    a_bool="$(v2_json_get_bool "$raw" active)"
    [ "$a_bool" = "true" ] && rt_active="1"
    s_txt="$(v2_json_get_str "$raw" summary)"
    if [ -n "$s_txt" ]; then
      rt_summary="$s_txt"
      break
    fi
  done

  cat <<EOF
V2_INSTALLED=$installed
V2_ENABLED=$enabled
V2_PACK_ID=$pack_id
V2_PACK_NAME=$pack_name
V2_PACK_VERSION=$pack_ver
V2_TAKEOVER_MODE=$takeover
V2_SHA256=$sha
V2_SIZE_BYTES=$sz
V2_IMPORTED_AT=$imp_at
V2_TRIPPED=$tripped
V2_TRIPPED_REASON=$trip_reason
V2_RUNTIME_ACTIVE=$rt_active
V2_RUNTIME_SUMMARY=$rt_summary
EOF
}

cmd_v2_scan() {
  mkdir -p "$V2_SCAN_DIR" 2>/dev/null || true
  local f base sz count=0
  if [ -d "$V2_SCAN_DIR" ]; then
    for f in "$V2_SCAN_DIR"/*.zip "$V2_SCAN_DIR"/*.dxtheme "$V2_SCAN_DIR"/*.ZIP "$V2_SCAN_DIR"/*.DXTHEME; do
      [ -f "$f" ] || continue
      base="${f##*/}"
      sz="$(v2_file_size "$f")"
      printf 'FILE=%s|%s|%s\n' "$base" "$sz" "$f"
      count=$((count + 1))
    done
  fi
  echo "OK_V2_SCAN=$count"
}

cmd_v2_install() {
  local src="$1"
  if [ -z "$src" ]; then
    echo "ERR=EMPTY_PATH"
    exit 1
  fi
  if [ ! -f "$src" ] || [ ! -r "$src" ]; then
    echo "ERR=FILE_NOT_FOUND"
    exit 1
  fi

  local sz magic
  sz="$(v2_file_size "$src")"
  if [ "$sz" -lt 22 ] 2>/dev/null; then
    echo "ERR=FILE_TOO_SMALL"
    exit 1
  fi
  if [ "$sz" -gt "$V2_MAX_BYTES" ] 2>/dev/null; then
    echo "ERR=FILE_EXCEEDS_40MB"
    exit 1
  fi

  magic="$(v2_read_magic4 "$src")"
  if [ -n "$magic" ] && [ "$magic" != "504b0304" ]; then
    echo "ERR=INVALID_ZIP_MAGIC"
    exit 1
  fi

  local unzip_bin=""
  if command -v unzip >/dev/null 2>&1; then
    unzip_bin="unzip"
  elif command -v toybox >/dev/null 2>&1 && toybox unzip -h >/dev/null 2>&1; then
    unzip_bin="toybox unzip"
  fi

  local pack_id="" pack_name="" pack_ver="1.0.0" takeover="skin" schema="2" manifest_raw=""
  if [ -n "$unzip_bin" ]; then
    local list_out
    list_out="$($unzip_bin -l "$src" 2>/dev/null || true)"
    if printf '%s\n' "$list_out" | grep -qE '(^|[[:space:]])(/|\.\./|.*/\.\./|.*\.(dex|so|apk|jar|class|sh|elf|exe|js|wasm)([[:space:]]|$))'; then
      echo "ERR=SECURITY_REJECTED_ENTRY"
      exit 1
    fi
    manifest_raw="$($unzip_bin -p "$src" manifest.json 2>/dev/null || true)"
    if [ -z "$manifest_raw" ]; then
      echo "ERR=MISSING_MANIFEST_JSON"
      exit 1
    fi
    pack_id="$(v2_json_get_str "$manifest_raw" id)"
    pack_name="$(v2_json_get_str "$manifest_raw" name)"
    pack_ver="$(v2_json_get_str "$manifest_raw" version)"
    takeover="$(v2_json_get_str "$manifest_raw" takeoverMode)"
    schema="$(v2_json_get_num "$manifest_raw" engineSchema)"
    if [ -n "$schema" ] && [ "$schema" != "1" ] && [ "$schema" != "2" ]; then
      echo "ERR=UNSUPPORTED_SCHEMA"
      exit 1
    fi
    [ -z "$takeover" ] && takeover="skin"
    case "$takeover" in
      skin|slot|headless) ;;
      *) echo "ERR=INVALID_TAKEOVER_MODE"; exit 1 ;;
    esac
  fi

  if [ -z "$pack_id" ]; then
    pack_id="$(basename "$src" | sed 's/\.[^.]*$//' | tr -cd 'A-Za-z0-9_-' | cut -c1-40)"
    [ -z "$pack_id" ] && pack_id="v2_pack"
  fi
  [ -z "$pack_name" ] && pack_name="$pack_id"
  [ -z "$pack_ver" ] && pack_ver="1.0.0"

  local sha now_ms tmp_zip synced
  sha="$(v2_sha256 "$src")"
  now_ms="$(date +%s 2>/dev/null)000"
  tmp_zip="${V2_ACTIVE_ZIP}.tmp.$$"
  if ! cp -f "$src" "$tmp_zip" 2>/dev/null; then
    rm -f "$tmp_zip"
    echo "ERR=COPY_FAILED"
    exit 1
  fi
  chmod 0644 "$tmp_zip"
  mv -f "$tmp_zip" "$V2_ACTIVE_ZIP"

  v2_write_meta_files "1" "$pack_id" "$pack_name" "$pack_ver" "$takeover" "$sha" "$sz" "$now_ms" "$now_ms"
  synced="$(v2_sync_to_all_users 1 1)"
  printf '%s [WEBUI] V2 installed id=%s mode=%s users=%s sha=%s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$pack_id" "$takeover" "$synced" "$sha" >> "$LOGFILE"
  echo "OK_V2_INSTALL=$synced"
  echo "V2_PACK_ID=$pack_id"
  echo "V2_PACK_NAME=$pack_name"
  echo "V2_PACK_VERSION=$pack_ver"
  echo "V2_TAKEOVER_MODE=$takeover"
}

cmd_v2_toggle() {
  local val="$1"
  case "$val" in
    0|1) ;;
    *) echo "ERR=INVALID_VAL"; exit 1 ;;
  esac
  if [ ! -f "$V2_ACTIVE_ZIP" ] || [ ! -f "$V2_META_PROP" ]; then
    echo "ERR=V2_NOT_INSTALLED"
    exit 1
  fi
  local pack_id pack_name pack_ver takeover sha sz imp_at clear_seq synced
  pack_id="$(v2_read_prop V2_PACK_ID '')"
  pack_name="$(v2_read_prop V2_PACK_NAME '')"
  pack_ver="$(v2_read_prop V2_PACK_VERSION '1.0.0')"
  takeover="$(v2_read_prop V2_TAKEOVER_MODE 'skin')"
  sha="$(v2_read_prop V2_SHA256 '')"
  sz="$(v2_read_prop V2_SIZE_BYTES '0')"
  imp_at="$(v2_read_prop V2_IMPORTED_AT '0')"
  clear_seq="$(v2_read_prop V2_CLEAR_TRIP_SEQ '0')"
  if [ "$val" = "1" ]; then
    clear_seq="$(date +%s 2>/dev/null)000"
  fi
  v2_write_meta_files "$val" "$pack_id" "$pack_name" "$pack_ver" "$takeover" "$sha" "$sz" "$imp_at" "$clear_seq"
  synced="$(v2_sync_to_all_users 1 "$val")"
  printf '%s [WEBUI] V2 toggle=%s synced=%s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$val" "$synced" >> "$LOGFILE"
  echo "OK_V2_TOGGLE=$val"
}

cmd_v2_clear_trip() {
  local cleared=0 v2_dir
  for v2_dir in /storage/emulated/*/Android/media/com.tencent.mm/dx/v2 /sdcard/Android/media/com.tencent.mm/dx/v2; do
    [ -d "$v2_dir" ] || continue
    rm -f "$v2_dir/v2_tripped.json" "$v2_dir/v2_boot_guard.json" 2>/dev/null || true
    cleared=$((cleared + 1))
  done
  if [ -f "$V2_META_PROP" ]; then
    local enabled pack_id pack_name pack_ver takeover sha sz imp_at now_ms
    enabled="$(v2_read_prop V2_ENABLED 1)"
    pack_id="$(v2_read_prop V2_PACK_ID '')"
    pack_name="$(v2_read_prop V2_PACK_NAME '')"
    pack_ver="$(v2_read_prop V2_PACK_VERSION '1.0.0')"
    takeover="$(v2_read_prop V2_TAKEOVER_MODE 'skin')"
    sha="$(v2_read_prop V2_SHA256 '')"
    sz="$(v2_read_prop V2_SIZE_BYTES '0')"
    imp_at="$(v2_read_prop V2_IMPORTED_AT '0')"
    now_ms="$(date +%s 2>/dev/null)000"
    v2_write_meta_files "$enabled" "$pack_id" "$pack_name" "$pack_ver" "$takeover" "$sha" "$sz" "$imp_at" "$now_ms"
    v2_sync_to_all_users 0 1 >/dev/null 2>&1 || true
  fi
  printf '%s [WEBUI] V2 cleared trip flags across %d dir(s)\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$cleared" >> "$LOGFILE"
  echo "OK_V2_CLEAR_TRIP=$cleared"
}

cmd_v2_remove() {
  rm -f "$V2_ACTIVE_ZIP" "$V2_META_PROP" "$V2_META_JSON" 2>/dev/null || true
  local removed=0 v2_dir
  for v2_dir in /storage/emulated/*/Android/media/com.tencent.mm/dx/v2 /sdcard/Android/media/com.tencent.mm/dx/v2; do
    [ -d "$v2_dir" ] || continue
    rm -f "$v2_dir/active_v2.zip" "$v2_dir/v2_meta.json" "$v2_dir/v2_tripped.json" "$v2_dir/v2_boot_guard.json" "$v2_dir/v2_runtime_diag.json" 2>/dev/null || true
    removed=$((removed + 1))
  done
  printf '%s [WEBUI] V2 removed and rolled back to DL-UI (%d dir(s))\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$removed" >> "$LOGFILE"
  echo "OK_V2_REMOVE=$removed"
}

case "${1:-status}" in
  status)                cmd_status ;;
  set)                   set_prop "$2" "$3" ;;
  logs)                  cmd_logs "$2" "$3" ;;
  clear-logs)            cmd_clear_logs ;;
  export-logs)           cmd_export_logs ;;
  wechat)                cmd_wechat "$2" ;;
  restart_wechat)        cmd_wechat restart ;;
  reset-config)          cmd_reset_config ;;
  cleanup)               cleanup_trace_files ;;
  sync-pickup-sms)       cmd_sync_pickup_sms ;;
  import-schedule-begin) cmd_import_schedule_begin ;;
  import-schedule-chunk) cmd_import_schedule_chunk "$2" ;;
  import-schedule-commit) cmd_import_schedule_commit ;;
  v2_status|v2-status)   cmd_v2_status ;;
  v2_scan|v2-scan)       cmd_v2_scan ;;
  v2_install|v2-install) cmd_v2_install "$2" ;;
  v2_toggle|v2-toggle)   cmd_v2_toggle "$2" ;;
  v2_clear_trip|v2-clear-trip) cmd_v2_clear_trip ;;
  v2_remove|v2-remove)   cmd_v2_remove ;;
  *)                     echo "ERR=UNKNOWN_CMD"; exit 1 ;;
esac
