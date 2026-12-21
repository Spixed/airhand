import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { getCurrentWindow } from "@tauri-apps/api/window";
import { listen } from "@tauri-apps/api/event";
import { App } from "./App";
import { HostPopup } from "./components/HostPopup";
import { store } from "./lib/store";
import "./styles.css";

function isHostPopupWindow(): boolean {
  try {
    if (new URLSearchParams(window.location.search).get("window") === "host-popup") {
      return true;
    }
    return getCurrentWindow().label === "host-popup";
  } catch {
    return false;
  }
}

const isHostPopup = isHostPopupWindow();
if (isHostPopup) {
  document.documentElement.dataset.window = "host-popup";
  document.documentElement.style.background = "transparent";
  document.body.style.background = "transparent";
}

// 托盘重新唤起主窗口时触发一次轻量重绘，避免 WebView2 恢复时偶发卡白屏（#328）
if (!isHostPopup) {
  void listen("console-shown", () => {
    requestAnimationFrame(() => {
      const root = document.getElementById("root");
      if (!root) return;
      root.style.transform = "translateZ(0)";
      requestAnimationFrame(() => {
        root.style.transform = "";
      });
    });
  }).catch(() => {});
}

// 仅开发模式：方便用 DevTools / 自动化脚本查看会话状态（例如测量音画同步）
if (!isHostPopup && import.meta.env.DEV) Object.assign(window, { __airhand: { store } });

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    {isHostPopup ? <HostPopup /> : <App />}
  </StrictMode>,
);
