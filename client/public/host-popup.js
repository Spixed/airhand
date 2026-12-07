(function () {
  var lastRenderedKey = "";
  var lastPopKey = "";
  var collapsed = false;
  var openPillIdx = -1;
  var pillLeaveTimer = 0;

  // ── 按钮原生物理弹簧引擎（stiffness: 600, damping: 42, mass: 0.8，静止即停 rAF） ──
  var BTN_STIFFNESS = 600;
  var BTN_DAMPING = 42;
  var BTN_MASS = 0.8;
  var BASE_PRESS_SCALE = 0.96;
  var BTN_SELECTOR = ".act-btn, .pill-btn, .icon-btn, .perm-btn";
  var activeSprings = new Map();
  var pressedBtn = null;
  var pressOrigin = null;
  var btnRaf = 0;
  var lastSpringMs = 0;

  function prefersReduced() {
    return typeof window !== "undefined" && window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  }

  function stepSpringAxis(val, vel, target, dt) {
    var acc = (-BTN_STIFFNESS * (val - target) - BTN_DAMPING * vel) / BTN_MASS;
    var nextVel = vel + acc * dt;
    var nextVal = val + nextVel * dt;
    return [nextVal, nextVel];
  }

  function tickBtnSprings(now) {
    var dt = lastSpringMs ? Math.min(0.032, Math.max(0.001, (now - lastSpringMs) / 1000)) : 0.016;
    lastSpringMs = now;
    var subSteps = dt > 0.01 ? 2 : 1;
    var stepDt = dt / subSteps;

    activeSprings.forEach(function (st, el) {
      if (!el.isConnected) {
        activeSprings.delete(el);
        return;
      }
      for (var i = 0; i < subSteps; i++) {
        var rx = stepSpringAxis(st.x, st.vx, st.tx, stepDt);
        st.x = rx[0]; st.vx = rx[1];
        var ry = stepSpringAxis(st.y, st.vy, st.ty, stepDt);
        st.y = ry[0]; st.vy = ry[1];
        var rsx = stepSpringAxis(st.sx, st.vsx, st.tsx, stepDt);
        st.sx = rsx[0]; st.vsx = rsx[1];
        var rsy = stepSpringAxis(st.sy, st.vsy, st.tsy, stepDt);
        st.sy = rsy[0]; st.vsy = rsy[1];
      }

      var settled =
        Math.abs(st.x - st.tx) < 0.01 &&
        Math.abs(st.y - st.ty) < 0.01 &&
        Math.abs(st.sx - st.tsx) < 0.0008 &&
        Math.abs(st.sy - st.tsy) < 0.0008 &&
        Math.abs(st.vx) < 0.02 &&
        Math.abs(st.vy) < 0.02 &&
        Math.abs(st.vsx) < 0.005 &&
        Math.abs(st.vsy) < 0.005;

      if (settled) {
        st.x = st.tx; st.y = st.ty; st.sx = st.tsx; st.sy = st.tsy;
        st.vx = 0; st.vy = 0; st.vsx = 0; st.vsy = 0;
        if (st.tx === 0 && st.ty === 0 && st.tsx === 1 && st.tsy === 1) {
          el.style.transform = "";
          activeSprings.delete(el);
        } else {
          el.style.transform = "translate3d(" + st.x.toFixed(2) + "px, " + st.y.toFixed(2) + "px, 0) scale(" + st.sx.toFixed(4) + ", " + st.sy.toFixed(4) + ")";
        }
      } else {
        el.style.transform = "translate3d(" + st.x.toFixed(2) + "px, " + st.y.toFixed(2) + "px, 0) scale(" + st.sx.toFixed(4) + ", " + st.sy.toFixed(4) + ")";
      }
    });

    if (activeSprings.size > 0) {
      btnRaf = requestAnimationFrame(tickBtnSprings);
    } else {
      btnRaf = 0;
      lastSpringMs = 0;
    }
  }

  function ensureBtnSpring(el) {
    var st = activeSprings.get(el);
    if (!st) {
      st = { x: 0, y: 0, sx: 1, sy: 1, vx: 0, vy: 0, vsx: 0, vsy: 0, tx: 0, ty: 0, tsx: 1, tsy: 1 };
      activeSprings.set(el, st);
    }
    if (!btnRaf) {
      lastSpringMs = 0;
      btnRaf = requestAnimationFrame(tickBtnSprings);
    }
    return st;
  }

  function releasePressedBtn() {
    if (!pressedBtn) return;
    var el = pressedBtn;
    pressedBtn = null;
    pressOrigin = null;
    if (prefersReduced()) return;
    var st = ensureBtnSpring(el);
    st.tx = 0;
    st.ty = 0;
    st.tsx = 1;
    st.tsy = 1;
  }

  function kickPermPop(el) {
    if (!el || prefersReduced()) return;
    var st = ensureBtnSpring(el);
    st.sx = 1.045;
    st.sy = 1.045;
    st.tx = 0;
    st.ty = 0;
    st.tsx = 1;
    st.tsy = 1;
  }
  var lastSizeKey = "";
  var lastHitRectKey = "";
  var hitSyncRaf = 0;
  var lastUacAvailable = false;
  var IS_WINDOWS = typeof navigator !== "undefined" && /Win/.test(navigator.platform || navigator.userAgent || "");
  var OUTER_WIDTH = 376;
  var BASE_OUTER_HEIGHT = 440;

  // Pending presets keyed by sessionId so users can toggle files/clipboard/UAC before allowing
  var pendingPresets = {};

  function triggerPop(popKey) {
    lastPopKey = popKey;
    setTimeout(function () {
      if (lastPopKey === popKey) lastPopKey = "";
    }, 420);
  }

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

  function reportHitRect() {
    var card = document.getElementById("card");
    if (!card) return;
    var r = card.getBoundingClientRect();
    var x = Math.floor(r.left);
    var y = Math.floor(r.top);
    var w = Math.ceil(r.width);
    var h = Math.ceil(r.height);
    if (w <= 0 || h <= 0) return;
    var key = x + "," + y + "," + w + "," + h;
    if (key === lastHitRectKey) return;
    lastHitRectKey = key;
    invoke("host_popup_set_hit_rect", { x: x, y: y, width: w, height: h }).catch(function () {});
  }

  function pumpHitRectDuringTransition(ms) {
    var endAt = Date.now() + (ms || 520);
    if (hitSyncRaf) cancelAnimationFrame(hitSyncRaf);
    var step = function () {
      reportHitRect();
      if (Date.now() < endAt) {
        hitSyncRaf = requestAnimationFrame(step);
      } else {
        hitSyncRaf = 0;
      }
    };
    hitSyncRaf = requestAnimationFrame(step);
  }

  function measureExpandedHeight() {
    var drawerInner = document.getElementById("drawerInner");
    if (!drawerInner) return 120;
    // Vertical padding of expanded .card (10 + 10) + border (2) + outer bottom/top margin (16)
    return Math.ceil(drawerInner.scrollHeight + 40);
  }

  function syncWindowSize() {
    if (collapsed) {
      requestAnimationFrame(reportHitRect);
      return;
    }
    requestAnimationFrame(function () {
      if (!collapsed) {
        var neededH = measureExpandedHeight();
        // 固定透明外框（376×440）零闪烁展开/收起；仅在多会话极端超高(>420px)时按需扩容
        if (neededH > BASE_OUTER_HEIGHT) {
          sendResize(OUTER_WIDTH, neededH);
        } else if (lastSizeKey && lastSizeKey !== OUTER_WIDTH + "x" + BASE_OUTER_HEIGHT) {
          sendResize(OUTER_WIDTH, BASE_OUTER_HEIGHT);
        }
      }
      reportHitRect();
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
    var card = document.getElementById("card");
    if (!card) return;
    if (!want) {
      openPillIdx = -1;
      clearTimeout(pillLeaveTimer);
    }
    card.classList.remove("anim-grow", "anim-shrink");
    void card.offsetWidth;
    card.classList.toggle("collapsed", collapsed);
    if (!prefersReduced()) {
      card.classList.add(collapsed ? "anim-shrink" : "anim-grow");
    }
    if (!collapsed) syncWindowSize();
    pumpHitRectDuringTransition(collapsed ? 320 : 440);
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

  function syncCapsuleOpenLabels() {
    var wrap = document.getElementById("capsuleActions");
    if (!wrap) return;
    var btns = wrap.querySelectorAll(".pill-btn");
    for (var i = 0; i < btns.length; i++) {
      btns[i].classList.toggle("label-open", i === openPillIdx);
    }
  }

  function makePillBtn(opts, idx) {
    var btn = document.createElement("button");
    btn.type = "button";
    btn.className = "pill-btn" + (opts.tone ? " " + opts.tone : "") + (idx === openPillIdx ? " label-open" : "");
    btn.setAttribute("data-pill-idx", String(idx));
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
      }, 0));
      wrap.appendChild(makePillBtn({
        icon: ["M18 6 6 18", "M6 6l12 12"],
        label: "拒绝",
        tone: "danger",
        onClick: function () {
          if (first.pendingApproval) act("host_session_decision", { sessionId: sid, decision: "reject" });
          else act("host_session_downgrade_watch", { sessionId: sid });
        }
      }, 1));
      wrap.appendChild(makePillBtn({
        icon: "m18 15-6-6-6 6",
        label: "展开",
        iconClass: "chevron flip",
        onClick: function () { setCollapsed(false); }
      }, 2));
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
      }, 0));
      wrap.appendChild(makePillBtn({
        icon: ["M12 2v10", "M18.4 6.6a9 9 0 1 1-12.77.04"],
        label: "断开",
        tone: "danger",
        onClick: function () { act("host_session_disconnect", { sessionId: sid }); }
      }, 1));
      wrap.appendChild(makePillBtn({
        icon: "m18 15-6-6-6 6",
        label: "展开",
        iconClass: "chevron flip",
        onClick: function () { setCollapsed(false); }
      }, 2));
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
          var popKey = sid + ":preset:" + key;
          var btn = document.createElement("button");
          btn.type = "button";
          btn.className = "act-btn" + (!uacDisabled && preset[key] ? " on" : "");
          if (lastPopKey === popKey) kickPermPop(btn);
          btn.textContent = pair[1];
          if (uacDisabled) {
            btn.disabled = true;
            btn.title = "仅系统服务模式可用";
          } else {
            btn.onclick = function () {
              triggerPop(popKey);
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
          var popKey = sid + ":perm:" + key;
          var btn = document.createElement("button");
          btn.type = "button";
          btn.className = "act-btn" + (!uacDisabled && p[key] ? " on" : "");
          if (lastPopKey === popKey) kickPermPop(btn);
          btn.textContent = pair[1];
          if (uacDisabled) {
            btn.disabled = true;
            btn.title = "仅系统服务模式可用";
          } else {
            btn.onclick = function () {
              triggerPop(popKey);
              kickPermPop(btn);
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
    var capsuleActions = document.getElementById("capsuleActions");
    if (capsuleActions) {
      capsuleActions.addEventListener("pointerover", function (e) {
        var btn = e.target && typeof e.target.closest === "function" ? e.target.closest(".pill-btn") : null;
        if (!btn) return;
        clearTimeout(pillLeaveTimer);
        var idx = Number(btn.getAttribute("data-pill-idx"));
        if (!Number.isNaN(idx) && openPillIdx !== idx) {
          openPillIdx = idx;
          syncCapsuleOpenLabels();
        }
      });
      capsuleActions.addEventListener("pointerout", function (e) {
        var fromBtn = e.target && typeof e.target.closest === "function" ? e.target.closest(".pill-btn") : null;
        if (!fromBtn) return;
        var toBtn = e.relatedTarget && typeof e.relatedTarget.closest === "function" ? e.relatedTarget.closest(".pill-btn") : null;
        if (toBtn === fromBtn) return;
        clearTimeout(pillLeaveTimer);
        pillLeaveTimer = setTimeout(function () {
          openPillIdx = -1;
          syncCapsuleOpenLabels();
        }, 60);
      });
      capsuleActions.addEventListener("focusin", function (e) {
        var btn = e.target && typeof e.target.closest === "function" ? e.target.closest(".pill-btn") : null;
        if (!btn) return;
        clearTimeout(pillLeaveTimer);
        var idx = Number(btn.getAttribute("data-pill-idx"));
        if (!Number.isNaN(idx)) {
          openPillIdx = idx;
          syncCapsuleOpenLabels();
        }
      });
      capsuleActions.addEventListener("focusout", function (e) {
        var nextBtn = e.relatedTarget && typeof e.relatedTarget.closest === "function" ? e.relatedTarget.closest(".pill-btn") : null;
        if (nextBtn) return;
        clearTimeout(pillLeaveTimer);
        pillLeaveTimer = setTimeout(function () {
          openPillIdx = -1;
          syncCapsuleOpenLabels();
        }, 60);
      });
    }

    document.addEventListener("pointerdown", function (e) {
      if (e.button !== 0 || prefersReduced()) return;
      var btn = e.target && typeof e.target.closest === "function" ? e.target.closest(BTN_SELECTOR) : null;
      if (!btn || btn.disabled) return;
      pressedBtn = btn;
      pressOrigin = { x: e.clientX, y: e.clientY };
      var st = ensureBtnSpring(btn);
      st.tx = 0;
      st.ty = 0;
      st.tsx = BASE_PRESS_SCALE;
      st.tsy = BASE_PRESS_SCALE;
    }, true);
    window.addEventListener("pointermove", function (e) {
      if (!pressedBtn || !pressOrigin || prefersReduced()) return;
      var dx = 2 * Math.tanh((e.clientX - pressOrigin.x) / 28);
      var dy = 2 * Math.tanh((e.clientY - pressOrigin.y) / 28);
      var nx = dx / 2;
      var ny = dy / 2;
      var axisDelta = (Math.abs(nx) - Math.abs(ny)) * 0.015;
      var stretchX = 1 + axisDelta;
      var stretchY = 1 / stretchX;
      var st = ensureBtnSpring(pressedBtn);
      st.tx = dx;
      st.ty = dy;
      st.tsx = BASE_PRESS_SCALE * stretchX;
      st.tsy = BASE_PRESS_SCALE * stretchY;
    });
    document.addEventListener("pointerout", function (e) {
      if (!pressedBtn) return;
      if (e.target === pressedBtn && (!e.relatedTarget || !pressedBtn.contains(e.relatedTarget))) {
        releasePressedBtn();
      }
    }, true);
    window.addEventListener("pointerup", releasePressedBtn);
    window.addEventListener("pointercancel", releasePressedBtn);
    window.addEventListener("blur", releasePressedBtn);

    var card = document.getElementById("card");
    if (card) {
      if (typeof ResizeObserver === "function") {
        new ResizeObserver(reportHitRect).observe(card);
      }
      card.addEventListener("transitionend", reportHitRect);
    }
    syncWindowSize();
    reportHitRect();
    refresh();
    setInterval(refresh, 1200);
  });
})();
