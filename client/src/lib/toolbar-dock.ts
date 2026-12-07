import type { ToolbarDock } from "./api";

export const TOOLBAR_DOCKS: readonly ToolbarDock[] = ["top", "bottom", "left", "right"];

export function parseToolbarDock(v: string | null | undefined): ToolbarDock {
  return v === "bottom" || v === "left" || v === "right" ? v : "top";
}

/**
 * Default dock direction based on session container aspect ratio:
 * - width >= height (landscape) -> "top"
 * - height > width (portrait, e.g. mobile remote) -> "left"
 */
export function resolveAutoToolbarDock(width: number, height: number): ToolbarDock {
  if (width > 0 && height > width) return "left";
  return "top";
}

/**
 * Given pointer coordinates `(x, y)` inside a container of size `(width, height)`,
 * return the nearest edge (`top` | `bottom` | `left` | `right`).
 */
export function nearestToolbarDock(x: number, y: number, width: number, height: number): ToolbarDock {
  const safeW = Math.max(1, width);
  const safeH = Math.max(1, height);
  const cx = Math.max(0, Math.min(safeW, x));
  const cy = Math.max(0, Math.min(safeH, y));

  const distances: ReadonlyArray<readonly [ToolbarDock, number]> = [
    ["top", cy],
    ["bottom", safeH - cy],
    ["left", cx],
    ["right", safeW - cx],
  ];

  let best: ToolbarDock = "top";
  let bestDist = Infinity;
  for (const [edge, dist] of distances) {
    if (dist < bestDist) {
      bestDist = dist;
      best = edge;
    }
  }
  return best;
}

export function isVerticalDock(dock: ToolbarDock): boolean {
  return dock === "left" || dock === "right";
}

/** Return the inward direction for tooltips/popovers anchored to a docked edge. */
export function inwardPlacement(dock: ToolbarDock): "bottom" | "top" | "right" | "left" {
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
