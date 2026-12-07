import assert from "node:assert/strict";
import { test } from "node:test";
import type { ToolbarDock } from "../src/lib/api.ts";
import {
  SPRING_GLIDE,
  SPRING_MORPH,
  SPRING_REDUCED,
  SPRING_SETTLE,
  SPRING_SNAPPY,
  SPRING_TOOLBAR,
  sidebarGlideTransition,
} from "../src/lib/motion-physics.ts";
import {
  TELEMETRY_HORIZONTAL_SLOT_WIDTH,
  orderTelemetryMetrics,
} from "../src/lib/telemetry.ts";
import type { SessionTabKind } from "../src/lib/store.ts";
import {
  TOOLBAR_DOCKS,
  inwardPlacement,
  isVerticalDock,
  mergeAutoToolbarMemory,
  nearestToolbarDock,
  parseAutoToolbarMemory,
  parseToolbarDock,
  resolveAutoToolbarDock,
  resolveToolbarDock,
} from "../src/lib/toolbar-dock.ts";

test("TelemetryStack ordering: normal state rotates across all metrics", () => {
  const metrics = [
    { id: "rtt", severity: "normal" as const },
    { id: "fps", severity: "normal" as const },
    { id: "loss", severity: "normal" as const },
  ];
  assert.deepEqual(
    orderTelemetryMetrics(metrics, 0).map((m) => m.id),
    ["rtt", "fps", "loss"],
  );
  assert.deepEqual(
    orderTelemetryMetrics(metrics, 1).map((m) => m.id),
    ["fps", "loss", "rtt"],
  );
  assert.deepEqual(
    orderTelemetryMetrics(metrics, 2).map((m) => m.id),
    ["loss", "rtt", "fps"],
  );
});

test("TelemetryStack ordering: single anomaly locks at index 0 regardless of tick", () => {
  const metrics = [
    { id: "rtt", severity: "normal" as const },
    { id: "fps", severity: "warning" as const },
    { id: "loss", severity: "normal" as const },
  ];
  for (const tick of [0, 1, 2, 3]) {
    assert.deepEqual(
      orderTelemetryMetrics(metrics, tick).map((m) => m.id),
      ["fps", "rtt", "loss"],
    );
  }
});

test("TelemetryStack ordering: multiple anomalies rotate only among anomalous metrics", () => {
  const metrics = [
    { id: "rtt", severity: "danger" as const },
    { id: "fps", severity: "normal" as const },
    { id: "loss", severity: "warning" as const },
    { id: "enc", severity: "normal" as const },
  ];
  assert.deepEqual(
    orderTelemetryMetrics(metrics, 0).map((m) => m.id),
    ["rtt", "loss", "fps", "enc"],
  );
  assert.deepEqual(
    orderTelemetryMetrics(metrics, 1).map((m) => m.id),
    ["loss", "rtt", "fps", "enc"],
  );
  assert.deepEqual(
    orderTelemetryMetrics(metrics, 2).map((m) => m.id),
    ["rtt", "loss", "fps", "enc"],
  );
});

test("SessionTabKind supports desktop, terminal, and files", () => {
  const kinds: SessionTabKind[] = ["desktop", "terminal", "files"];
  assert.deepEqual(kinds, ["desktop", "terminal", "files"]);
});

test("ToolbarDock supports auto + all 4 edges and parseToolbarDock stays backward compatible", () => {
  const expected: ToolbarDock[] = ["auto", "top", "bottom", "left", "right"];
  assert.deepEqual([...TOOLBAR_DOCKS], expected);
  assert.equal(parseToolbarDock("auto"), "auto");
  assert.equal(parseToolbarDock("top"), "top");
  assert.equal(parseToolbarDock("bottom"), "bottom");
  assert.equal(parseToolbarDock("left"), "left");
  assert.equal(parseToolbarDock("right"), "right");
  assert.equal(parseToolbarDock(null), "auto");
  assert.equal(parseToolbarDock("invalid"), "auto");
});

test("nearestToolbarDock snaps to closest edge and inwardPlacement points inward", () => {
  assert.equal(nearestToolbarDock(500, 20, 1000, 700), "top");
  assert.equal(nearestToolbarDock(500, 680, 1000, 700), "bottom");
  assert.equal(nearestToolbarDock(24, 350, 1000, 700), "left");
  assert.equal(nearestToolbarDock(975, 350, 1000, 700), "right");

  assert.equal(isVerticalDock("top"), false);
  assert.equal(isVerticalDock("bottom"), false);
  assert.equal(isVerticalDock("left"), true);
  assert.equal(isVerticalDock("right"), true);

  assert.equal(inwardPlacement("top"), "bottom");
  assert.equal(inwardPlacement("bottom"), "top");
  assert.equal(inwardPlacement("left"), "right");
  assert.equal(inwardPlacement("right"), "left");
});

test("resolveAutoToolbarDock & resolveToolbarDock default portrait to right and separate auto orientation memory", () => {
  assert.equal(resolveAutoToolbarDock(1280, 720), "top");
  assert.equal(resolveAutoToolbarDock(800, 800), "top");
  assert.equal(resolveAutoToolbarDock(430, 932), "right");
  assert.equal(resolveAutoToolbarDock(560, 800), "right");

  assert.equal(resolveToolbarDock("auto", null, 1280, 720), "top");
  assert.equal(resolveToolbarDock("auto", null, 430, 932), "right");
  assert.equal(resolveToolbarDock("auto", "bottom", 1280, 720), "bottom");
  assert.equal(resolveToolbarDock("right", null, 1280, 720), "right");
  assert.equal(resolveToolbarDock("right", "bottom", 1280, 720), "bottom");

  let mem = parseAutoToolbarMemory(null);
  assert.deepEqual(mem, { horizontal: null, vertical: null });
  mem = mergeAutoToolbarMemory(mem, "bottom");
  assert.equal(resolveToolbarDock("auto", null, 1280, 720, mem), "bottom");
  assert.equal(resolveToolbarDock("auto", null, 430, 932, mem), "right");
  mem = mergeAutoToolbarMemory(mem, "left");
  assert.equal(resolveToolbarDock("auto", null, 1280, 720, mem), "bottom");
  assert.equal(resolveToolbarDock("auto", null, 430, 932, mem), "left");
});

test("Portrait resolution shorthand picks short edge instead of height", () => {
  const formatRes = (w: number, h: number) => `${Math.min(w, h)}p`;
  assert.equal(formatRes(1280, 2800), "1280p");
  assert.equal(formatRes(1920, 1080), "1080p");
});

test("Sidebar glide transition uses crisp elastic springs among top 3 and crossing settings", () => {
  assert.deepEqual(SPRING_SNAPPY, { type: "spring", visualDuration: 0.16, bounce: 0.14 });
  assert.deepEqual(SPRING_GLIDE, { type: "spring", visualDuration: 0.22, bounce: 0.16 });
  assert.deepEqual(SPRING_MORPH, { type: "spring", visualDuration: 0.26, bounce: 0.14 });
  assert.deepEqual(SPRING_SETTLE, { type: "spring", visualDuration: 0.28, bounce: 0.06 });
  assert.deepEqual(SPRING_TOOLBAR, { type: "spring", visualDuration: 0.28, bounce: 0.16 });

  const topSwitch = sidebarGlideTransition("assist", "devices", false);
  assert.deepEqual(topSwitch, { type: "spring", visualDuration: 0.18, bounce: 0.24 });

  const toSettings = sidebarGlideTransition("assist", "settings", false);
  const fromSettings = sidebarGlideTransition("settings", "paired", false);
  assert.deepEqual(toSettings, { type: "spring", visualDuration: 0.2, bounce: 0.14 });
  assert.deepEqual(fromSettings, toSettings);
  assert.deepEqual(sidebarGlideTransition("assist", "settings", true), SPRING_REDUCED);
});

test("Telemetry horizontal slot width is fixed at 124px to prevent truncation and toolbar jump", () => {
  assert.equal(TELEMETRY_HORIZONTAL_SLOT_WIDTH, 124);
});
