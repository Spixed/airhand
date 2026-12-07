export type TelemetrySeverity = "normal" | "warning" | "danger";

export const TELEMETRY_HORIZONTAL_SLOT_WIDTH = 124;

export interface TelemetryMetricLike {
  id: string;
  severity?: TelemetrySeverity;
}

/**
 * Pure ordering helper for TelemetryStack:
 * - Normal state: rotates across all metrics.
 * - Single anomaly: locks that anomalous metric at index 0 (top of stack).
 * - Multi anomaly (2+): rotates strictly among anomalous metrics; normal metrics sit beneath.
 */
export function orderTelemetryMetrics<T extends TelemetryMetricLike>(
  metrics: readonly T[],
  tick: number,
): readonly T[] {
  if (metrics.length <= 1) return metrics;
  const anomalies = metrics.filter((m) => m.severity === "warning" || m.severity === "danger");
  const normals = metrics.filter((m) => m.severity !== "warning" && m.severity !== "danger");

  if (anomalies.length === 1) {
    return [anomalies[0], ...normals];
  }
  if (anomalies.length >= 2) {
    const start = ((tick % anomalies.length) + anomalies.length) % anomalies.length;
    const rotatedAnomalies = [...anomalies.slice(start), ...anomalies.slice(0, start)];
    return [...rotatedAnomalies, ...normals];
  }

  const start = ((tick % metrics.length) + metrics.length) % metrics.length;
  return [...metrics.slice(start), ...metrics.slice(0, start)];
}
