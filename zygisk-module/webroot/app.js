(function () {
  "use strict";

  const BRIDGE = "/data/adb/modules/dx_zygisk/bin/webui_bridge.sh";
  const GUIDE_VER_KEY = "dx_webui_onboarding_ver";
  const CURRENT_GUIDE_VER = "1";
  let currentLogSrc = "all";
  let currentLogFilter = "all";
  let toastTimer = null;

  function $(id) {
    return document.getElementById(id);
  }

  function showToast(msg, ms) {
    const el = $("toast");
    if (!el) return;
    el.textContent = String(msg || "");
    el.classList.remove("hidden");
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(function () {
      el.classList.add("hidden");
    }, ms || 2400);
  }

  function ksuExec(cmd) {
    return new Promise(function (resolve, reject) {
      if (window.ksu && typeof window.ksu.exec === "function") {
        const cbName = "_dx_cb_" + Date.now() + "_" + Math.floor(Math.random() * 100000);
        window[cbName] = function (errno, stdout, stderr) {
          try { delete window[cbName]; } catch (_) {}
          if (Number(errno) === 0) {
            resolve(String(stdout || ""));
          } else {
            reject(new Error(String(stderr || stdout || ("exit " + errno))));
          }
        };
        try {
          const ret = window.ksu.exec(cmd, "{}", cbName);
          if (ret && typeof ret.then === "function") {
            ret.then(function (res) {
              try { delete window[cbName]; } catch (_) {}
              if (res && typeof res === "object") {
                if (Number(res.errno || 0) === 0) resolve(String(res.stdout || ""));
                else reject(new Error(String(res.stderr || res.stdout || "exec failed")));
              } else {
                resolve(String(res || ""));
              }
            }).catch(function (err) {
              try { delete window[cbName]; } catch (_) {}
              reject(err);
            });
          }
        } catch (err) {
          try { delete window[cbName]; } catch (_) {}
          reject(err);
        }
      } else {
        reject(new Error("请在 Root 管理器的模块 WebUI 中打开"));
      }
    });
  }

  function runBridge(args) {
    return ksuExec("sh " + BRIDGE + " " + args);
  }

  function shQuote(str) {
    return "'" + String(str || "").replace(/'/g, "'\\''") + "'";
  }

  function formatBytesHuman(bytes) {
    const n = Number(bytes || 0);
    if (!isFinite(n) || n <= 0) return "0 B";
    if (n >= 1048576) return (n / 1048576).toFixed(2) + " MB";
    if (n >= 1024) return Math.max(1, Math.round(n / 1024)) + " KB";
    return n + " B";
  }

  function parseKv(text) {
    const out = {};
    String(text || "").split(/\r?\n/).forEach(function (line) {
      const idx = line.indexOf("=");
      if (idx > 0) {
        out[line.slice(0, idx).trim()] = line.slice(idx + 1).trim();
      }
    });
    return out;
  }

  function setSwitchChecked(id, val) {
    const el = $(id);
    if (el) el.checked = (val === "1" || val === "true");
  }

  function buildDiagBanner(level, pillLabel, codeLabel, bodyText, metaText) {
    const card = document.createElement("div");
    card.className = "diag-banner " + (level === "danger" ? "is-danger" : "is-warn");

    const head = document.createElement("div");
    head.className = "diag-head";

    const pill = document.createElement("span");
    pill.className = "diag-pill";
    const dot = document.createElement("span");
    dot.className = "diag-dot";
    pill.appendChild(dot);
    pill.appendChild(document.createTextNode(pillLabel));
    head.appendChild(pill);

    if (codeLabel) {
      const code = document.createElement("span");
      code.className = "diag-code";
      code.textContent = codeLabel;
      head.appendChild(code);
    }

    const body = document.createElement("div");
    body.className = "diag-body";
    body.textContent = bodyText;

    card.appendChild(head);
    card.appendChild(body);

    if (metaText) {
      const meta = document.createElement("div");
      meta.className = "diag-meta";
      meta.textContent = metaText;
      card.appendChild(meta);
    }
    return card;
  }

  function renderDiagBanners(kv) {
    const host = $("diagBannerHost");
    if (!host) return;
    while (host.firstChild) {
      host.removeChild(host.firstChild);
    }

    const runtimeReady = kv.RUNTIME_READY === "1";
    const zyLoaded = kv.ZYGISK_LOADED === "1";
    const hotNeedsReboot = kv.HOT_INSTALL_NEEDS_REBOOT === "1";
    const hotHelper = kv.HOT_INSTALL_HELPER === "1";
    const zyImpl = kv.ZYGISK_IMPL || "unknown";
    const diagReason = kv.DIAG_REASON || "";
    const dualConflict = kv.DUAL_MODULE_CONFLICT === "1";

    if (zyImpl === "none" || diagReason === "NO_ZYGISK_IMPL") {
      host.appendChild(
        buildDiagBanner(
          "danger",
          "Zygisk 未启用",
          "NO_ZYGISK_IMPL",
          "未检测到正在运行的 Zygisk 引擎（Zygisk Next / ReZygisk / Magisk Zygisk）— 请先安装或开启 Zygisk 后完整重启手机！",
          "当前环境：未发现 zn-daemon / rezygiskd / zygiskd 守护进程。"
        )
      );
    } else if ((!runtimeReady && !zyLoaded) || hotNeedsReboot) {
      const metaParts = [];
      metaParts.push("Zygisk 引擎: " + zyImpl);
      metaParts.push("加载状态: " + (zyLoaded ? "旧版本已加载" : "未加载 (ZYGISK_LOADED=0)"));
      if (hotHelper) metaParts.push("检测到热安装工具 (hot_install_helper)");
      if (kv.INSTALLED_AFTER_BOOT === "1") metaParts.push("模块文件修改时间晚于本次开机");
      if (kv.WECHAT_MAPS_LOADED === "0" && kv.WECHAT_PID) metaParts.push("微信进程内存映射中未发现 dx_zygisk");
      host.appendChild(
        buildDiagBanner(
          "danger",
          "Zygisk 未加载 · 需完整重启",
          diagReason || "REBOOT_REQUIRED",
          "检测到 Zygisk 守护进程尚未加载本模块（常见原因：使用了热安装工具或刷入后未重启，Zygisk 仅在开机/软重启阶段加载 .so）— 请完整重启手机一次！",
          metaParts.join(" · ")
        )
      );
    }

    if (dualConflict) {
      host.appendChild(
        buildDiagBanner(
          "warn",
          "双模块共存提醒",
          "DUAL_MODULE_CONFLICT",
          "检测到设备同时启用了 LSPosed 与 DX APK（io.github.fllbyx.dxwechat）以及本 Zygisk 模块 — 双版本并存可能导致重复 Hook 或状态显示冲突，建议在 LSPosed 中取消勾选微信，或卸载其中一个版本！",
          "若仅使用 Zygisk 独立版，无需安装 DX APK；若使用 LSPosed 版，可在管理器中关闭 dx_zygisk。"
        )
      );
    }
  }

  function applyStatus(kv) {
    const enabled = kv.INJECT_ENABLED !== "0";
    const primaryOn = kv.INJECT_PRIMARY !== "0";
    const dualOn = kv.INJECT_DUAL !== "0";
    const pending = kv.PENDING_UPDATE === "1";
    const ready = kv.RUNTIME_READY === "1";
    const zyLoaded = kv.ZYGISK_LOADED !== undefined ? kv.ZYGISK_LOADED === "1" : ready;
    const hotNeedsReboot = kv.HOT_INSTALL_NEEDS_REBOOT === "1";
    const zyImpl = kv.ZYGISK_IMPL || "unknown";
    const diagReason = kv.DIAG_REASON || "";
    const ver = kv.MODULE_VERSION || "1.0.5";

    $("verPill").textContent = "v" + ver.replace(/^v/i, "");
    $("aboutVer").textContent = ver.replace(/^v/i, "");

    const railFooter = $("railFooter");
    if (railFooter) {
      while (railFooter.firstChild) railFooter.removeChild(railFooter.firstChild);
      railFooter.appendChild(document.createTextNode("DX " + ver.replace(/^v/i, "")));
      railFooter.appendChild(document.createElement("br"));
      railFooter.appendChild(document.createTextNode("阿詀"));
    }

    renderDiagBanners(kv);

    const badge = $("statusBadge");
    badge.classList.remove("paused", "danger");
    if (zyImpl === "none" || diagReason === "NO_ZYGISK_IMPL") {
      badge.textContent = "无 Zygisk";
      badge.classList.add("danger");
    } else if ((!ready && !zyLoaded) || hotNeedsReboot) {
      badge.textContent = "未加载·需重启";
      badge.classList.add("danger");
    } else if (pending) {
      badge.textContent = "待重启";
      badge.classList.add("paused");
    } else if (!enabled || (!primaryOn && !dualOn)) {
      badge.textContent = "已暂停";
      badge.classList.add("paused");
    } else if (primaryOn && !dualOn) {
      badge.textContent = "仅主微信";
    } else if (!primaryOn && dualOn) {
      badge.textContent = "仅分身";
    } else {
      badge.textContent = "已启用";
    }

    const banner = $("pendingBanner");
    if (pending && zyLoaded && !hotNeedsReboot) {
      banner.classList.remove("hidden");
    } else {
      banner.classList.add("hidden");
    }

    setSwitchChecked("swMasterOverview", enabled ? "1" : "0");
    setSwitchChecked("swPrimaryOverview", primaryOn ? "1" : "0");
    setSwitchChecked("swDualOverview", dualOn ? "1" : "0");
    setSwitchChecked("swEnabled", kv.INJECT_ENABLED || "1");
    setSwitchChecked("swPrimary", kv.INJECT_PRIMARY || "1");
    setSwitchChecked("swDual", kv.INJECT_DUAL || "1");
    setSwitchChecked("swMain", kv.INJECT_MAIN || "1");
    setSwitchChecked("swPush", kv.INJECT_PUSH || "1");
    setSwitchChecked("swLogFile", kv.LOG_FILE_ENABLED || "1");
    setSwitchChecked("swScheduleEnabled", kv.SCHEDULE_ENABLED || "1");
    setSwitchChecked("swPickupAuto", kv.PICKUP_AUTO_ENABLED || "1");
    setSwitchChecked("swPickupSms", kv.PICKUP_SMS_ENABLED || "1");
    setSwitchChecked("swPickupNotif", kv.PICKUP_NOTIF_ENABLED || "1");

    const schedBadge = $("schedCountBadge");
    if (schedBadge) {
      schedBadge.textContent = (kv.SCHEDULE_COURSE_COUNT || "0") + " 节课程";
    }
    const pickupBadge = $("pickupCountBadge");
    if (pickupBadge) {
      pickupBadge.textContent = "待取 " + (kv.PICKUP_PENDING_COUNT || "0") + " 件";
    }

    const statMod = $("statModState");
    statMod.classList.remove("ok", "warn", "danger");
    const scopeSummary = (primaryOn ? "主开" : "主关") + " / " + (dualOn ? "分身开" : "分身关");
    if (zyImpl === "none" || diagReason === "NO_ZYGISK_IMPL") {
      statMod.textContent = "未启用 Zygisk";
      statMod.classList.add("danger");
      $("statModSub").textContent = "请安装并开启 Zygisk";
    } else if ((!ready && !zyLoaded) || hotNeedsReboot) {
      statMod.textContent = "未加载 (需重启)";
      statMod.classList.add("danger");
      $("statModSub").textContent = zyImpl + " · 请完整重启手机";
    } else if (enabled && ready) {
      statMod.textContent = (primaryOn || dualOn) ? "运行正常" : "全部关闭";
      statMod.classList.add((primaryOn || dualOn) ? "ok" : "warn");
      $("statModSub").textContent = scopeSummary;
    } else if (enabled) {
      statMod.textContent = "已开启";
      statMod.classList.add("warn");
      $("statModSub").textContent = pending ? "请重启设备生效" : scopeSummary;
    } else {
      statMod.textContent = "已暂停";
      statMod.classList.add("warn");
      $("statModSub").textContent = "总开关已关闭";
    }

    const aboutZygisk = $("aboutZygisk");
    if (aboutZygisk) {
      const loadTag = zyLoaded ? "已加载" : "未加载";
      aboutZygisk.textContent = zyImpl + " (" + loadTag + ")";
    }

    const primaryPid = kv.WECHAT_PRIMARY_PID || "";
    const dualPid = kv.WECHAT_DUAL_PID || "";
    const dualUser = kv.WECHAT_DUAL_USER || kv.WECHAT_DUAL_USERS || "";
    const pid = kv.WECHAT_PID || "";
    const pushPid = kv.WECHAT_PUSH_PID || "";
    if (primaryPid) {
      $("statWcPid").textContent = "主 PID " + primaryPid;
    } else if (pid && !dualPid) {
      $("statWcPid").textContent = "PID " + pid;
    } else {
      $("statWcPid").textContent = "主微信未运行";
    }
    if (dualPid) {
      const uTag = dualUser ? ("(u" + dualUser.split(",")[0] + ") ") : "";
      $("statWcPush").textContent = "分身" + uTag + "PID " + dualPid;
    } else if (kv.WECHAT_DUAL_USERS) {
      $("statWcPush").textContent = "分身(u" + kv.WECHAT_DUAL_USERS + ") 未运行";
    } else {
      $("statWcPush").textContent = pushPid ? ("推送 PID " + pushPid) : "推送未运行";
    }

    const wcVer = kv.WECHAT_VERSION || "未检测";
    const wcCode = kv.WECHAT_VERSION_CODE || "--";
    $("statWcVer").textContent = wcVer;
    $("statWcCode").textContent = "Code: " + wcCode;

    $("aboutWechat").textContent = wcVer + (wcCode && wcCode !== "0" ? (" (" + wcCode + ")") : "");
    $("aboutAndroid").textContent = "Android " + (kv.ANDROID_VERSION || "--") + " (API " + (kv.SDK_VERSION || "--") + ")";
    $("aboutKernel").textContent = kv.KERNEL_VERSION || "--";

    const now = new Date();
    const hh = String(now.getHours()).padStart(2, "0");
    const mm = String(now.getMinutes()).padStart(2, "0");
    const ss = String(now.getSeconds()).padStart(2, "0");
    $("lastSyncText").textContent = "已同步 " + hh + ":" + mm + ":" + ss;

    // Live-sync Step 1 badge inside the onboarding checklist card (pure textContent)
    const gBadge1 = $("guideBadge1");
    const gDesc1 = $("guideDesc1");
    const gBtn1 = $("btnGuideScope");
    if (gBadge1 && gDesc1 && gBtn1) {
      const activeScope = enabled && (primaryOn || dualOn);
      gBadge1.textContent = activeScope ? "✓" : "1";
      gBadge1.classList.toggle("done", activeScope);
      gDesc1.textContent = activeScope
        ? ("已启用：" + scopeSummary + "，重启对应微信即自动弹出引导")
        : "当前未开启注入，请先开启总开关与主微信/分身开关";
      gBtn1.textContent = activeScope ? "已开启" : "去开启";
      gBtn1.classList.toggle("done", activeScope);
    }
  }

  function applyV2Status(kv) {
    const installed = kv.V2_INSTALLED === "1";
    const enabled = kv.V2_ENABLED === "1";
    const tripped = kv.V2_TRIPPED === "1";
    const packName = kv.V2_PACK_NAME || kv.V2_PACK_ID || "V2 主题包";
    const packVer = kv.V2_PACK_VERSION || "1.0.0";
    const mode = kv.V2_TAKEOVER_MODE || "skin";
    const sha = kv.V2_SHA256 || "";
    const shortSha = sha ? sha.slice(0, 8) : "--";
    const sz = kv.V2_SIZE_BYTES || "0";
    const rtSummary = kv.V2_RUNTIME_SUMMARY || "";

    const pill = $("v2StatusPill");
    if (pill) {
      pill.classList.remove("is-ok", "is-warn", "is-danger");
      if (!installed) {
        pill.textContent = "未导入";
      } else if (tripped) {
        pill.textContent = "已触发熔断";
        pill.classList.add("is-danger");
      } else if (enabled) {
        pill.textContent = "已启用 · " + mode;
        pill.classList.add("is-ok");
      } else {
        pill.textContent = "已停用";
        pill.classList.add("is-warn");
      }
    }

    const tripBanner = $("v2TripBanner");
    if (tripBanner) {
      tripBanner.classList.toggle("hidden", !(installed && tripped));
    }
    const tripReasonEl = $("v2TripReason");
    if (tripReasonEl && kv.V2_TRIPPED_REASON) {
      tripReasonEl.textContent = kv.V2_TRIPPED_REASON;
    }

    const infoBox = $("v2InfoBox");
    if (infoBox) {
      infoBox.classList.toggle("hidden", !installed);
    }
    if (installed) {
      if ($("v2PackTitle")) $("v2PackTitle").textContent = packName + "  v" + packVer;
      if ($("v2PackMeta")) {
        $("v2PackMeta").textContent = "接管模式：" + mode + " · SHA-256：" + shortSha + " · " + formatBytesHuman(sz);
      }
      const diagEl = $("v2RuntimeDiag");
      if (diagEl) {
        diagEl.classList.toggle("hidden", !rtSummary);
        if (rtSummary) diagEl.textContent = "微信实况：" + rtSummary;
      }
    }

    const toggleRow = $("v2ToggleRow");
    if (toggleRow) toggleRow.classList.toggle("hidden", !installed);
    setSwitchChecked("swV2Enabled", enabled ? "1" : "0");

    const dangerBar = $("v2DangerBar");
    if (dangerBar) dangerBar.classList.toggle("hidden", !installed);
    const btnClear = $("btnV2ClearTrip");
    if (btnClear) btnClear.classList.toggle("hidden", !(installed && tripped));
  }

  function refreshV2Status(silent) {
    return runBridge("v2_status").then(function (out) {
      applyV2Status(parseKv(out));
    }).catch(function (err) {
      const pill = $("v2StatusPill");
      if (pill) pill.textContent = "离线";
      if (!silent) showToast("读取 V2 状态失败: " + err.message);
    });
  }

  function installV2FromPath(filePath) {
    const cleanPath = String(filePath || "").trim();
    if (!cleanPath) {
      showToast("请输入或选择一个 V2 压缩包路径");
      return Promise.resolve();
    }
    showToast("正在校验并同步 V2 压缩包至微信...");
    return runBridge("v2_install " + shQuote(cleanPath)).then(function (out) {
      const kv = parseKv(out);
      const users = kv.OK_V2_INSTALL || "1";
      const name = kv.V2_PACK_NAME || kv.V2_PACK_ID || "V2 主题包";
      const mode = kv.V2_TAKEOVER_MODE || "skin";
      showToast("已导入「" + name + "」[" + mode + "]（同步 " + users + " 个微信空间），请重启微信生效", 3800);
      return refreshV2Status(true);
    }).catch(function (err) {
      showToast("V2 导入失败: " + err.message, 3600);
    });
  }

  function renderV2ScanResults(rawOut) {
    const listEl = $("v2ScanList");
    if (!listEl) return;
    while (listEl.firstChild) listEl.removeChild(listEl.firstChild);

    const items = [];
    String(rawOut || "").split(/\r?\n/).forEach(function (line) {
      if (line.indexOf("FILE=") !== 0) return;
      const body = line.slice(5);
      const parts = body.split("|");
      if (parts.length >= 3) {
        items.push({
          name: parts[0],
          size: parts[1],
          path: parts.slice(2).join("|")
        });
      }
    });

    listEl.classList.remove("hidden");
    if (items.length === 0) {
      const empty = document.createElement("div");
      empty.className = "v2-scan-empty";
      empty.textContent = "未在 /sdcard/Download/DX_2 发现 .zip / .dxtheme 文件（目录已自动创建，仅扫描 DX_2 目录，放入后重扫即可）";
      listEl.appendChild(empty);
      return;
    }

    items.forEach(function (item) {
      const row = document.createElement("div");
      row.className = "v2-scan-item";

      const info = document.createElement("div");
      info.className = "v2-scan-info";

      const nameEl = document.createElement("div");
      nameEl.className = "v2-scan-name";
      nameEl.textContent = item.name;
      info.appendChild(nameEl);

      const metaEl = document.createElement("div");
      metaEl.className = "v2-scan-meta";
      metaEl.textContent = formatBytesHuman(item.size) + " · " + item.path;
      info.appendChild(metaEl);

      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = "miuix-btn btn-primary v2-scan-btn";
      btn.textContent = "导入";
      btn.addEventListener("click", function () {
        installV2FromPath(item.path);
      });

      row.appendChild(info);
      row.appendChild(btn);
      listEl.appendChild(row);
    });
  }

  function refreshStatus(silent) {
    return runBridge("status").then(function (out) {
      applyStatus(parseKv(out));
      refreshV2Status(true);
      if (!silent) showToast("状态已刷新");
    }).catch(function (err) {
      $("statusBadge").textContent = "离线";
      $("statusBadge").classList.add("danger");
      if (!silent) showToast(err.message);
    });
  }

  function refreshLogs(silent) {
    const consoleEl = $("logConsole");
    consoleEl.textContent = "正在读取日志...";
    return runBridge("logs " + currentLogSrc + " " + currentLogFilter).then(function (out) {
      const txt = String(out || "").trim();
      consoleEl.textContent = txt || "(暂无日志输出)";
      consoleEl.scrollTop = consoleEl.scrollHeight;
      if (!silent) showToast("日志已刷新");
    }).catch(function (err) {
      consoleEl.textContent = "读取日志失败: " + err.message;
    });
  }

  function utf8ToBase64(str) {
    const bytes = new TextEncoder().encode(String(str || ""));
    let binary = "";
    const step = 0x8000;
    for (let i = 0; i < bytes.length; i += step) {
      const slice = bytes.subarray(i, Math.min(i + step, bytes.length));
      binary += String.fromCharCode.apply(null, slice);
    }
    return btoa(binary);
  }

  function uploadScheduleText(rawText) {
    const clean = String(rawText || "").trim();
    if (!clean) {
      showToast("课表内容为空，请先选择文件或粘贴文本");
      return Promise.resolve();
    }
    if (clean.length > 512000) {
      showToast("课表文件过大（超过 500KB），请检查文件格式");
      return Promise.resolve();
    }
    showToast("正在写入课表并同步至微信...");
    const b64 = utf8ToBase64(clean);
    const chunkSize = 1800;
    const chunks = [];
    for (let i = 0; i < b64.length; i += chunkSize) {
      chunks.push(b64.slice(i, i + chunkSize));
    }
    let chain = runBridge("import-schedule-begin");
    chunks.forEach(function (ch) {
      chain = chain.then(function () {
        return runBridge("import-schedule-chunk " + ch);
      });
    });
    return chain.then(function () {
      return runBridge("import-schedule-commit");
    }).then(function (out) {
      const kv = parseKv(out);
      const users = kv.OK_SCHEDULE_IMPORT || "1";
      showToast("课表已写入（同步 " + users + " 个微信空间），打开微信即可查看", 3600);
      const box = $("schedulePasteBox");
      if (box) box.classList.add("hidden");
      const area = $("schedulePasteArea");
      if (area) area.value = "";
      return refreshStatus(true);
    }).catch(function (err) {
      showToast("导入失败: " + err.message, 3400);
    });
  }

  function setConfigKey(key, checked) {
    const val = checked ? "1" : "0";
    return runBridge("set " + key + " " + val).then(function () {
      showToast("已保存设置，重启微信生效");
      return refreshStatus(true);
    }).catch(function (err) {
      showToast("保存失败: " + err.message);
      return refreshStatus(true);
    });
  }

  function initThemeAndLayout() {
    const savedTheme = localStorage.getItem("dx_theme");
    if (savedTheme === "dark" || (!savedTheme && window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches)) {
      document.documentElement.setAttribute("data-theme", "dark");
    }
    if (localStorage.getItem("dx_rail_right") === "1") {
      document.body.classList.add("rail-right");
    }
    if (localStorage.getItem("dx_rail_collapsed") === "1") {
      document.body.classList.add("rail-collapsed");
    }
    const guideCard = $("onboardingCard");
    if (guideCard) {
      const dismissed = localStorage.getItem(GUIDE_VER_KEY) === CURRENT_GUIDE_VER;
      guideCard.classList.toggle("hidden", dismissed);
    }
  }

  function bindEvents() {
    $("btnTheme").addEventListener("click", function () {
      const isDark = document.documentElement.getAttribute("data-theme") === "dark";
      if (isDark) {
        document.documentElement.removeAttribute("data-theme");
        localStorage.setItem("dx_theme", "light");
      } else {
        document.documentElement.setAttribute("data-theme", "dark");
        localStorage.setItem("dx_theme", "dark");
      }
    });

    $("btnFlipRail").addEventListener("click", function () {
      const right = document.body.classList.toggle("rail-right");
      localStorage.setItem("dx_rail_right", right ? "1" : "0");
    });

    $("btnCollapse").addEventListener("click", function () {
      const collapsed = document.body.classList.toggle("rail-collapsed");
      localStorage.setItem("dx_rail_collapsed", collapsed ? "1" : "0");
    });

    document.querySelectorAll(".rail-tab").forEach(function (btn) {
      btn.addEventListener("click", function () {
        const target = btn.getAttribute("data-tab");
        document.querySelectorAll(".rail-tab").forEach(function (b) {
          b.classList.toggle("active", b === btn);
        });
        document.querySelectorAll(".page-section").forEach(function (sec) {
          sec.classList.toggle("active", sec.id === "tab-" + target);
        });
        if (target === "logs") {
          refreshLogs(true);
        }
      });
    });

    $("swMasterOverview").addEventListener("change", function (e) {
      setConfigKey("INJECT_ENABLED", e.target.checked);
    });

    $("swPrimaryOverview").addEventListener("change", function (e) {
      setConfigKey("INJECT_PRIMARY", e.target.checked);
    });

    $("swDualOverview").addEventListener("change", function (e) {
      setConfigKey("INJECT_DUAL", e.target.checked);
    });

    document.querySelectorAll(".miuix-switch[data-key]").forEach(function (sw) {
      sw.addEventListener("change", function (e) {
        setConfigKey(sw.getAttribute("data-key"), e.target.checked);
      });
    });

    $("btnRestartWechat").addEventListener("click", function () {
      showToast("正在重启微信...");
      runBridge("wechat restart").then(function () {
        showToast("已重启微信");
        setTimeout(function () { refreshStatus(true); }, 1200);
      }).catch(function (err) {
        showToast("重启失败: " + err.message);
      });
    });

    $("btnStopWechat").addEventListener("click", function () {
      runBridge("wechat stop").then(function () {
        showToast("已停止微信");
        setTimeout(function () { refreshStatus(true); }, 500);
      }).catch(function (err) {
        showToast("停止失败: " + err.message);
      });
    });

    $("btnRefresh").addEventListener("click", function () {
      refreshStatus(false);
    });

    if ($("btnGoSwitchesHub")) {
      $("btnGoSwitchesHub").addEventListener("click", function () {
        const swTab = document.querySelector('.rail-tab[data-tab="switches"]');
        if (swTab) swTab.click();
      });
    }

    if ($("swV2Enabled")) {
      $("swV2Enabled").addEventListener("change", function (e) {
        const val = e.target.checked ? "1" : "0";
        runBridge("v2_toggle " + val).then(function () {
          showToast(val === "1" ? "已启用 V2 接管，重启微信后生效" : "已停用 V2 接管，重启微信后恢复默认 DL-UI", 3000);
          return refreshV2Status(true);
        }).catch(function (err) {
          showToast("切换失败: " + err.message);
          return refreshV2Status(true);
        });
      });
    }

    if ($("btnV2Scan")) {
      $("btnV2Scan").addEventListener("click", function () {
        showToast("正在扫描 /sdcard/Download/DX_2...");
        runBridge("v2_scan").then(function (out) {
          renderV2ScanResults(out);
          const kv = parseKv(out);
          showToast("扫描完成，发现 " + (kv.OK_V2_SCAN || "0") + " 个候选压缩包");
        }).catch(function (err) {
          showToast("扫描失败: " + err.message);
        });
      });
    }

    if ($("btnV2InstallPath") && $("v2PathInput")) {
      $("btnV2InstallPath").addEventListener("click", function () {
        installV2FromPath($("v2PathInput").value);
      });
    }

    if ($("btnV2ClearTrip")) {
      $("btnV2ClearTrip").addEventListener("click", function () {
        runBridge("v2_clear_trip").then(function () {
          showToast("已清除 V2 崩溃熔断标记，重启微信将重新挂载", 3000);
          return refreshV2Status(true);
        }).catch(function (err) {
          showToast("清除熔断失败: " + err.message);
        });
      });
    }

    if ($("btnV2Remove")) {
      $("btnV2Remove").addEventListener("click", function () {
        runBridge("v2_remove").then(function () {
          showToast("已移除 V2 包并回滚默认 DL-UI，请重启微信生效", 3200);
          return refreshV2Status(true);
        }).catch(function (err) {
          showToast("回滚失败: " + err.message);
        });
      });
    }

    if ($("btnV2RestartWc")) {
      $("btnV2RestartWc").addEventListener("click", function () {
        showToast("正在重启微信应用 V2 配置...");
        runBridge("restart_wechat").then(function () {
          showToast("微信已重启");
          setTimeout(function () { refreshStatus(true); }, 1400);
        }).catch(function (err) {
          showToast("重启微信失败: " + err.message);
        });
      });
    }

    if ($("btnImportScheduleFile") && $("fileScheduleInput")) {
      $("btnImportScheduleFile").addEventListener("click", function () {
        $("fileScheduleInput").value = "";
        $("fileScheduleInput").click();
      });
      $("fileScheduleInput").addEventListener("change", function (e) {
        const f = e.target.files && e.target.files[0];
        if (!f) return;
        const reader = new FileReader();
        reader.onload = function () {
          uploadScheduleText(reader.result);
        };
        reader.onerror = function () {
          showToast("读取本地课表文件失败");
        };
        reader.readAsText(f, "utf-8");
      });
    }

    if ($("btnToggleSchedulePaste") && $("schedulePasteBox")) {
      $("btnToggleSchedulePaste").addEventListener("click", function () {
        $("schedulePasteBox").classList.toggle("hidden");
      });
    }

    if ($("btnCancelSchedulePaste") && $("schedulePasteBox")) {
      $("btnCancelSchedulePaste").addEventListener("click", function () {
        $("schedulePasteBox").classList.add("hidden");
      });
    }

    if ($("btnSubmitSchedulePaste") && $("schedulePasteArea")) {
      $("btnSubmitSchedulePaste").addEventListener("click", function () {
        uploadScheduleText($("schedulePasteArea").value);
      });
    }

    if ($("btnSyncPickup")) {
      $("btnSyncPickup").addEventListener("click", function () {
        showToast("正在扫描系统短信与通知取件码...");
        runBridge("sync-pickup-sms").then(function (out) {
          const kv = parseKv(out);
          const cnt = kv.OK_PICKUP_SYNC || "0";
          showToast("已同步 " + cnt + " 条取件码至微信个人空间", 3200);
          refreshStatus(true);
        }).catch(function (err) {
          showToast("同步失败: " + err.message);
        });
      });
    }

    if ($("btnCleanupTraces")) {
      $("btnCleanupTraces").addEventListener("click", function () {
        showToast("正在清理 Hook 与临时缓存痕迹...");
        runBridge("cleanup").then(function (out) {
          const kv = parseKv(out);
          showToast("已清理 " + (kv.OK_CLEANUP || "0") + " 项临时痕迹文件", 3000);
        }).catch(function (err) {
          showToast("清理失败: " + err.message);
        });
      });
    }

    if ($("btnDismissGuide")) {
      $("btnDismissGuide").addEventListener("click", function () {
        localStorage.setItem(GUIDE_VER_KEY, CURRENT_GUIDE_VER);
        const card = $("onboardingCard");
        if (card) card.classList.add("hidden");
        showToast("已收起新手引导，可在「关于」页重新打开");
      });
    }

    if ($("btnReplayGuide")) {
      $("btnReplayGuide").addEventListener("click", function () {
        localStorage.removeItem(GUIDE_VER_KEY);
        const card = $("onboardingCard");
        if (card) card.classList.remove("hidden");
        const ovTab = document.querySelector('.rail-tab[data-tab="overview"]');
        if (ovTab) ovTab.click();
        showToast("已重新显示新手 3 步引导");
      });
    }

    if ($("btnGuideScope")) {
      $("btnGuideScope").addEventListener("click", function () {
        const swTab = document.querySelector('.rail-tab[data-tab="switches"]');
        if (swTab) swTab.click();
      });
    }

    if ($("btnGuideSyncPickup")) {
      $("btnGuideSyncPickup").addEventListener("click", function () {
        const swTab = document.querySelector('.rail-tab[data-tab="switches"]');
        if (swTab) swTab.click();
      });
    }

    if ($("btnGuideRestartWc")) {
      $("btnGuideRestartWc").addEventListener("click", function () {
        if ($("btnRestartWechat")) $("btnRestartWechat").click();
      });
    }

    $("btnResetCfg").addEventListener("click", function () {
      runBridge("reset-config").then(function () {
        showToast("已恢复默认配置");
        refreshStatus(true);
      }).catch(function (err) {
        showToast("重置失败: " + err.message);
      });
    });

    document.querySelectorAll(".filter-chip").forEach(function (chip) {
      chip.addEventListener("click", function () {
        document.querySelectorAll(".filter-chip").forEach(function (c) {
          c.classList.toggle("active", c === chip);
        });
        currentLogSrc = chip.getAttribute("data-src") || "all";
        currentLogFilter = chip.getAttribute("data-filter") || "all";
        refreshLogs(true);
      });
    });

    $("btnLogRefresh").addEventListener("click", function () {
      refreshLogs(false);
    });

    $("btnLogExport").addEventListener("click", function () {
      showToast("正在导出日志...");
      runBridge("export-logs").then(function (out) {
        const kv = parseKv(out);
        if (kv.OK_EXPORT) {
          showToast("已导出至 " + kv.OK_EXPORT, 3600);
        } else {
          showToast("导出完成");
        }
      }).catch(function (err) {
        showToast("导出失败: " + err.message, 3200);
      });
    });

    $("btnLogClear").addEventListener("click", function () {
      runBridge("clear-logs").then(function () {
        showToast("日志已清空");
        refreshLogs(true);
      }).catch(function (err) {
        showToast("清空失败: " + err.message);
      });
    });
  }

  initThemeAndLayout();
  bindEvents();
  refreshStatus(true);
})();
