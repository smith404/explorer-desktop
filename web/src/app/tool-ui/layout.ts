// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Widget } from '../core/models';

export const COLUMNS = 12;
export const ROW_HEIGHT = 40;
export const GAP = 8;

export interface Box {
  x: number;
  y: number;
  w: number;
  h: number;
}

const overlaps = (a: Box, b: Box) => a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;
const sameSpace = (a: Widget, b: Widget) => a.parent === b.parent && a.tab === b.tab;

/** Keeps a box inside the columns and at least one cell in size. */
export function clamp(box: Box): Box {
  const w = Math.min(COLUMNS, Math.max(1, Math.round(box.w)));
  return {
    w, h: Math.min(200, Math.max(1, Math.round(box.h))),
    x: Math.min(COLUMNS - w, Math.max(0, Math.round(box.x))), y: Math.min(900, Math.max(0, Math.round(box.y))),
  };
}

export const isContainer = (widget: Widget) => widget.type === 'PANEL' || widget.type === 'TABS';

/** Ids of a widget and everything inside it. */
export function family(widgets: Widget[], id: string): Set<string> {
  const ids = new Set([id]);
  for (let before = 0; before !== ids.size;) {
    before = ids.size;
    widgets.filter((w) => w.parent && ids.has(w.parent)).forEach((w) => ids.add(w.id));
  }
  return ids;
}

/** Rows a container needs for its content, counting one for its title or tabs. */
function neededHeight(widgets: Widget[], container: Widget): number {
  const bottoms = widgets.filter((w) => w.parent === container.id).map((w) => w.y + w.h);
  return Math.max(2, ...bottoms.map((b) => b + 1));
}

/** Moves whatever the given widget covers downwards, and stretches containers to hold their content. */
export function settle(widgets: Widget[], movedId: string): Widget[] {
  const result = widgets.map((w) => ({ ...w }));
  const byId = new Map(result.map((w) => [w.id, w]));
  const push = (moved: Widget) => {
    for (const other of result.filter((w) => w.id !== moved.id && sameSpace(w, moved)).sort((a, b) => a.y - b.y)) {
      if (overlaps(moved, other)) {
        other.y = moved.y + moved.h;
        push(other);
      }
    }
  };
  let current = byId.get(movedId);
  while (current) {
    if (isContainer(current)) {
      current.h = Math.max(current.h, neededHeight(result, current));
    }
    push(current);
    current = current.parent ? byId.get(current.parent) : undefined;
  }
  return result;
}

/** The first free row below everything in a space. */
export function nextRow(widgets: Widget[], parent: string | null, tab: number): number {
  return Math.max(0, ...widgets.filter((w) => w.parent === parent && w.tab === tab).map((w) => w.y + w.h));
}

/** Reading order, which is also the order for keyboards and narrow screens. */
export function inOrder(widgets: Widget[], parent: string | null, tab: number): Widget[] {
  return widgets.filter((w) => w.parent === parent && w.tab === tab).sort((a, b) => a.y - b.y || a.x - b.x);
}

/** What people choose, as opposed to what they get back. */
export const isInput = (widget: Pick<Widget, 'type'>): boolean => ['INPUT', 'RUN', 'RESET'].includes(widget.type);
export const isOutput = (widget: Pick<Widget, 'type'>): boolean => ['GRID', 'CHART', 'FIGURE', 'DOWNLOAD', 'LIMITS'].includes(widget.type);

/** Moves what is below folded sections up. Rows go only if nothing else needs them. */
export function fold(widgets: Widget[], folded: Set<string>): Widget[] {
  if (!folded.size) {
    return widgets;
  }
  const rows = (w: Widget, from = w.y) => Array.from({ length: w.y + w.h - from }, (_, i) => from + i);
  const needed = new Set(widgets.flatMap((w) => (folded.has(w.id) ? [w.y] : rows(w))));
  const hidden = [...new Set(widgets.filter((w) => folded.has(w.id)).flatMap((w) => rows(w, w.y + 1)))].filter((row) => !needed.has(row));
  return widgets.map((w) => ({ ...w, y: w.y - hidden.filter((row) => row < w.y).length, h: folded.has(w.id) ? 1 : w.h }));
}
