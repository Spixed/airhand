import type { ToolbarDock, ToolbarEdge } from "./api";

export const TOOLBAR_DOCKS: readonly ToolbarDock[] = ["auto", "top", "bottom", "left", "right"];

export function parseToolbarDock(v: string | null | undefined): ToolbarDock {
  return v === "top" || v === "bottom" || v === "left" || v === "right" ? v : "auto";
}

/**
 * Default dock direction based on session container aspect ratio:
 * - width >= height (landscape) -> "top"
 * - height > width (portrait, e.g. mobile remote) -> "left"
 */
export function resolveAutoToolbarDock(width: number, height: number): ToolbarEdge {
  if (width > 0 && height > width) return "left";
  return "top";
}

/**
 * Resolve effective docked edge for a remote session:
 * 1. Explicit drag inside this session (`sessionManualDock`) wins for the session;
 * 2. Fixed global preference (`top` | `bottom` | `left` | `right`) applies next;
 * 3. `auto` adapts dynamically to container aspect ratio.
 */
export function resolveToolbarDock(
  pref: ToolbarDock,
  sessionManualDock: ToolbarEdge | null,
  width: number,
  height: number,
): ToolbarEdge {
  if (sessionManualDock) return sessionManualDock;
  if (pref !== "auto") return pref;
  return resolveAutoToolbarDock(width, height);
}

/**
 * Given pointer coordinates `(x, y)` inside a container of size `(width, height)`,
 * return the nearest edge (`top` | `bottom` | `left` | `right`).
 */
export function nearestToolbarDock(x: number, y: number, width: number, height: number): ToolbarEdge {
  const safeW = Math.max(1, width);
  const safeH = Math.max(1, height);
  const cx = Math.max(0, Math.min(safeW, x));
  const cy = Math.max(0, Math.min(safeH, y));

  const distances: ReadonlyArray<readonly [ToolbarEdge, number]> = [
    ["top", cy],
    ["bottom", safeH - cy],
    ["left", cx],
    ["right", safeW - cx],
  ];

  let best: ToolbarEdge = "top";
  let bestDist = Infinity;
  for (const [edge, dist] of distances) {
    if (dist < bestDist) {
      bestDist = dist;
      best = edge;
    }
  }
  return best;
}

export function isVerticalDock(dock: ToolbarEdge): boolean {
  return dock === "left" || dock === "right";
}

/** Return the inward direction for tooltips/popovers anchored to a docked edge. */
export function inwardPlacement(dock: ToolbarEdge): "bottom" | "top" | "right" | "left" {
  switch (dock) {
    case "bottom":
      return "top";
    case "left":
      return "right";
    case "right":
      return "left";
    default:
      return "bottom";
  }
}
