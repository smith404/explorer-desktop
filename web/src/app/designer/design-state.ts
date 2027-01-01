// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { computed, Injectable, signal } from '@angular/core';
import { DataSource, Definition, InputSpec, LimitSpec, Retention, StepSpec, StepType, Widget } from '../core/models';
import { inRunOrder } from '../flow/flow-layout';
import { givesRows, kindOf, renameChoice, renameInLayout } from '../flow/step-types';
import { Box, clamp, COLUMNS, family, inOrder, isContainer, isInput, isOutput, nextRow, settle } from '../tool-ui/layout';
import { inputHeight, standardPage, widget } from '../tool-ui/standard-page';
import { freeName, History } from './history';
import { Arrangement, arrangePage, PAGE_TABS } from './arrange-page';
import { newInput, PALETTE, PaletteItem } from './palette';

export interface Space {
  parent: string | null;
  tab: number;
}

/** The design being edited. Every change goes through {@link change}. */
@Injectable()
export class DesignState extends History {
  readonly selectedId = signal<string | null>(null);
  readonly tabs = signal<Record<string, number>>({});

  readonly widgets = computed(() => this.definition()?.page?.widgets ?? []);
  readonly inputs = computed(() => this.definition()?.inputs ?? []);
  readonly selected = computed(() => this.widgets().find((w) => w.id === this.selectedId()));

  /** Starts from the standard page if there is no design yet. */
  open(definition: Definition): void {
    const page = definition.page?.widgets.length ? definition.page : standardPage(definition.inputs, definition.steps.map((s) => s.id), definition.steps.filter((s) => !givesRows(s)).map((s) => s.id));
    const designed = !!definition.page?.widgets.length;
    this.begin({ ...definition, page }, designed);
  }

  change(edit: (draft: Definition & { page: { widgets: Widget[] } }) => void, key: string | null = null): void {
    const current = this.definition();
    if (!current) {
      return;
    }
    const draft = { ...structuredClone(current), page: { widgets: structuredClone(this.widgets()) } };
    edit(draft);
    this.record(draft, key);
  }

  /** Takes over a change that was made to the steps. */
  adopt(definition: Definition, key: string | null): void {
    this.record(definition, key);
  }

  add(item: PaletteItem, space: Space, at?: { x: number; y: number }): void {
    const id = freeName(item.type.toLowerCase(), this.widgets().map((w) => w.id));
    this.change((d) => {
      let input: string | null = null;
      if (item.input) {
        input = freeName(item.input.name, d.inputs.map((i) => i.name));
        const spec = newInput({ ...item.input, name: input });
        if (spec.type === 'TABLE') {
          // A table needs an input that supplies its rows: the selected one, or else the first that can.
          const able = d.inputs.filter((i) => i.multiple && i.type !== 'TABLE');
          const parent = able.find((i) => i.name === this.selected()?.input) ?? able[0];
          spec.parent = parent?.name ?? null;
          spec.label ??= parent?.label ? `${{ notches: 'Notches', weights: 'Weights' }[item.input.name] ?? 'Values'} by ${parent.label.toLowerCase()}` : null;
        }
        d.inputs.push(spec);
      }
      const step = ['CHART', 'GRID', 'FIGURE', 'DOWNLOAD'].includes(item.type) ? (d.steps.findLast((s) => givesRows(s) !== (item.type === 'DOWNLOAD'))?.id ?? null) : null;
      const w = Math.min(COLUMNS, Math.round(item.w / share(d.page.widgets, space.parent)));
      const free = item.type === 'INPUT' ? nextField(d.page.widgets, space, w) : isInput(item) ? { x: 0, y: afterInput(d.page.widgets, space) } : nextOutput(d.page.widgets, space, w);
      const box = clamp({ w, h: item.h, ...(at ? { x: at.x, y: at.y } : free) });
      d.page.widgets.push(widget(id, item.type, box, { ...space, input, step, title: item.title ?? null, options: structuredClone(item.options ?? {}) }));
      d.page.widgets = settle(d.page.widgets, id);
      if (item.also) {
        const name = freeName(item.also.name, d.inputs.map((i) => i.name));
        const beside = box.x + box.w * 2 <= COLUMNS;
        const second = freeName(id, d.page.widgets.map((w) => w.id));
        d.inputs.push(newInput({ ...item.also, name }));
        d.page.widgets.push(widget(second, item.type, { ...box, x: beside ? box.x + box.w : 0, y: beside ? box.y : box.y + box.h }, { ...space, input: name }));
        d.page.widgets = settle(d.page.widgets, second);
      }
    });
    this.selectedId.set(id);
  }

  /** Moves or resizes a widget, possibly into another space. */
  place(id: string, box: Box, space?: Space, key: string | null = null): void {
    if (space?.parent && family(this.widgets(), id).has(space.parent)) {
      return;
    }
    this.change((d) => {
      const moved = d.page.widgets.find((w) => w.id === id);
      if (moved) {
        Object.assign(moved, clamp(box), space);
        d.page.widgets = settle(d.page.widgets, id);
      }
    }, key);
  }

  update(id: string, edit: (widget: Widget) => void, key: string | null = null): void {
    this.change((d) => d.page.widgets.filter((w) => w.id === id).forEach(edit), key);
  }

  updateInput(name: string, edit: (input: InputSpec) => void, key: string | null = null): void {
    this.change((d) => d.inputs.filter((i) => i.name === name).forEach(edit), key);
  }

  /** Puts a field on the page for an input that is not there yet. */
  showInput(name: string): void {
    const input = this.inputs().find((i) => i.name === name);
    if (input) {
      this.insert(widget(freeName(`input_${name}`, this.widgets().map((w) => w.id)), 'INPUT', { x: 0, y: 0, w: input.type === 'TABLE' ? 5 : 3, h: inputHeight(input) }, { input: name }));
    }
  }

  addField(input: InputSpec): void {
    this.insert(widget(freeName(`input_${input.name}`, this.widgets().map((w) => w.id)), 'INPUT', { x: 0, y: 0, w: 3, h: inputHeight(input) }, { input: input.name }), input);
  }

  /** Puts an item for choices after the other fields, and makes room for it. */
  private insert(item: Widget, input?: InputSpec): void {
    this.change((d) => {
      if (input) {
        d.inputs.push(input);
      }
      const near = d.page.widgets.find((w) => w.type === 'INPUT') ?? d.page.widgets.find((w) => w.type === 'RUN');
      const space = { parent: near?.parent ?? null, tab: near?.tab ?? 0 };
      item.w = Math.min(COLUMNS, Math.round(item.w / share(d.page.widgets, space.parent)));
      Object.assign(item, space, nextField(d.page.widgets, space, item.w));
      d.page.widgets.push(item);
      d.page.widgets = settle(d.page.widgets, item.id);
    });
    this.selectedId.set(item.id);
  }

  addRun(): void {
    const item = PALETTE.flatMap((g) => g.items).find((i) => i.type === 'RUN');
    if (item) {
      this.add(item, { parent: null, tab: 0 });
    }
  }

  /** Shows the result of a step below everything else, in a grid unless something else is asked for. */
  showResult(step: string, item = PALETTE.flatMap((g) => g.items).find((i) => i.type === 'GRID')): void {
    if (item) {
      this.selectedId.set(null);
      this.add(item, this.spaceFor(item));
      this.update(this.selectedId() ?? '', (w) => (w.step = step));
    }
  }

  setCode(step: string, code: string, typing = false): void {
    this.updateStep(step, (s) => (s.code = code), typing ? `code ${step}` : null);
  }

  private updateStep(id: string, edit: (step: StepSpec) => void, key: string | null = null): void {
    this.change((d) => d.steps.filter((s) => s.id === id).forEach(edit), key);
  }

  /** Adds an empty query on a data source. Returns its name. */
  addQuery(source: DataSource): string {
    const type: StepType = source.type === 'ANALYSIS_SERVICES' ? 'DAX' : source.type === 'STORAGE' ? 'STORAGE' : 'SQL';
    const id = freeName(kindOf(type).name, (this.definition()?.steps ?? []).map((s) => s.id));
    this.change((d) => d.steps.push({ id, name: null, type, connection: source.name, code: '', format: type === 'STORAGE' ? 'CSV' : null, dependsOn: [] }));
    return id;
  }

  /** Lets a step read the result of another one. */
  link(from: string, to: string): void {
    this.change((d) => {
      d.steps.filter((s) => s.id === to && !s.dependsOn.includes(from)).forEach((s) => s.dependsOn.push(from));
      d.steps = inRunOrder(d.steps);
    });
  }

  /** Renames an input, and everything on the page and in the steps that refers to it. Only Word and Excel templates keep the old name. */
  renameInput(name: string, to: string): void {
    this.change((d) => {
      d.inputs.forEach((i) => {
        i.name = i.name === name ? to : i.name;
        i.parent = i.parent === name ? to : i.parent;
      });
      d.page.widgets.filter((w) => w.input === name).forEach((w) => (w.input = to));
      d.page.widgets.filter((w) => w.options.clickInput === name).forEach((w) => (w.options.clickInput = to));
      for (const step of d.steps) {
        step.code = renameChoice(step, name, to);
        renameInLayout(step.layout, name, to);
      }
    });
  }

  /** Removes a widget, what is inside it, and the inputs that only it used. */
  remove(id: string): void {
    this.change((d) => {
      const gone = family(d.page.widgets, id);
      const inputs = new Set(d.page.widgets.filter((w) => gone.has(w.id)).map((w) => w.input));
      d.page.widgets = d.page.widgets.filter((w) => !gone.has(w.id));
      d.inputs = d.inputs.filter((i) => !inputs.has(i.name));
      d.inputs.filter((i) => i.parent && inputs.has(i.parent)).forEach((i) => (i.parent = null));
      d.page.widgets.filter((w) => w.options.clickInput && inputs.has(w.options.clickInput)).forEach((w) => {
        delete w.options.click;
        delete w.options.clickInput;
      });
    });
    this.selectedId.set(null);
  }

  /** Selects an item, and opens the tabs that it is on. */
  reveal(id: string): void {
    for (let item = this.widgets().find((w) => w.id === id); item?.parent;) {
      const { parent, tab } = item;
      this.tabs.update((t) => ({ ...t, [parent]: tab }));
      item = this.widgets().find((w) => w.id === parent);
    }
    this.selectedId.set(id);
  }

  /** Changes what every run is checked against. */
  setLimits(edit: (limits: LimitSpec[]) => void, key: string | null = null): void {
    this.change((d) => edit((d.limits ??= [])), key);
  }

  /** Decides whether people may hide their runs of this tool from others. */
  allowPrivateRuns(allowed: boolean): void {
    this.change((d) => (d.privateRuns = allowed ? null : false));
  }

  /** Decides how long results are kept, and whether anyone may change them. */
  setRetention(change: Partial<Retention>, key: string | null = null): void {
    this.change((d) => (d.retention = { days: null, locked: false, ...d.retention, ...change }), key);
  }

  arrange(how: Arrangement): void {
    this.change((d) => (d.page.widgets = arrangePage(d.page.widgets, how)));
  }

  /** Moves an item into a section or tab, or out onto the page. */
  moveInto(id: string, space: Space): void {
    this.change((d) => {
      const moved = d.page.widgets.find((w) => w.id === id);
      if (moved && !(space.parent && family(d.page.widgets, id).has(space.parent))) {
        const others = d.page.widgets.filter((w) => w.id !== id);
        moved.w = Math.min(COLUMNS, Math.max(1, Math.round((moved.w * share(others, moved.parent)) / share(others, space.parent))));
        const at = moved.type === 'INPUT' ? nextField(others, space, moved.w) : { x: Math.min(moved.x, COLUMNS - moved.w), y: nextRow(others, space.parent, space.tab) };
        Object.assign(moved, space, at);
        d.page.widgets = settle(d.page.widgets, id);
      }
    });
    this.reveal(id);
  }

  /** Puts a new section around an item. */
  wrap(id: string): void {
    const section = freeName('section', this.widgets().map((w) => w.id));
    this.change((d) => {
      const inner = d.page.widgets.find((w) => w.id === id);
      if (inner) {
        d.page.widgets.push(widget(section, 'PANEL', { x: inner.x, y: inner.y, w: inner.w, h: inner.h + 1 }, { parent: inner.parent, tab: inner.tab, title: 'Section' }));
        Object.assign(inner, { parent: section, tab: 0, x: 0, y: 0, w: COLUMNS });
        d.page.widgets = settle(d.page.widgets, section);
      }
    });
    this.selectedId.set(section);
  }

  /**
   * Changes the tabs of an item. What is on a tab goes with it, and what was on a removed tab goes to the one before.
   *
   * @param order the old position of each tab, or -1 for a new one
   */
  setTabs(id: string, names: string[], order: number[], key: string | null = null): void {
    this.change((d) => {
      d.page.widgets.filter((w) => w.id === id).forEach((w) => (w.options.tabs = names));
      const inside = d.page.widgets.filter((w) => w.parent === id);
      const homeless = inside.filter((w) => !order.includes(w.tab)).map((w) => ({ w, old: w.tab }));
      const kept = inside.filter((w) => order.includes(w.tab));
      kept.forEach((w) => (w.tab = order.indexOf(w.tab)));
      for (const old of new Set(homeless.map((h) => h.old))) {
        const before = Math.max(0, order.indexOf(old - 1));
        const free = nextRow(kept, id, before);
        homeless.filter((h) => h.old === old).forEach(({ w }) => Object.assign(w, { tab: before, y: w.y + free }));
        kept.push(...homeless.filter((h) => h.old === old).map((h) => h.w));
      }
      d.page.widgets = settle(d.page.widgets, id);
    }, key);
    this.tabs.update((t) => ({ ...t, [id]: Math.min(t[id] ?? 0, names.length - 1) }));
  }

  /** Where an item goes when it is added without dragging. Input goes with input and output with output, unless a section is selected. */
  spaceFor(item: Pick<PaletteItem, 'type'>): Space {
    const selected = this.selected();
    const same = isInput(item) ? isInput : isOutput(item) ? isOutput : null;
    if (!same || !selected || isContainer(selected) || same(selected)) {
      const space = this.spaceForNew();
      if (selected || !same) {
        return space;
      }
    }
    const beside = same ? this.widgets().find((w) => same(w)) : undefined;
    const tabs = this.widgets().find((w) => w.id === PAGE_TABS);
    return beside ? { parent: beside.parent, tab: beside.tab } : { parent: tabs?.id ?? null, tab: tabs && isOutput(item) ? 1 : 0 };
  }

  /** Where a new item goes when it is added without dragging: inside the selected container, or beside the selected item. */
  spaceForNew(): Space {
    const selected = this.selected();
    if (selected?.type === 'PANEL') {
      return { parent: selected.id, tab: 0 };
    }
    if (selected?.type === 'TABS') {
      return { parent: selected.id, tab: this.tabs()[selected.id] ?? 0 };
    }
    return { parent: selected?.parent ?? null, tab: selected?.tab ?? 0 };
  }
}

/** How much of the page's width a section or tab has. */
function share(widgets: Widget[], parent: string | null): number {
  const container = widgets.find((w) => w.id === parent);
  return container ? (container.w / COLUMNS) * share(widgets, container.parent) : 1;
}

/** The row below the last field or button for input, so that these stay together. */
function afterInput(widgets: Widget[], space: Space): number {
  const input = inOrder(widgets, space.parent, space.tab).filter(isInput);
  return input.length ? Math.max(...input.map((w) => w.y + w.h)) : nextRow(widgets, space.parent, space.tab);
}

/** Where something else goes: beside the last output if there is room, or else below everything. */
function nextOutput(widgets: Widget[], space: Space, width: number): { x: number; y: number } {
  const y = nextRow(widgets, space.parent, space.tab);
  const last = inOrder(widgets, space.parent, space.tab).at(-1);
  return last && isOutput(last) && last.y + last.h === y && last.x + last.w + width <= COLUMNS ? { x: last.x + last.w, y: last.y } : { x: 0, y };
}

/** Where the next field goes: beside or below the last one, and before the Run button. */
function nextField(widgets: Widget[], space: Space, width: number): { x: number; y: number } {
  const here = inOrder(widgets, space.parent, space.tab);
  const run = here.find((w) => w.type === 'RUN');
  const last = here.findLast((w) => w.type === 'INPUT' && (!run || w.y < run.y));
  if (!last) {
    return { x: 0, y: run?.y ?? nextRow(widgets, space.parent, space.tab) };
  }
  return last.x + last.w + width <= COLUMNS ? { x: last.x + last.w, y: last.y } : { x: 0, y: last.y + last.h };
}
