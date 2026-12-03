(function () {
  function invoke(cmd, args) {
    if (window.__TAURI_INTERNALS__ && typeof window.__TAURI_INTERNALS__.invoke === "function") {
      return window.__TAURI_INTERNALS__.invoke(cmd, args || {});
    }
    return Promise.reject(new Error("Tauri IPC unavailable"));
  }

  function showError(msg) {
    var el = document.getElementById("err");
    if (el) el.textContent = msg ? String(msg) : "";
  }

  function render(state) {
    var container = document.getElementById("sessions");
    var headerSafety = document.getElementById("headerSafety");
    var dot = document.getElementById("dot");
    if (!container) return;
    var list = (state && state.controllers) || [];
    container.innerHTML = "";
    if (!list.length) {
      if (headerSafety) headerSafety.textContent = "---";
      return;
    }
    var first = list[0];
    if (headerSafety) headerSafety.textContent = first.safety || "---";
    if (dot) {
      dot.className = "dot " + (first.pendingApproval ? "pending" : first.permissions && first.permissions.control ? "" : "watch");
    }

    list.forEach(function (c) {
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
          bWatch.textContent = "允许仅观摩";
          bWatch.onclick = function () { act("host_session_decision", { sessionId: c.sessionId, decision: "allowWatch" }); };
          row.appendChild(bWatch);
        }
        var bCtrl = document.createElement("button");
        bCtrl.className = "on";
        bCtrl.textContent = "允许控制";
        bCtrl.onclick = function () { act("host_session_decision", { sessionId: c.sessionId, decision: "allowControl" }); };
        row.appendChild(bCtrl);

        var bDeny = document.createElement("button");
        bDeny.className = "danger";
        bDeny.textContent = "拒绝";
        bDeny.onclick = function () {
          if (c.pendingApproval) {
            act("host_session_decision", { sessionId: c.sessionId, decision: "reject" });
          } else {
            act("host_session_downgrade_watch", { sessionId: c.sessionId });
          }
        };
        row.appendChild(bDeny);
        wrap.appendChild(row);
      } else {
        var toggles = document.createElement("div");
        toggles.className = "toggles";
        [
          ["control", "键鼠"],
          ["files", "文件"],
          ["clipboard", "剪贴板"],
          ["adminUac", "UAC"]
        ].forEach(function (pair) {
          var key = pair[0];
          var btn = document.createElement("button");
          btn.className = p[key] ? "on" : "";
          btn.textContent = pair[1];
          btn.onclick = function () {
            var next = Object.assign({}, p);
            next[key] = !p[key];
            if (key === "adminUac" && next.adminUac) next.control = true;
            act("host_session_grant_permissions", { sessionId: c.sessionId, permissions: next });
          };
          toggles.appendChild(btn);
        });
        wrap.appendChild(toggles);

        var actions = document.createElement("div");
        actions.className = "actions";
        if (p.control) {
          var down = document.createElement("button");
          down.className = "warn";
          down.textContent = "降级观摩";
          down.onclick = function () { act("host_session_downgrade_watch", { sessionId: c.sessionId }); };
          actions.appendChild(down);
        }
        var disc = document.createElement("button");
        disc.className = "danger";
        disc.textContent = "断开连接";
        disc.onclick = function () { act("host_session_disconnect", { sessionId: c.sessionId }); };
        actions.appendChild(disc);
        wrap.appendChild(actions);
      }
      container.appendChild(wrap);
    });
  }

  function act(cmd, args) {
    showError("");
    invoke(cmd, args).then(function () {
      return invoke("host_state");
    }).then(render).catch(function (e) {
      showError(e && e.detail ? e.detail : e);
    });
  }

  window.__updateHostPopup = function (state) {
    render(state);
  };

  function refresh() {
    invoke("host_state").then(render).catch(function () {});
  }

  document.addEventListener("DOMContentLoaded", function () {
    refresh();
    setInterval(refresh, 1200);
  });
})();
