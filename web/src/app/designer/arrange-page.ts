// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Widget } from '../core/models';
import { COLUMNS, isContainer, isInput, isOutput, settle } from '../tool-ui/layout';
import { widget } from '../tool-ui/standard-page';

export type Arrangement = 'above' | 'beside' | 'tabs';
export const ARRANGEMENTS: { id: Arrangement; name: string; hint: string }[] = [
  { id: 'above', name: 'Input above output', hint: 'Best for a few inputs' },
  { id: 'beside', name: 'Input beside output', hint: 'Inputs stay in view on the left' },
  { id: 'tabs', name: 'Input and output on tabs', hint: 'Best for many inputs' },
];

/** Containers made here. They are taken apart again when the page is arranged in another way. */
export const INPUT_SECTION = 'input_section';
export const OUTPUT_SECTION = 'output_section';
export const PAGE_TABS = 'page_tabs';
const MADE = new Set([INPUT_SECTION, OUTPUT_SECTION, PAGE_TABS]);
const SIDE = 3;

/** Puts everything that people choose together, and everything that they get back. What is inside other sections stays there. */
export function arrangePage(widgets: Widget[], how: Arrangement): Widget[] {
  const freed = takeApart(widgets);
  const top = freed.filter((w) => !w.parent);
  const inside = freed.filter((w) => w.parent);
  const holds = (w: Widget, test: (w: Widget) => boolean): boolean => test(w) || (isContainer(w) && freed.some((c) => c.parent === w.id && holds(c, test)));
  const output = top.filter((w) => holds(w, isOutput));
  const input = top.filter((w) => !output.includes(w) && holds(w, isInput));
  const firstInput = Math.min(...input.map((w) => w.y));
  // A title above everything stays there. Other text goes with the output.
  const title = top.filter((w) => !output.includes(w) && !input.includes(w) && w.y < firstInput);
  const rest = top.filter((w) => !input.includes(w) && !title.includes(w));
  const start = stack(title, 0);
  const buttons = input.filter((w) => !holds(w, (i) => i.type === 'INPUT'));
  const fields = input.filter((w) => !buttons.includes(w));
  if (how === 'beside') {
    const chosen = lines(fields.map((w) => ({ ...w, w: COLUMNS })), 0, INPUT_SECTION);
    const last = lines(buttons.map((w) => ({ ...w, w: COLUMNS })), chosen.end, INPUT_SECTION);
    const results = stack(rest.map((w) => ({ ...w, x: SIDE + Math.round((w.x * (COLUMNS - SIDE)) / COLUMNS), w: Math.max(2, Math.floor((w.w * (COLUMNS - SIDE)) / COLUMNS)) })), start.end);
    const section = widget(INPUT_SECTION, 'PANEL', { x: 0, y: start.end, w: SIDE, h: Math.max(2, last.end + 1) }, { title: 'Your choices' });
    return [...start.widgets, section, ...chosen.widgets, ...last.widgets, ...results.widgets, ...inside];
  }
  if (how === 'tabs') {
    const run = lines(buttons, start.end);
    const chosen = lines(fields, 0, PAGE_TABS);
    const results = stack(rest.map((w) => ({ ...w, parent: PAGE_TABS, tab: 1 })), 0);
    const tabs = widget(PAGE_TABS, 'TABS', { x: 0, y: run.end, w: COLUMNS, h: Math.max(4, chosen.end + 1, results.end + 1) }, { options: { tabs: ['Your choices', 'Results'] } });
    return [...start.widgets, ...run.widgets, tabs, ...chosen.widgets, ...results.widgets, ...inside];
  }
  const chosen = lines(fields, start.end);
  const run = lines(buttons, chosen.end);
  return [...start.widgets, ...chosen.widgets, ...run.widgets, ...stack(rest, run.end).widgets, ...inside];
}

/** Undoes an earlier arrangement, so that each item has its usual width again. */
function takeApart(widgets: Widget[]): Widget[] {
  const beside = widgets.some((w) => w.id === INPUT_SECTION && !w.parent);
  const top = (w: Widget) => widgets.find((c) => c.id === w.parent)?.y ?? 0;
  return widgets.filter((w) => !MADE.has(w.id)).map((w) => {
    if (w.parent === INPUT_SECTION) {
      return { ...w, parent: null, tab: 0, y: w.y + top(w), w: usualWidth(w) };
    }
    if (w.parent && MADE.has(w.parent)) {
      return { ...w, parent: null, tab: 0, y: w.y + top(w) + w.tab * 100 };
    }
    return beside && !w.parent && w.x >= SIDE ? { ...w, x: Math.round(((w.x - SIDE) * COLUMNS) / (COLUMNS - SIDE)), w: Math.min(COLUMNS, Math.ceil((w.w * COLUMNS) / (COLUMNS - SIDE))) } : w;
  });
}

function usualWidth(w: Widget): number {
  return w.type === 'INPUT' ? (w.h >= 6 ? 5 : SIDE) : w.type === 'RESET' ? 2 : w.w;
}

interface Placed {
  widgets: Widget[];
  /** The first free row. */
  end: number;
}

const byPlace = (a: Widget, b: Widget) => a.y - b.y || a.x - b.x;
const bottom = (widgets: Widget[], from: number): number => Math.max(from, ...widgets.map((w) => w.y + w.h));

/** Fills lines from left to right. */
function lines(widgets: Widget[], from: number, parent: string | null = null): Placed {
  let [x, y, height] = [0, from, 0];
  const placed = [...widgets].sort(byPlace).map((w) => {
    if (x + w.w > COLUMNS) {
      [x, y, height] = [0, y + height, 0];
    }
    const at = { ...w, parent, tab: 0, x, y };
    x += w.w;
    height = Math.max(height, w.h);
    return at;
  });
  return { widgets: placed, end: bottom(placed, from) };
}

/** Keeps the layout of items, starting at a row and without empty rows above it. */
function stack(widgets: Widget[], from: number): Placed {
  const first = Math.min(...widgets.map((w) => w.y));
  let placed = widgets.map((w) => ({ ...w, x: Math.min(w.x, COLUMNS - w.w), y: w.y - first + from }));
  for (const { id } of [...placed].sort(byPlace)) {
    placed = settle(placed, id);
  }
  return { widgets: placed, end: bottom(placed, from) };
}
