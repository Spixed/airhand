(function () {
  var lastRenderedKey = "";
  var collapsed = false;
  var lastSizeKey = "";
  var resizeRaf = 0;
  var IS_WINDOWS = typeof navigator !== "undefined" && /Win/.test(navigator.platform || navigator.userAgent || "");

  function scheduleResize() {
    if (resizeRaf) cancelAnimationFrame(resizeRaf);
    resizeRaf = requestAnimationFrame(function () {
      resizeRaf = 0;
      var card = document.getElementById("card");
      if (!card) return;
      var rect = card.getBoundingClientRect();
      var w = Math.ceil(rect.width);
      var h = Math.ceil(rect.height);
      if (w <= 0 || h <= 0) return;
      var key = w + "x" + h;
      if (key === lastSizeKey) return;
      lastSizeKey = key;
      invoke("host_popup_resize", { width: w, height: h }).catch(function () {});
    });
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
    scheduleResize();
  }

  function setCollapsed(next) {
    collapsed = !!next;
    var card = document.getElementById("card");
    if (card) card.classList.toggle("collapsed", collapsed);
    scheduleResize();
  }

  function render(state) {
    var container = document.getElementById("sessions");
    var headerSafety = document.getElementById("headerSafety");
    var dot = document.getElementById("dot");
    var capsuleDot = document.getElementById("capsuleDot");
    var capsuleText = document.getElementById("capsuleText");
    if (!container) return;

    var list = (state && state.controllers) || [];
    var renderKey = JSON.stringify(list);
    if (renderKey === lastRenderedKey) return;
    lastRenderedKey = renderKey;

    container.innerHTML = "";
    if (!list.length) {
      if (headerSafety) headerSafety.textContent = "---";
      if (capsuleText) capsuleText.textContent = "Airhand";
      scheduleResize();
      return;
    }

    var first = list[0];
    if (headerSafety) headerSafety.textContent = first.safety || "---";
    var hasPending = list.some(function (c) { return !!c.pendingApproval || !!c.upgradeRequested; });
    var anyControl = list.some(function (c) { return !!(c.permissions && c.permissions.control); });
    var dotClass = "dot " + (hasPending ? "pending" : anyControl ? "" : "watch");
    if (dot) dot.className = dotClass;
    if (capsuleDot) capsuleDot.className = dotClass;
    if (capsuleText) {
      var modeLabel = hasPending ? "待确认" : anyControl ? "控制中" : "仅观摩";
      capsuleText.textContent = list.length > 1
        ? ("Airhand · " + list.length + " 个会话")
        : ("Airhand · " + modeLabel);
    }

    list.forEach(function (c) {
      var sid = String(c.sessionId);
      var wrap = document.createElement("div");
      wrap.className = "session";
      var p = c.permissions || {};

      var top = document.createElement("div");
      top.className = "row";
      var peer = document.createElement("div");
      peer.className = "peer";
      peer.textContent = (c.peer && c.peer.name ? c.peer.name : c.peer && c.peer.ip) + " · " + (c.safety || "");
      var badge = document.createElement("span");
      var isControl = !!(p.control);
      badge.className = "badge " + (isControl ? "" : "watch");
      badge.textContent = c.pendingApproval ? "待确认" : isControl ? "控制中" : "仅观摩";
      top.appendChild(peer);
      top.appendChild(badge);
      wrap.appendChild(top);

      if (c.pendingApproval || c.upgradeRequested) {
        var note = document.createElement("div");
        note.className = "notice";
        note.textContent = c.pendingApproval
          ? "新会话等待本机确认接入"
          : "对方请求从“仅观摩”升级为“允许控制”";
        wrap.appendChild(note);

        var row = document.createElement("div");
        row.className = "actions";
        if (c.pendingApproval) {
          var bWatch = document.createElement("button");
          bWatch.type = "button";
          bWatch.textContent = "允许仅观摩";
          bWatch.onclick = function () { act("host_session_decision", { sessionId: sid, decision: "allowWatch" }); };
          row.appendChild(bWatch);
        }
        var bCtrl = document.createElement("button");
        bCtrl.type = "button";
        bCtrl.className = "on";
        bCtrl.textContent = "允许控制";
        bCtrl.onclick = function () { act("host_session_decision", { sessionId: sid, decision: "allowControl" }); };
        row.appendChild(bCtrl);

        var bDeny = document.createElement("button");
        bDeny.type = "button";
        bDeny.className = "danger";
        bDeny.textContent = "拒绝";
        bDeny.onclick = function () {
          if (c.pendingApproval) {
            act("host_session_decision", { sessionId: sid, decision: "reject" });
          } else {
            act("host_session_downgrade_watch", { sessionId: sid });
          }
        };
        row.appendChild(bDeny);
        wrap.appendChild(row);
      } else {
        var toggles = document.createElement("div");
        toggles.className = "toggles" + (IS_WINDOWS ? "" : " no-uac");
        var permPairs = [
          ["control", "键鼠"],
          ["files", "文件"],
          ["clipboard", "剪贴板"]
        ];
        if (IS_WINDOWS) permPairs.push(["adminUac", "UAC"]);
        permPairs.forEach(function (pair) {
          var key = pair[0];
          var btn = document.createElement("button");
          btn.type = "button";
          btn.className = p[key] ? "on" : "";
          btn.textContent = pair[1];
          btn.onclick = function () {
            var next = Object.assign({}, p);
            next[key] = !p[key];
            if (key === "adminUac" && next.adminUac) next.control = true;
            act("host_session_grant_permissions", { sessionId: sid, permissions: next });
          };
          toggles.appendChild(btn);
        });
        wrap.appendChild(toggles);

        var actions = document.createElement("div");
        actions.className = "actions";
        if (p.control) {
          var down = document.createElement("button");
          down.type = "button";
          down.className = "warn";
          down.textContent = "降级观摩";
          down.onclick = function () { act("host_session_downgrade_watch", { sessionId: sid }); };
          actions.appendChild(down);
        }
        var disc = document.createElement("button");
        disc.type = "button";
        disc.className = "danger";
        disc.textContent = "断开连接";
        disc.onclick = function () { act("host_session_disconnect", { sessionId: sid }); };
        actions.appendChild(disc);
        wrap.appendChild(actions);
      }
      container.appendChild(wrap);
    });
    scheduleResize();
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
    var expandBtn = document.getElementById("expandBtn");
    if (expandBtn) {
      expandBtn.addEventListener("click", function (e) {
        e.stopPropagation();
        setCollapsed(false);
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
    var card = document.getElementById("card");
    if (card && typeof ResizeObserver === "function") {
      new ResizeObserver(scheduleResize).observe(card);
    }
    scheduleResize();
    refresh();
    setInterval(refresh, 1200);
  });
})();
