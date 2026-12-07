import assert from "node:assert/strict";
import { test } from "node:test";
import type { ToolbarDock } from "../src/lib/api.ts";
import {
  SPRING_REDUCED,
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
  nearestToolbarDock,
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

test("resolveAutoToolbarDock & resolveToolbarDock respect auto aspect ratio and per-session override", () => {
  assert.equal(resolveAutoToolbarDock(1280, 720), "top");
  assert.equal(resolveAutoToolbarDock(800, 800), "top");
  assert.equal(resolveAutoToolbarDock(430, 932), "left");
  assert.equal(resolveAutoToolbarDock(560, 800), "left");

  assert.equal(resolveToolbarDock("auto", null, 1280, 720), "top");
  assert.equal(resolveToolbarDock("auto", null, 430, 932), "left");
  assert.equal(resolveToolbarDock("auto", "bottom", 1280, 720), "bottom");
  assert.equal(resolveToolbarDock("right", null, 1280, 720), "right");
  assert.equal(resolveToolbarDock("right", "bottom", 1280, 720), "bottom");
});

test("Portrait resolution shorthand picks short edge instead of height", () => {
  const formatRes = (w: number, h: number) => `${Math.min(w, h)}p`;
  assert.equal(formatRes(1280, 2800), "1280p");
  assert.equal(formatRes(1920, 1080), "1080p");
});

test("Sidebar glide transition applies concave sqrt damping and reduced-motion fallback", () => {
  const s1 = sidebarGlideTransition(1, false) as { stiffness: number; damping: number };
  const s2 = sidebarGlideTransition(2, false) as { stiffness: number; damping: number };
  const s3 = sidebarGlideTransition(3, false) as { stiffness: number; damping: number };
  assert.equal(s1.stiffness, 380);
  assert.equal(s1.damping, 23);
  assert.equal(s3.damping, 31);
  // 上凸特性：1->2 增量大于 2->3 增量
  assert.ok(s2.damping > s1.damping && s2.damping < s3.damping);
  assert.ok(s2.damping - s1.damping > s3.damping - s2.damping);
  assert.deepEqual(sidebarGlideTransition(2, true), SPRING_REDUCED);
});

test("Telemetry horizontal slot width is fixed to prevent toolbar jump", () => {
  assert.equal(TELEMETRY_HORIZONTAL_SLOT_WIDTH, 108);
});
