(function () {
  var lastRenderedKey = "";
  var collapsed = false;
  var lastSizeKey = "";
  var collapseTimer = 0;
  var collapseTransitionHandler = null;
  var lastUacAvailable = false;
  var IS_WINDOWS = typeof navigator !== "undefined" && /Win/.test(navigator.platform || navigator.userAgent || "");
  var EXPANDED_WIDTH = 344;
  var HOVER_BUFFER_PX = 96;

  // Pending presets keyed by sessionId so users can toggle files/clipboard/UAC before allowing
  var pendingPresets = {};

  function invoke(cmd, args) {
    if (window.__TAURI__ && window.__TAURI__.core && typeof window.__TAURI__.core.invoke === "function") {
      return window.__TAURI__.core.invoke(cmd, args || {});
    }
    if (window.__TAURI_INTERNALS__ && typeof window.__TAURI_INTERNALS__.invoke === "function") {
      return window.__TAURI_INTERNALS__.invoke(cmd, args || {});
    }
    return Promise.reject(new Error("Tauri IPC unavailable"));
  }

  function sendResize(w, h) {
    var width = Math.ceil(w);
    var height = Math.ceil(h);
    if (width <= 0 || height <= 0) return;
    var key = width + "x" + height;
    if (key === lastSizeKey) return;
    lastSizeKey = key;
    invoke("host_popup_resize", { width: width, height: height }).catch(function () {});
  }

  function cancelCollapseWait() {
    if (collapseTimer) {
      clearTimeout(collapseTimer);
      collapseTimer = 0;
    }
    var card = document.getElementById("card");
    if (card && collapseTransitionHandler) {
      card.removeEventListener("transitionend", collapseTransitionHandler);
    }
    collapseTransitionHandler = null;
  }

  function measureExpandedHeight() {
    var drawerInner = document.getElementById("drawerInner");
    if (!drawerInner) return 120;
    // Vertical padding of expanded .card (10 + 10) + border (2) + small overshoot headroom
    return Math.ceil(drawerInner.scrollHeight + 26);
  }

  function measureCollapsedSize() {
    var card = document.getElementById("card");
    var capsule = document.getElementById("capsuleBar");
    var textEl = document.getElementById("capsuleText");
    var actionsEl = document.getElementById("capsuleActions");
    var textW = textEl ? Math.min(180, textEl.scrollWidth) : 120;
    var btnCount = actionsEl ? actionsEl.children.length : 3;
    var actionsW = btnCount * 28 + Math.max(0, btnCount - 1) * 2;
    // .card.collapsed: pad-l(11) + pad-r(7) + border(2) + dot(7) + gap(7) + gap(8) = 42
    var collapsedW = Math.max(210, Math.min(EXPANDED_WIDTH, 42 + textW + actionsW));
    var cardH = card ? Math.ceil(card.getBoundingClientRect().height) : 0;
    var capH = capsule ? Math.ceil(capsule.getBoundingClientRect().height) + 12 : 38;
    var h = Math.max(38, cardH || capH);
    return { w: collapsedW + HOVER_BUFFER_PX, h: h };
  }

  function syncWindowSize() {
    if (!collapsed) {
      requestAnimationFrame(function () {
        if (collapsed) return;
        sendResize(EXPANDED_WIDTH, measureExpandedHeight());
      });
      return;
    }
    if (collapseTimer) return;
    requestAnimationFrame(function () {
      if (!collapsed || collapseTimer) return;
      var s = measureCollapsedSize();
      sendResize(s.w, s.h);
    });
  }

  function formatError(err) {
    if (!err) return "";
    if (typeof err === "string") return err;
    if (typeof err.detail === "string" && err.detail) return err.detail;
    if (typeof err.message === "string" && err.message) return err.message;
    if (typeof err.kind === "string" && err.kind) return err.kind;
    try {
      return JSON.stringify(err);
    } catch (_e) {
      return String(err);
    }
  }

  function showError(msg) {
    var el = document.getElementById("err");
    if (el) el.textContent = formatError(msg);
    if (!collapsed) syncWindowSize();
  }

  function setCollapsed(next) {
    var want = !!next;
    if (collapsed === want) return;
    collapsed = want;
    cancelCollapseWait();
    var card = document.getElementById("card");
    if (!card) return;

    if (!collapsed) {
      // 展开：先撑大透明窗口（.card 钉在右下角，胶囊位置 0 位移），下一帧再播放弹性展开动画
      sendResize(EXPANDED_WIDTH, measureExpandedHeight());
      requestAnimationFrame(function () {
        if (collapsed) return;
        card.classList.remove("collapsed");
        setTimeout(function () {
          if (!collapsed) sendResize(EXPANDED_WIDTH, measureExpandedHeight());
        }, 520);
      });
      return;
    }

    // 收起：先播放向下/向右缩回动画，动画完成后再裁小窗口并保留左侧 96px hover 缓冲
    card.classList.add("collapsed");
    var finished = false;
    var finishCollapse = function () {
      if (finished) return;
      finished = true;
      cancelCollapseWait();
      if (!collapsed) return;
      var s = measureCollapsedSize();
      sendResize(s.w, s.h);
    };
    collapseTransitionHandler = function (e) {
      if (e.target === card && (e.propertyName === "width" || e.propertyName === "border-radius")) {
        finishCollapse();
      }
    };
    card.addEventListener("transitionend", collapseTransitionHandler);
    collapseTimer = setTimeout(finishCollapse, 380);
  }

  function svgEl(pathD, extraAttrs) {
    var ns = "http://www.w3.org/2000/svg";
    var svg = document.createElementNS(ns, "svg");
    svg.setAttribute("width", "14");
    svg.setAttribute("height", "14");
    svg.setAttribute("viewBox", "0 0 24 24");
    svg.setAttribute("fill", "none");
    svg.setAttribute("stroke", "currentColor");
    svg.setAttribute("stroke-width", "1.6");
    svg.setAttribute("stroke-linecap", "round");
    svg.setAttribute("stroke-linejoin", "round");
    svg.setAttribute("aria-hidden", "true");
    if (extraAttrs && extraAttrs.class) svg.setAttribute("class", extraAttrs.class);
    (Array.isArray(pathD) ? pathD : [pathD]).forEach(function (d) {
      var p = document.createElementNS(ns, "path");
      p.setAttribute("d", d);
      svg.appendChild(p);
    });
    return svg;
  }

  function makePillBtn(opts) {
    var btn = document.createElement("button");
    btn.type = "button";
    btn.className = "pill-btn" + (opts.tone ? " " + opts.tone : "");
    btn.setAttribute("aria-label", opts.label);
    btn.title = opts.label;
    btn.appendChild(svgEl(opts.icon, opts.iconClass ? { class: opts.iconClass } : null));
    var lbl = document.createElement("span");
    lbl.className = "pill-label";
    lbl.textContent = opts.label;
    btn.appendChild(lbl);
    btn.addEventListener("mousedown", function (e) { e.stopPropagation(); });
    btn.addEventListener("click", function (e) {
      e.stopPropagation();
      opts.onClick();
    });
    return btn;
  }

  function getPreset(sid, basePerms) {
    if (!pendingPresets[sid]) {
      pendingPresets[sid] = Object.assign(
        { watch: true, control: true, files: false, clipboard: true, terminal: false, privacy: false, adminUac: false },
        basePerms || {}
      );
    }
    return pendingPresets[sid];
  }

  function decideWithPreset(c, decision) {
    var sid = String(c.sessionId);
    var preset = pendingPresets[sid];
    showError("");
    invoke("host_session_decision", { sessionId: sid, decision: decision }).then(function () {
      if (decision !== "reject" && preset) {
        var merged = Object.assign({}, preset, {
          watch: true,
          control: decision === "allowControl",
          adminUac: lastUacAvailable ? !!preset.adminUac : false,
        });
        delete pendingPresets[sid];
        return invoke("host_session_grant_permissions", { sessionId: sid, permissions: merged }).catch(function () {});
      }
      delete pendingPresets[sid];
    }).then(function () {
      return invoke("host_state");
    }).then(render).catch(function (e) {
      showError(e);
    });
  }

  function renderCapsuleActions(list, first) {
    var wrap = document.getElementById("capsuleActions");
    if (!wrap) return;
    wrap.innerHTML = "";
    if (!first) return;

    var sid = String(first.sessionId);
    var p = first.permissions || {};
    var isPending = !!(first.pendingApproval || first.upgradeRequested);

    if (isPending) {
      wrap.appendChild(makePillBtn({
        icon: "M20 6 9 17l-5-5",
        label: "允许控制",
        tone: "emerald",
        onClick: function () { decideWithPreset(first, "allowControl"); }
      }));
      wrap.appendChild(makePillBtn({
        icon: ["M18 6 6 18", "M6 6l12 12"],
        label: "拒绝",
        tone: "danger",
        onClick: function () {
          if (first.pendingApproval) act("host_session_decision", { sessionId: sid, decision: "reject" });
          else act("host_session_downgrade_watch", { sessionId: sid });
        }
      }));
      wrap.appendChild(makePillBtn({
        icon: "m6 9 6 6 6-6",
        label: "展开",
        onClick: function () { setCollapsed(false); }
      }));
    } else {
      var isControl = !!p.control;
      wrap.appendChild(makePillBtn({
        icon: isControl
          ? ["M2 12s3.5-6 10-6 10 6 10 6-3.5 6-10 6-10-6-10-6Z", "M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6Z"]
          : ["M3 3h18v12H3z", "M8 21h8", "M12 15v6"],
        label: isControl ? "切仅观摩" : "恢复控制",
        onClick: function () {
          if (isControl) {
            act("host_session_downgrade_watch", { sessionId: sid });
          } else {
            var next = Object.assign({}, p, { control: true });
            act("host_session_grant_permissions", { sessionId: sid, permissions: next });
          }
        }
      }));
      wrap.appendChild(makePillBtn({
        icon: ["M12 2v10", "M18.4 6.6a9 9 0 1 1-12.77.04"],
        label: "断开",
        tone: "danger",
        onClick: function () { act("host_session_disconnect", { sessionId: sid }); }
      }));
      wrap.appendChild(makePillBtn({
        icon: "m6 9 6 6 6-6",
        label: "展开",
        iconClass: "chevron",
        onClick: function () { setCollapsed(false); }
      }));
    }
  }

  function render(state) {
    var container = document.getElementById("sessions");
    var headerSafety = document.getElementById("headerSafety");
    var dot = document.getElementById("dot");
    var capsuleDot = document.getElementById("capsuleDot");
    var capsuleText = document.getElementById("capsuleText");
    if (!container) return;

    var list = (state && state.controllers) || [];
    var uacAvailable = Boolean(state && state.uacAvailable);
    lastUacAvailable = uacAvailable;
    var renderKey = JSON.stringify({ list: list, presets: pendingPresets, uacAvailable: uacAvailable });
    if (renderKey === lastRenderedKey) return;
    lastRenderedKey = renderKey;

    container.innerHTML = "";
    if (!list.length) {
      if (headerSafety) headerSafety.textContent = "---";
      if (capsuleText) capsuleText.textContent = "Airhand";
      renderCapsuleActions([], null);
      syncWindowSize();
      return;
    }

    var first = list[0];
    if (headerSafety) headerSafety.textContent = first.safety || "---";
    var hasPending = list.some(function (c) { return !!c.pendingApproval || !!c.upgradeRequested; });
    var anyControl = list.some(function (c) { return !!(c.permissions && c.permissions.control); });
    var dotClass = "dot " + (hasPending ? "pending" : anyControl ? "" : "watch");
    if (dot) dot.className = dotClass;
    if (capsuleDot) capsuleDot.className = dotClass;

    var firstName = (first.peer && (first.peer.name || first.peer.ip)) || "Controller";
    if (capsuleText) {
      if (hasPending) {
        capsuleText.textContent = list.length > 1
          ? (firstName + " 等 " + list.length + " 项请求")
          : (firstName + (first.pendingApproval ? " 请求接入" : " 请求控制"));
      } else {
        var modeLabel = anyControl ? "控制中" : "仅观摩";
        capsuleText.textContent = list.length > 1
          ? (firstName + " 等 " + list.length + " 个 · " + modeLabel)
          : (firstName + " · " + modeLabel);
      }
    }

    renderCapsuleActions(list, first);

    list.forEach(function (c, idx) {
      var sid = String(c.sessionId);
      var wrap = document.createElement("div");
      wrap.className = "session";
      wrap.style.setProperty("--row-i", String(idx));
      var p = c.permissions || {};

      var top = document.createElement("div");
      top.className = "row";
      var peer = document.createElement("div");
      peer.className = "peer";
      peer.textContent = (c.peer && (c.peer.name || c.peer.ip)) + " · " + (c.safety || "");
      var badge = document.createElement("span");
      var isControl = !!(p.control);
      var isPending = !!(c.pendingApproval || c.upgradeRequested);
      badge.className = "badge " + (isPending ? "pending" : isControl ? "" : "watch");
      badge.textContent = c.pendingApproval ? "待确认" : c.upgradeRequested ? "请求控制" : isControl ? "控制中" : "仅观摩";
      top.appendChild(peer);
      top.appendChild(badge);
      wrap.appendChild(top);

      if (isPending) {
        var note = document.createElement("div");
        note.className = "notice";
        note.textContent = c.pendingApproval
          ? "新会话等待本机确认接入"
          : "对方请求从“仅观摩”升级为“允许控制”";
        wrap.appendChild(note);

        // 预设附加权限（去重：无键鼠开关，仅文件 / 剪贴板 / UAC）
        var preset = getPreset(sid, p);
        var presetToggles = document.createElement("div");
        presetToggles.className = "toggles" + (IS_WINDOWS ? "" : " no-uac");
        var presetPairs = [
          ["files", "文件"],
          ["clipboard", "剪贴板"]
        ];
        if (IS_WINDOWS) presetPairs.push(["adminUac", "UAC"]);
        presetPairs.forEach(function (pair) {
          var key = pair[0];
          var uacDisabled = key === "adminUac" && !uacAvailable;
          var btn = document.createElement("button");
          btn.type = "button";
          btn.className = "act-btn" + (!uacDisabled && preset[key] ? " on" : "");
          btn.textContent = pair[1];
          if (uacDisabled) {
            btn.disabled = true;
            btn.title = "仅系统服务模式可用";
          } else {
            btn.onclick = function () {
              preset[key] = !preset[key];
              if (key === "adminUac" && preset.adminUac) preset.control = true;
              lastRenderedKey = "";
              render(state);
            };
          }
          presetToggles.appendChild(btn);
        });
        wrap.appendChild(presetToggles);

        var row = document.createElement("div");
        row.className = "actions";
        var bCtrl = document.createElement("button");
        bCtrl.type = "button";
        bCtrl.className = "act-btn cta";
        bCtrl.textContent = "允许控制";
        bCtrl.onclick = function () { decideWithPreset(c, "allowControl"); };
        row.appendChild(bCtrl);

        if (c.pendingApproval) {
          var bWatch = document.createElement("button");
          bWatch.type = "button";
          bWatch.className = "act-btn";
          bWatch.textContent = "允许仅观摩";
          bWatch.onclick = function () { decideWithPreset(c, "allowWatch"); };
          row.appendChild(bWatch);
        }

        var bDeny = document.createElement("button");
        bDeny.type = "button";
        bDeny.className = "act-btn danger";
        bDeny.textContent = "拒绝";
        bDeny.onclick = function () {
          delete pendingPresets[sid];
          if (c.pendingApproval) {
            act("host_session_decision", { sessionId: sid, decision: "reject" });
          } else {
            act("host_session_downgrade_watch", { sessionId: sid });
          }
        };
        row.appendChild(bDeny);
        wrap.appendChild(row);
      } else {
        // 已连接态：移除重复「键鼠」开关，仅保留正交权限：文件 / 剪贴板 / UAC（Windows）
        var toggles = document.createElement("div");
        toggles.className = "toggles" + (IS_WINDOWS ? "" : " no-uac");
        var permPairs = [
          ["files", "文件"],
          ["clipboard", "剪贴板"]
        ];
        if (IS_WINDOWS) permPairs.push(["adminUac", "UAC"]);
        permPairs.forEach(function (pair) {
          var key = pair[0];
          var uacDisabled = key === "adminUac" && !uacAvailable;
          var btn = document.createElement("button");
          btn.type = "button";
          btn.className = "act-btn" + (!uacDisabled && p[key] ? " on" : "");
          btn.textContent = pair[1];
          if (uacDisabled) {
            btn.disabled = true;
            btn.title = "仅系统服务模式可用";
          } else {
            btn.onclick = function () {
              var next = Object.assign({}, p);
              next[key] = !p[key];
              if (!uacAvailable) next.adminUac = false;
              if (key === "adminUac" && next.adminUac) next.control = true;
              act("host_session_grant_permissions", { sessionId: sid, permissions: next });
            };
          }
          toggles.appendChild(btn);
        });
        wrap.appendChild(toggles);

        var actions = document.createElement("div");
        actions.className = "actions";
        var modeBtn = document.createElement("button");
        modeBtn.type = "button";
        modeBtn.className = "act-btn";
        modeBtn.textContent = isControl ? "切仅观摩" : "恢复控制";
        modeBtn.onclick = function () {
          if (isControl) {
            act("host_session_downgrade_watch", { sessionId: sid });
          } else {
            var next = Object.assign({}, p, { control: true });
            act("host_session_grant_permissions", { sessionId: sid, permissions: next });
          }
        };
        actions.appendChild(modeBtn);

        var disc = document.createElement("button");
        disc.type = "button";
        disc.className = "act-btn danger";
        disc.textContent = "断开连接";
        disc.onclick = function () { act("host_session_disconnect", { sessionId: sid }); };
        actions.appendChild(disc);
        wrap.appendChild(actions);
      }
      container.appendChild(wrap);
    });

    syncWindowSize();
  }

  function act(cmd, args) {
    showError("");
    invoke(cmd, args).then(function () {
      return invoke("host_state");
    }).then(render).catch(function (e) {
      showError(e);
    });
  }

  window.__updateHostPopup = function (state) {
    render(state);
  };

  function refresh() {
    invoke("host_state").then(render).catch(function () {});
  }

  document.addEventListener("DOMContentLoaded", function () {
    var header = document.getElementById("dragHeader");
    if (header) {
      header.addEventListener("mousedown", function (e) {
        if (e.button !== 0) return;
        if (e.target && typeof e.target.closest === "function" && e.target.closest("button")) return;
        invoke("plugin:window|start_dragging").catch(function () {});
      });
    }
    var collapseBtn = document.getElementById("collapseBtn");
    if (collapseBtn) {
      collapseBtn.addEventListener("click", function (e) {
        e.stopPropagation();
        setCollapsed(true);
      });
    }
    var capsule = document.getElementById("capsuleBar");
    if (capsule) {
      var dragOrigin = null;
      var dragging = false;
      capsule.addEventListener("mousedown", function (e) {
        if (e.button !== 0) return;
        if (e.target && typeof e.target.closest === "function" && e.target.closest("button")) return;
        dragOrigin = { x: e.clientX, y: e.clientY };
        dragging = false;
      });
      capsule.addEventListener("mousemove", function (e) {
        if (!dragOrigin || dragging || (e.buttons & 1) === 0) return;
        if (Math.abs(e.clientX - dragOrigin.x) >= 4 || Math.abs(e.clientY - dragOrigin.y) >= 4) {
          dragging = true;
          invoke("plugin:window|start_dragging").catch(function () {});
        }
      });
      window.addEventListener("mouseup", function () {
        if (dragOrigin && !dragging) {
          setCollapsed(false);
        }
        dragOrigin = null;
        dragging = false;
      });
    }
    syncWindowSize();
    refresh();
    setInterval(refresh, 1200);
  });
})();
