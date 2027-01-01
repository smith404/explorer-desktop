// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { InputSpec, InputUse, StepSpec, Widget } from '../core/models';
import { reads } from './step-types';

export const BOX = { width: 210, height: 84 };
/** A field of the page, or something on it that shows a result. */
export const SIDE = { width: 210, height: 48 };
const GAP = { across: 80, down: 24 };
const EDGE = 16;
/** Height kept free for a line that passes a column without stopping. */
const PASSING = 12;

export interface Point { x: number; y: number }
export interface Box extends Point { step: StepSpec }
/**
 * @property data true if the later step reads the earlier one's result, false if it only waits for it
 * @property link true if it is a link between steps, which can be removed
 */
export interface Line { from: string; to: string; data: boolean; link: boolean; path: string; middle: Point }
export interface FieldBox extends Point { key: string; input: InputSpec }
export interface ShownBox extends Point { key: string; widget: Widget }
export interface Picture { boxes: Box[]; fields: FieldBox[]; shown: ShownBox[]; lines: Line[]; width: number; height: number }

/** What surrounds the steps: the choices they use, and what shows their results. */
export interface Around { fields: InputSpec[]; uses: InputUse[]; shown: Widget[] }

export const fieldKey = (name: string): string => `field:${name}`;
export const shownKey = (id: string): string => `shown:${id}`;

interface Node { id: string; dependsOn: string[]; height: number; column: number }

/** Something in a column: a step, or a line on its way past. */
interface Slot { key: string; height: number; before: string[]; after: string[] }

/** How many steps must finish, one after another, before each step. Saved drafts can hold loops, so those are cut. */
export function depths(steps: (Pick<StepSpec, 'id' | 'dependsOn'> & { column?: number })[]): Map<string, number> {
  const byId = new Map(steps.map((s) => [s.id, s]));
  const known = new Map<string, number>();
  const find = (step: (typeof steps)[number], waiting: string[]): number => {
    let depth = known.get(step.id);
    if (depth === undefined) {
      const earlier = step.dependsOn.filter((id) => id !== step.id && !waiting.includes(id)).map((id) => byId.get(id)).filter((s) => s !== undefined);
      depth = Math.max((step.column ?? 0) - 1, ...earlier.map((s) => find(s, [...waiting, step.id]))) + 1;
      known.set(step.id, depth);
    }
    return depth;
  };
  steps.forEach((s) => find(s, []));
  return known;
}

/** Puts steps in an order they could run in, otherwise leaving them as they were. */
export function inRunOrder<T extends Pick<StepSpec, 'id' | 'dependsOn'>>(steps: T[]): T[] {
  const depth = depths(steps);
  return [...steps].sort((a, b) => (depth.get(a.id) ?? 0) - (depth.get(b.id) ?? 0));
}

/** True if a step already needs another one, directly or through others. */
export function needs(steps: StepSpec[], step: string, other: string, seen = new Set<string>()): boolean {
  seen.add(step);
  const earlier = steps.find((s) => s.id === step)?.dependsOn ?? [];
  return earlier.includes(other) || earlier.some((id) => !seen.has(id) && needs(steps, id, other, seen));
}

export const curve = (a: Point, b: Point): string => {
  const bend = Math.max(32, Math.abs(b.x - a.x) / 2);
  return `C ${a.x + bend} ${a.y} ${b.x - bend} ${b.y} ${b.x} ${b.y}`;
};

/** Arranges steps in columns from left to right, so every line points forwards and none runs behind a step. */
export function arrange(steps: StepSpec[], around?: Around): Picture {
  const nodes = [...nodesFor(steps, around)];
  const depth = depths(nodes);
  const columns: Slot[][] = [];
  const slots = new Map<string, Slot>();
  const add = (column: number, slot: Slot) => {
    (columns[column] ??= []).push(slot);
    slots.set(slot.key, slot);
  };
  inRunOrder(nodes).forEach((node) => add(depth.get(node.id) ?? 0, { key: node.id, height: node.height, before: [], after: [] }));

  const routes = nodes.flatMap((to) => to.dependsOn.filter((id) => slots.has(id)).map((from) => {
    const keys = [from];
    for (let column = (depth.get(from) ?? 0) + 1; column < (depth.get(to.id) ?? 0); column++) {
      const key = `${from}>${to.id}>${column}`;
      add(column, { key, height: PASSING, before: [], after: [] });
      keys.push(key);
    }
    keys.push(to.id);
    keys.slice(1).forEach((key, i) => {
      slots.get(key)?.before.push(keys[i] ?? '');
      slots.get(keys[i] ?? '')?.after.push(key);
    });
    return { from, to, keys };
  }));

  // A column that nothing is in still takes its place.
  for (let i = 0; i < columns.length; i++) {
    columns[i] ??= [];
  }
  untangle(columns);
  const heights = columns.map((c) => c.reduce((sum, s) => sum + s.height + GAP.down, -GAP.down));
  const tallest = Math.max(0, ...heights);
  const places = new Map<string, Point>();
  columns.forEach((column, i) => {
    let y = EDGE + (tallest - (heights[i] ?? 0)) / 2;
    for (const slot of column) {
      places.set(slot.key, { x: EDGE + i * (BOX.width + GAP.across), y });
      y += slot.height + GAP.down;
    }
  });
  const side = (key: string, right: boolean): Point => {
    const { x, y } = places.get(key) ?? { x: 0, y: 0 };
    return { x: right ? x + BOX.width : x, y: y + (slots.get(key)?.height ?? 0) / 2 };
  };
  const at = (key: string): Point => places.get(key) ?? { x: 0, y: 0 };
  return {
    fields: (around?.fields ?? []).map((input) => ({ key: fieldKey(input.name), input, ...at(fieldKey(input.name)) })),
    shown: (around?.shown ?? []).map((widget) => ({ key: shownKey(widget.id), widget, ...at(shownKey(widget.id)) })),
    boxes: steps.map((step) => ({ step, ...at(step.id) })),
    lines: routes.map(({ from, to, keys }) => {
      const reader = steps.some((s) => s.id === from) ? steps.find((s) => s.id === to.id) : undefined;
      const start = side(from, true);
      const next = side(keys[1] ?? to.id, false);
      const parts = keys.slice(1).map((key, i) => `${i ? `L ${side(keys[i] ?? '', true).x} ${side(keys[i] ?? '', true).y} ` : ''}${curve(side(keys[i] ?? '', true), side(key, false))}`);
      return { from, to: to.id, data: !reader || reads(reader, from), link: !!reader, path: `M ${start.x} ${start.y} ${parts.join(' ')}`, middle: { x: (start.x + next.x) / 2, y: (start.y + next.y) / 2 } };
    }),
    width: EDGE * 2 + Math.max(1, columns.length) * (BOX.width + GAP.across) - GAP.across, height: EDGE * 2 + tallest,
  };
}

/** Reorders each column by the average place of what its slots are linked to, which removes most crossings. */
function untangle(columns: Slot[][]): void {
  const sort = (column: Slot[], beside: Slot[], links: 'before' | 'after') => {
    const rank = new Map(column.map((slot, i) => {
      const linked = slot[links].map((key) => beside.findIndex((s) => s.key === key)).filter((p) => p >= 0);
      const average = linked.reduce((sum, p) => sum + p, 0) / linked.length;
      return [slot.key, linked.length ? average / beside.length : i / column.length];
    }));
    column.sort((a, b) => (rank.get(a.key) ?? 0) - (rank.get(b.key) ?? 0));
  };
  for (let round = 0; round < 3; round++) {
    columns.forEach((column, i) => sort(column, columns[i - 1] ?? [], 'before'));
    [...columns.keys()].reverse().forEach((i) => sort(columns[i] ?? [], columns[i + 1] ?? [], 'after'));
  }
}

/** Fields come first, and what shows results comes after at least one step. */
function nodesFor(steps: StepSpec[], around: Around | undefined): Node[] {
  const used = (step: string) => [...new Set(around?.uses.filter((u) => u.step === step && around.fields.some((f) => f.name === u.name)).map((u) => fieldKey(u.name)))];
  return [
    ...(around?.fields ?? []).map((f) => ({ id: fieldKey(f.name), dependsOn: [], height: SIDE.height, column: 0 })),
    ...steps.map((s) => ({ id: s.id, dependsOn: [...s.dependsOn, ...used(s.id)], height: BOX.height, column: around ? 1 : 0 })),
    ...(around?.shown ?? []).map((w) => ({ id: shownKey(w.id), dependsOn: w.step ? [w.step] : [], height: SIDE.height, column: 2 })),
  ];
}
