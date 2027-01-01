// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { computed, DestroyRef, effect, inject, Injectable, signal, untracked } from '@angular/core';
import { Api, errorText } from '../core/api';
import { Choices, Environment, Filter, InputSpec, InputValue, InputValues, ListItem, Pick, RunDetail, TableRow, Widget } from '../core/models';
import { Notices } from '../core/notices';
import { isPassing, nextLook, TRYING_AGAIN } from '../core/pace';
import { byText } from '../core/text';

const POLL_MS = 2000;
const ENDED = ['SUCCEEDED', 'FAILED', 'CANCELLED'];

export interface ToolSource {
  toolId: string;
  /** Null runs the live version. */
  version: number | null;
  environment: Environment;
  inputs: InputSpec[];
  /** True when showing a run of a version that has since been replaced. */
  closed?: boolean;
  /** True for someone who may see results but not run anything. */
  resultsOnly?: boolean;
  /** False if nobody may hide a run from others. */
  privateRuns?: boolean;
  /** True if nobody can change results, so each run reads its data again. */
  lockedResults?: boolean;
  /** Done before each run, such as saving. The run does not start if this returns false. */
  prepare?: () => Promise<boolean>;
}

/** A filter, and the widget that was clicked to make it. */
export interface Selection extends Filter {
  from: string;
}

/** What a user has entered and which run they are looking at. Every widget on a page shares one of these. */
@Injectable()
export class ToolState {
  private readonly api = inject(Api);
  private readonly notices = inject(Notices);
  readonly source = signal<ToolSource | undefined>(undefined);
  private readonly entered = signal<InputValues>({});
  private readonly lists = signal<Record<string, Choices>>({});
  readonly run = signal<RunDetail | undefined>(undefined);
  /** What was clicked in charts and grids. It limits the other results on the page. */
  readonly selections = signal<Selection[]>([]);
  readonly starting = signal(false);
  readonly error = signal('');
  /** Said while the server does not answer. What is on screen stays. */
  readonly trouble = signal('');
  /** The run that the page keeps up with, since when, and how often in a row that did not work. */
  private following = { id: '', since: 0, faults: 0 };
  /** True while a run has started, but the server has not said anything about it yet. */
  private readonly unknown = signal(false);
  private closed = false;
  private readonly timers = new Map<string, ReturnType<typeof setTimeout>>();

  readonly inputs = computed(() => this.source()?.inputs ?? []);
  readonly running = computed(() => this.starting() || this.unknown() || (!!this.run() && !ENDED.includes(this.run()?.run.status ?? '')));
  /** Entered values, with starting values and table rows filled in. */
  readonly values = computed(() => this.fillIn((input, values) => this.chosen(input, values)));

  /** Choices to try a tool with: only what must be filled in, or something in every field. */
  trial(everything: boolean): InputValues {
    return this.fillIn((input, values) => {
      if (!everything && !input.required) {
        return input.multiple ? [] : '';
      }
      const starting = this.startValue(input, values);
      const some = input.list ? this.choices(input, values).map((i) => i.value) : [example(input)];
      return input.multiple ? (everything || !starting.length ? some.slice(0, everything ? 3 : 1) : starting) : ((everything && input.type === 'BOOLEAN' ? 'true' : starting) || (some[0] ?? ''));
    });
  }

  private fillIn(pick: (input: InputSpec, values: InputValues) => InputValue): InputValues {
    const values: InputValues = {};
    const fill = (input: InputSpec, waiting: string[]) => {
      // An input is narrowed by its parent, so the parent comes first. A loop is reported when the tool is saved.
      const parent = this.inputs().find((i) => i.name === input.parent);
      if (parent && !(parent.name in values) && !waiting.includes(parent.name)) {
        fill(parent, [...waiting, input.name]);
      }
      values[input.name] = pick(input, values);
    };
    this.inputs().filter((i) => i.type !== 'TABLE').forEach((i) => fill(i, []));
    for (const input of this.inputs().filter((i) => i.type === 'TABLE')) {
      values[input.name] = rowsFor(input, values[input.parent ?? ''], this.entered()[input.name]);
    }
    return values;
  }

  /** False until every list has arrived, so there is nothing to choose from yet. */
  readonly ready = computed(() => this.inputs().every((i) => !i.list || (this.lists()[i.list] && !this.lists()[i.list]?.loading)));

  /** Number fields that hold something that is not a number, such as only a minus sign. */
  readonly unfinished = signal<ReadonlySet<string>>(new Set());
  /** What stops a run: fields that must be filled in, and numbers that are not complete. */
  readonly missing = computed(() =>
    this.inputs().filter((i) => this.unfinished().has(i.name) || (i.required && i.type !== 'TABLE' && !this.values()[i.name]?.length)).map((i) => i.label || i.name));

  /** Uses recent stored results for steps that have not changed, instead of running them again. */
  readonly reuse = signal(false);
  /** Hides this person's runs from others: the one on show, if that is allowed, and those they start from now on. */
  readonly privateRun = signal(false);
  /** When the oldest reused data on screen was read. */
  readonly reusedFrom = computed(() => (this.run()?.steps ?? []).map((s) => s.reusedFrom).filter((t): t is string => !!t).sort(byText)[0]);

  /** True when the results on screen came from different choices. */
  readonly outdated = computed(() => {
    const run = this.run()?.run;
    if (!run || this.running()) {
      return false;
    }
    const used = fromRun(this.inputs(), JSON.parse(run.inputs) as Record<string, unknown>);
    return this.inputs().some((i) => comparable(used[i.name]) !== comparable(this.values()[i.name]));
  });

  constructor() {
    effect(() => {
      const source = this.source();
      const names = new Set((source?.inputs ?? []).map((i) => i.list).filter((n): n is string => !!n));
      if (source) {
        untracked(() => names.forEach((name) => void this.loadChoices(name, source.environment)));
      }
    });
    inject(DestroyRef).onDestroy(() => {
      this.closed = true;
      this.stopTimers();
      this.notices.watching.delete(this.run()?.run.id ?? '');
    });
  }

  /** Starts afresh, keeping entered values if only the version or design changed. */
  open(source: ToolSource, values?: Record<string, unknown> | null): void {
    if (source.toolId !== this.source()?.toolId || source.environment !== this.source()?.environment) {
      this.stopTimers();
      this.enter({});
      this.lists.set({});
      this.scenario.set(null);
      this.privateRun.set(false);
      this.following = { id: '', since: 0, faults: 0 };
      this.trouble.set('');
      this.unknown.set(false);
      this.show(undefined);
    }
    if (values) {
      this.enter(fromRun(source.inputs, values));
    }
    this.source.set(source);
  }

  input(name: string | null): InputSpec | undefined {
    return this.inputs().find((i) => i.name === name);
  }

  /** The scenario that filled in the fields. */
  readonly scenario = signal<{ name: string; choices: string } | null>(null);
  /** Choices that differ from how the tool starts. The rest are left out of a scenario, so that "latest date" stays the latest. */
  readonly changes = computed(() => {
    const [now, starting] = [this.values(), this.fillIn((input, values) => this.startValue(input, { ...values, [input.parent ?? '']: this.values()[input.parent ?? ''] ?? '' }))];
    return Object.fromEntries(this.inputs().filter((i) => (i.type === 'TABLE' ? hasOwnRows(i, now[i.name]) : comparable(now[i.name]) !== comparable(starting[i.name]))).map((i) => [i.name, now[i.name] ?? '']));
  });

  /** Fills in the fields from a scenario. Fields that it does not mention go back to how they started. */
  fill(name: string | null, choices: Record<string, unknown>): void {
    this.enter(fromRun(this.inputs().filter((i) => i.name in choices), choices));
    this.scenario.set(name === null ? null : { name, choices: JSON.stringify(this.changes()) });
  }

  /** Puts every field back to how it started. */
  reset(): void {
    this.fill(null, {});
  }

  private enter(values: InputValues): void {
    this.entered.set(values);
    this.unfinished.set(new Set());
  }

  /** @param unfinished true if a number field holds something that is not a number yet */
  set(name: string, value: InputValue, unfinished = false): void {
    this.entered.update((v) => ({ ...v, [name]: value }));
    if (this.unfinished().has(name) !== unfinished) {
      this.unfinished.update((names) => new Set(unfinished ? [...names, name] : [...names].filter((n) => n !== name)));
    }
  }

  listStatus(input: InputSpec): Choices | undefined {
    return input.list ? this.lists()[input.list] : undefined;
  }

  /** Choices for an input, narrowed by its parent. */
  choices(input: InputSpec, values: InputValues = this.values()): ListItem[] {
    const items = this.listStatus(input)?.items ?? [];
    const parent = input.parent ? values[input.parent] : undefined;
    const groups = typeof parent === 'string' ? [parent].filter(Boolean) : ((parent ?? []) as string[]);
    return groups.length ? items.filter((i) => i.group !== null && groups.includes(i.group)) : items;
  }

  label(input: InputSpec | undefined, value: string): string {
    return (input && this.listStatus(input)?.items.find((i) => i.value === value)?.label) || value;
  }

  private chosen(input: InputSpec, values: InputValues): InputValue {
    const entered = this.entered()[input.name];
    if (entered === undefined) {
      return this.startValue(input, values);
    }
    const valid = this.validity(input, values);
    return typeof entered === 'string' ? (valid(entered) ? entered : '') : (entered as string[]).filter(valid);
  }

  private validity(input: InputSpec, values: InputValues): (value: string) => boolean {
    const allowed = input.list ? new Set(this.choices(input, values).map((i) => i.value)) : null;
    // Before a list arrives nothing can be checked against it, so an earlier run's values are kept.
    return (v) => !allowed || !this.listStatus(input)?.items.length || allowed.has(v);
  }

  /** What a field holds before anyone touches it. */
  private startValue(input: InputSpec, values: InputValues): InputValue {
    const allowed = input.list ? this.choices(input, values).map((i) => i.value) : [];
    const start = input.defaultValue ? (input.multiple ? input.defaultValue.split(',').map((v) => v.trim()) : [input.defaultValue])
      : initial(input, allowed);
    const usable = start.filter(this.validity(input, values));
    return input.multiple ? usable : (usable[0] ?? '');
  }

  private async loadChoices(name: string, environment: Environment): Promise<void> {
    let choices: Choices;
    try {
      choices = await this.api.choices(name, environment);
    } catch (e) {
      choices = { items: [], loading: false, problem: errorText(e) };
    }
    if (this.source()?.environment !== environment) {
      return;
    }
    this.lists.update((l) => ({ ...l, [name]: choices }));
    if (choices.loading) {
      this.later(`list ${name}`, () => this.loadChoices(name, environment));
    }
  }

  /** Runs the tool, and may skip steps that did not change. Returns the run's id, or null if it could not start. */
  async start(reuse = false): Promise<string | null> {
    const source = this.source();
    if (!source) {
      return null;
    }
    this.starting.set(true);
    this.error.set('');
    try {
      if (source.prepare && !(await source.prepare())) {
        return null;
      }
      const scenario = this.scenario();
      const { id } = await this.api.startRun(source.toolId, source.version, this.values(), reuse || this.reuse(), scenario?.choices === JSON.stringify(this.changes()) ? scenario.name : null, this.privateRun());
      await this.follow(id);
      void this.notices.start();
      return id;
    } catch (e) {
      this.error.set(errorText(e));
      return null;
    } finally {
      this.starting.set(false);
    }
  }

  private show(run: RunDetail | undefined): void {
    const before = this.run()?.run.id;
    if (before !== run?.run.id) {
      // Another run may not have the values that were clicked.
      this.selections.set([]);
      this.notices.watching.delete(before ?? '');
    }
    this.run.set(run);
    if (run) {
      this.notices.watching.add(run.run.id);
    }
  }

  /** The filters for a widget. One that was clicked keeps showing everything, so that something else can be clicked. */
  filters(widget: string): Filter[] {
    return this.selections().filter((s) => s.from !== widget).map(({ column, values }) => ({ column, values }));
  }

  selected(widget: string): Filter[] {
    return this.selections().filter((s) => s.from === widget);
  }

  unselect(selection: Selection): void {
    this.selections.update((all) => all.filter((s) => s !== selection));
  }

  /** Does what the designer chose for a click on this widget. */
  pick(widget: Widget, pick: Pick): void {
    if (widget.options.click === 'input') {
      this.fillFrom(widget, pick);
    } else if (widget.options.click === 'filter') {
      this.selections.update((all) => [...all.filter((s) => s.from !== widget.id), ...changed(all.filter((s) => s.from === widget.id), widget.id, pick)]);
    }
  }

  private fillFrom({ options }: Widget, { picked, add }: Pick): void {
    const input = this.input(options.clickInput ?? null);
    const value = picked[0]?.value;
    if (!input || value === null || value === undefined || this.source()?.closed || this.source()?.resultsOnly) {
      return;
    }
    const before = this.values()[input.name];
    const others = add && Array.isArray(before) ? (before as string[]).filter((v) => v !== value) : [];
    this.set(input.name, input.multiple ? [...others, value] : value);
    if (options.clickRun && !this.running() && !this.missing().length) {
      void this.start();
    }
  }

  /** Shows a run, and keeps up with it until it ends. */
  async follow(id: string): Promise<void> {
    // Someone who has left the page hears about the run from the messages that every page shows.
    if (this.closed) {
      return;
    }
    if (this.following.id !== id) {
      this.following = { id, since: Date.now(), faults: 0 };
    }
    const { following } = this;
    try {
      const run = await this.api.run(id);
      if (this.closed || this.following !== following) {
        return;
      }
      following.faults = 0;
      this.trouble.set('');
      this.unknown.set(false);
      if (run.mine && run.run.id !== this.run()?.run.id) {
        this.privateRun.set(!!run.run.privateRun);
      }
      this.show(run);
      if (run.unseen) {
        this.notices.seen(id);
      }
      if (!ENDED.includes(run.run.status)) {
        this.later('run', () => this.follow(id), nextLook(following.since, 0));
      }
    } catch (e) {
      if (this.closed || this.following !== following) {
        return;
      }
      if (isPassing(e)) {
        this.trouble.set(TRYING_AGAIN);
        this.unknown.set(this.run()?.run.id !== id);
        this.later('run', () => this.follow(id), nextLook(following.since, ++following.faults));
      } else {
        // It was deleted or hidden, so there is nothing left to wait for.
        this.trouble.set('');
        this.unknown.set(false);
        this.show(undefined);
        this.error.set(errorText(e));
      }
    }
  }

  async setPrivate(wanted: boolean): Promise<void> {
    this.privateRun.set(wanted);
    this.error.set('');
    const run = this.run();
    if (run?.mine && !!run.run.privateRun !== wanted && (run.canBePrivate || !wanted)) {
      try {
        await this.api.setPrivate(run.run.id, wanted);
        await this.follow(run.run.id);
      } catch (e) {
        this.privateRun.set(!wanted);
        this.error.set(errorText(e));
      }
    }
  }

  async cancel(): Promise<void> {
    const id = this.run()?.run.id;
    if (id) {
      try {
        await this.api.cancelRun(id);
        await this.follow(id);
      } catch (e) {
        this.error.set(errorText(e));
      }
    }
  }

  private later(key: string, action: () => Promise<void>, wait = POLL_MS): void {
    clearTimeout(this.timers.get(key));
    if (!this.closed) {
      this.timers.set(key, setTimeout(() => void action(), wait));
    }
  }

  private stopTimers(): void {
    this.timers.forEach((t) => clearTimeout(t));
  }
}

/** Clicking the same thing again clears it. */
function changed(before: Selection[], from: string, { picked, add }: Pick): Selection[] {
  const next = picked.map(({ column, value }) => ({ from, column, values: [value] }));
  const [only] = next;
  if (add && only && next.length === 1) {
    const [value = null] = only.values;
    const old = before.find((s) => s.column === only.column)?.values ?? [];
    const values = old.includes(value) ? old.filter((v) => v !== value) : [...old, value];
    return [...before.filter((s) => s.column !== only.column), ...(values.length ? [{ ...only, values }] : [])];
  }
  return JSON.stringify(before) === JSON.stringify(next) ? [] : next;
}

/** A believable value for a field that takes anything. */
export function example(input: InputSpec): string {
  switch (input.type) {
    case 'DATE': return '2026-01-30';
    case 'BOOLEAN': return 'true';
    case 'INTEGER': case 'DECIMAL': return String(input.min ?? Math.min(1, input.max ?? 1));
    default: return 'Example';
  }
}

function initial(input: InputSpec, values: string[]): string[] {
  switch (input.initial) {
    case 'ALL': return values;
    case 'LATEST': return [...values].sort(byText).slice(-1);
    case 'FIRST': return values.slice(0, 1);
    default: return [];
  }
}

/** True if someone typed something in a table that is not its default. */
function hasOwnRows(input: InputSpec, rows: InputValue | undefined): boolean {
  return ((rows ?? []) as TableRow[]).some((r) => input.columns.some((c) => (r[c.name] ?? '') !== (c.defaultValue ?? '')));
}

function rowsFor(input: InputSpec, keys: InputValue | undefined, entered: InputValue | undefined): TableRow[] {
  const rows = new Map(((entered ?? []) as TableRow[]).map((r) => [r.key, r]));
  const blank = Object.fromEntries(input.columns.map((c) => [c.name, c.defaultValue]));
  return ((keys ?? []) as string[]).map((key) => ({ ...blank, ...rows.get(key), key }));
}

/** Text that is the same for equal values, whatever order they were chosen in. */
function comparable(value: InputValue | undefined): string {
  if (!value?.length) {
    return '';
  }
  const parts = (typeof value === 'string' ? [value] : value).map((v) =>
    typeof v === 'string' ? v : Object.keys(v).sort((a, b) => a.localeCompare(b)).map((k) => `${k}=${String(v[k] ?? '')}`).join(';'));
  return JSON.stringify(parts.sort((a, b) => a.localeCompare(b)));
}

/** Puts stored values into the form that widgets use, ignoring any the tool no longer has. */
function fromRun(inputs: InputSpec[], values: Record<string, unknown>): InputValues {
  const result: InputValues = {};
  for (const input of inputs) {
    const value = values[input.name];
    if (input.type === 'TABLE') {
      result[input.name] = Array.isArray(value) ? (value as TableRow[]) : [];
    } else if (input.multiple) {
      result[input.name] = Array.isArray(value) ? value.map(String) : [];
    } else if (value !== null && value !== undefined) {
      result[input.name] = String(value);
    }
  }
  return result;
}
