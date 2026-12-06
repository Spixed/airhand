import assert from "node:assert/strict";
import { test } from "node:test";
import { orderTelemetryMetrics } from "../src/lib/telemetry.ts";
import type { SessionTabKind } from "../src/lib/store.ts";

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
