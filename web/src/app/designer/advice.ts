// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Definition, InputSpec, InputUse, ListItem, ToolReview, Widget } from '../core/models';
import { givesRows } from '../flow/step-types';
import { inOrder, isOutput } from '../tool-ui/layout';
import type { DesignState } from './design-state';
import { newInput } from './palette';
import { compareWithMany, guardLine, mayBeEmpty } from './snippets';

/** ERROR will not work, WARNING is probably not what was meant, and HINT makes a tool easier to use. */
export type Level = 'ERROR' | 'WARNING' | 'HINT';

export interface Finding {
  level: Level;
  text: string;
  /** What it is about, so that it can be shown. */
  widget?: string | undefined;
  step?: string | undefined;
  line?: number | undefined;
  /** The choice still has to be put into a query. */
  connect?: boolean;
  fix?: { label: string; apply: (design: DesignState) => void } | undefined;
}

/** The trial choices that a review was made with. */
export interface Trial {
  id: string;
  name: string;
}

export interface Known {
  definition: Definition;
  review: ToolReview | undefined;
  trials: Trial[];
  /** The values of shared lists, by name, once they have arrived. */
  lists: Record<string, ListItem[]>;
}

const DEFAULT_TITLES = new Set(['Chart', 'Table', 'Text', 'Note', 'Warning', 'Rows', 'Total', 'Section', 'Heading', 'Download document']);
const MANY_FIELDS = 8;
const plain = (text: string): string => text.toLowerCase().replace(/[^a-z0-9]/g, '');

/** Everything worth telling the person who builds a tool, the most serious first. */
export function advise(known: Known): Finding[] {
  const advice = new Advice(known);
  const order: Level[] = ['ERROR', 'WARNING', 'HINT'];
  return advice.all().sort((a, b) => order.indexOf(a.level) - order.indexOf(b.level));
}

class Advice {
  private readonly found: Finding[] = [];
  private readonly inputs: InputSpec[];
  private readonly widgets: Widget[];
  private readonly uses: InputUse[];

  constructor(private readonly known: Known) {
    this.inputs = known.definition.inputs;
    this.widgets = known.definition.page?.widgets ?? [];
    this.uses = known.review?.uses ?? [];
  }

  all(): Finding[] {
    this.known.review?.problems.forEach((p) => this.found.push(this.problem(p)));
    this.trials();
    this.inputs.forEach((i) => this.input(i));
    this.steps();
    this.results();
    this.page();
    return this.found;
  }

  private add(level: Level, text: string, about: Omit<Finding, 'level' | 'text'> = {}): void {
    this.found.push({ level, text, ...about });
  }

  private readonly title = (input: InputSpec): string => `“${input.label || input.name}”`;

  private widgetOf(input: string): string | undefined {
    return this.widgets.find((w) => w.input === input)?.id;
  }

  /** Finds what a problem from the server is about, and offers a way out where there is an obvious one. */
  private problem(text: string): Finding {
    const step = /^Step '(\w+)'/.exec(text)?.[1];
    const input = /^(?:Required )?[Ii]nput '(\w+)'/.exec(text)?.[1];
    const item = /^Page item '([^']+)'/.exec(text)?.[1];
    const line = Number(/\(line (\d+)\)/.exec(text)?.[1] ?? /[Ll]ine (\d+)/.exec(text)?.[1] ?? 0) || undefined;
    const widget = input ? this.widgetOf(input) : this.widgets.find((w) => w.id === item || w.title === item)?.id;
    return { level: 'ERROR', text, step, line, widget, fix: this.wayOut(text, step) };
  }

  private wayOut(text: string, step: string | undefined): Finding['fix'] {
    const unknown = /uses (?:unknown input )?'(\w+)'(?:, which is not an input or a step|$)/.exec(text)?.[1];
    if (unknown && step) {
      return { label: `Add a field for ${unknown}`, apply: (d) => d.addField(this.guess(unknown, step)) };
    }
    const unlinked = /reads step '(\w+)' but is not linked/.exec(text)?.[1];
    if (unlinked && step) {
      return { label: 'Link them', apply: (d) => d.link(unlinked, step) };
    }
    const absent = /^Required input '(\w+)' is not on the page/.exec(text)?.[1];
    if (absent) {
      return { label: 'Put it on the page', apply: (d) => d.showInput(absent) };
    }
    return text === 'Add a Run button to the page' ? { label: 'Add it', apply: (d) => d.addRun() } : undefined;
  }

  /** A field for a name that a query already uses. */
  private guess(name: string, step: string): InputSpec {
    const code = this.known.definition.steps.find((s) => s.id === step)?.code ?? '';
    const many = new RegExp(String.raw`\bIN\s*[({]\s*\{\{\s*${name}\b`, 'i').test(code);
    const date = /date|day|cob/i.test(name);
    const number = this.ordered(code, name);
    const list = Object.keys(this.known.lists).find((l) => plain(l) === plain(name) || plain(l) === `${plain(name)}s`) ?? null;
    const label = name.replaceAll('_', ' ');
    return newInput({ name, label: label.charAt(0).toUpperCase() + label.slice(1), type: date ? 'DATE' : number ? 'DECIMAL' : 'TEXT', multiple: many, required: !many, list });
  }

  /** True if a step asks for more or less than a value, rather than for that value. */
  private ordered(code: string, name: string): boolean {
    return new RegExp(String.raw`(?:[<>]=?|TOP\s*\(?)\s*\{\{\s*${name}\b`, 'i').test(code);
  }

  /** Says which choices make a query go wrong. What is already reported for a step is not repeated. */
  private trials(): void {
    const { review, trials } = this.known;
    const told = new Set(this.found.map((f) => f.step));
    review?.cases.forEach((result, i) => {
      for (const { stepId, problem, waiting } of result.steps) {
        if (problem && !waiting && !told.has(stepId)) {
          told.add(stepId);
          const everywhere = review.cases.every((c) => c.problem || c.steps.some((s) => s.stepId === stepId && s.problem));
          this.add('ERROR', `The query in “${stepId}” goes wrong${everywhere ? '' : ` with “${trials[i]?.name.toLowerCase()}”`}. ${problem}`, { step: stepId, line: Number(/[Ll]ine (\d+)/.exec(problem)?.[1] ?? 0) || undefined });
        }
      }
    });
  }

  private input(input: InputSpec): void {
    const widget = this.widgetOf(input.name);
    if (!widget && !input.required) {
      this.add('WARNING', `${this.title(input)} is not on the page, so nobody can change it.`, { fix: { label: 'Put it on the page', apply: (d) => d.showInput(input.name) } });
    }
    if (this.known.review) {
      this.usesOf(input, widget);
    }
    if (!input.list && input.type !== 'BOOLEAN' && this.widgets.some((w) => w.id === widget && ['dropdown', 'buttons', 'segments'].includes(w.options.display ?? ''))) {
      this.add('WARNING', `${this.title(input)} has no choices yet. Choose a list for it, or type the choices.`, { widget });
    }
    this.lists(input, widget);
    this.wording(input, widget);
  }

  private usesOf(input: InputSpec, widget: string | undefined): void {
    const uses = this.uses.filter((u) => u.name === input.name);
    if (!uses.length) {
      this.unused(input, widget);
    }
    for (const use of uses) {
      const about = { widget, step: use.step, line: use.line || undefined };
      const step = this.known.definition.steps.find((s) => s.id === use.step);
      if (use.compared && input.multiple) {
        const better = step && compareWithMany(step.code, use.line, input.name, step.type === 'DAX');
        this.add('ERROR', `${this.title(input)} can have several values, but “${use.step}” compares it with one (line ${use.line}).`,
          { ...about, fix: better ? { label: 'Use IN', apply: (d) => d.setCode(use.step, better) } : undefined });
      }
      if (!use.guarded && mayBeEmpty(input) && input.type !== 'TABLE') {
        const guarded = step && guardLine(step.code, use.line, input.name);
        this.add('WARNING', step?.type === 'STORAGE' ? `The path in “${use.step}” has a gap when ${this.title(input)} is left empty.` : `When ${this.title(input)} is left empty, “${use.step}” finds nothing (line ${use.line}).`,
          { ...about, fix: guarded ? { label: 'Filter only when something is chosen', apply: (d) => d.setCode(use.step, guarded) }
            : { label: 'Make it a field that must be filled in', apply: (d) => d.updateInput(input.name, (i) => (i.required = true)) } });
      }
    }
  }

  private unused(input: InputSpec, widget: string | undefined): void {
    const narrowed = this.inputs.find((i) => i.parent === input.name && i.type !== 'TABLE');
    if (this.inputs.some((i) => i.parent === input.name && i.type === 'TABLE')) {
      return;
    }
    if (!narrowed) {
      this.add('WARNING', `Nothing uses ${this.title(input)} yet, so choosing it changes nothing.`, { widget, connect: true });
    } else if (mayBeEmpty(narrowed)) {
      this.add('WARNING', `${this.title(input)} only shortens the choices in ${this.title(narrowed)}. When nothing is chosen there, the results are not limited to it.`, { widget, connect: true });
    }
  }

  private lists(input: InputSpec, widget: string | undefined): void {
    const items = input.list ? this.known.lists[input.list] : undefined;
    if (!items) {
      return;
    }
    if (!items.length) {
      this.add('WARNING', `The list “${input.list}” has no values in test, so ${this.title(input)} offers nothing.`, { widget });
    }
    const groups = new Set(items.map((i) => i.group).filter((g): g is string => !!g));
    const parent = input.parent || !groups.size ? undefined : this.inputs.find((i) => i !== input && i.list && i.list !== input.list && i.parent !== input.name
      && [...groups].every((g) => this.known.lists[i.list ?? '']?.some((v) => v.value === g)));
    if (parent) {
      this.add('HINT', `The choices in ${this.title(input)} can follow from ${this.title(parent)}, so that people have fewer to look through.`,
        { widget, fix: { label: 'Link the two fields', apply: (d) => d.updateInput(input.name, (i) => (i.parent = parent.name)) } });
    }
  }

  private wording(input: InputSpec, widget: string | undefined): void {
    if (!input.label) {
      this.add('HINT', `People see the name “${input.name}”. Give the field a label in their words.`, { widget });
    } else if (this.inputs.find((i) => i.label === input.label) !== input) {
      this.add('HINT', `Two fields are called ${this.title(input)}.`, { widget });
    }
    if (mayBeEmpty(input) && !input.help && !['TABLE', 'BOOLEAN'].includes(input.type) && this.uses.some((u) => u.name === input.name && u.guarded)) {
      this.add('HINT', `Say what happens when ${this.title(input)} is left empty.`, { widget, fix: { label: 'Add “None means all”', apply: (d) => d.updateInput(input.name, (i) => (i.help = 'None means all')) } });
    }
    if (input.type === 'TEXT' && !input.list && this.uses.some((u) => u.name === input.name && u.compared && !this.ordered(this.known.definition.steps.find((s) => s.id === u.step)?.code ?? '', input.name))) {
      this.add('HINT', `People must type ${this.title(input)} exactly as it is in the data. A shared list would let them choose it.`, { widget });
    }
    if (input.type === 'DATE' && input.list && input.required && !input.initial && !input.defaultValue) {
      this.add('HINT', `${this.title(input)} starts empty. Most people want the latest date.`, { widget, fix: { label: 'Start with the latest', apply: (d) => d.updateInput(input.name, (i) => (i.initial = 'LATEST')) } });
    }
  }

  private steps(): void {
    const { steps } = this.known.definition;
    for (const step of steps.filter(givesRows)) {
      if (!steps.some((s) => s.dependsOn.includes(step.id)) && !this.widgets.some((w) => w.step === step.id)) {
        this.add('WARNING', `Nothing shows the result of step “${step.id}”.`, { step: step.id, fix: { label: 'Show it in a grid', apply: (d) => d.showResult(step.id) } });
      }
    }
  }

  /** Input and output that are mixed up make it hard to see what to fill in. */
  private mixed(): void {
    const order = readingOrder(this.widgets);
    const field = order.find((w, i) => w.type === 'INPUT' && order.slice(0, i).some((o) => isOutput(o) && o.parent === w.parent && o.tab === w.tab && o.y < w.y + w.h && (o.y + o.h <= w.y || o.x < w.x)));
    if (field) {
      this.add('HINT', `Input and output are mixed: “${this.inputs.find((i) => i.name === field.input)?.label ?? field.input}” comes after a result.`,
        { widget: field.id, ...(field.parent ? {} : { fix: { label: 'Put input above output', apply: (d: DesignState) => d.arrange('above') } }) });
    }
  }

  private results(): void {
    for (const w of this.widgets) {
      const name = `“${w.title || w.id}”`;
      if (w.type === 'CHART' && (!w.options.x || !w.options.y?.length)) {
        this.add('WARNING', `The chart ${name} needs a column across and a value to draw.`, { widget: w.id });
      }
      if (w.type === 'CHART' && w.options.kind === 'heatmap' && !w.options.split) {
        this.add('WARNING', `The heatmap ${name} needs a column across the top.`, { widget: w.id });
      }
      if (w.type === 'FIGURE' && !w.options.column && w.options.calculation !== 'COUNT') {
        this.add('WARNING', `The figure ${name} needs a column.`, { widget: w.id });
      }
      if (w.options.look !== 'line' && DEFAULT_TITLES.has(w.type === 'TEXT' ? (w.options.text ?? '') : (w.title ?? ''))) {
        this.add('HINT', `Give ${w.type === 'TEXT' ? 'the heading or text' : name} words that say what it is.`, { widget: w.id });
      }
      const least = w.type === 'INPUT' && this.inputs.find((i) => i.name === w.input)?.type === 'TABLE' ? 4 : ['checkbox', 'switch'].includes(w.options.display ?? '') ? 1 : { INPUT: 2, CHART: 5, GRID: 4, FIGURE: 2 }[w.type as string] ?? 1;
      if (w.h < least) {
        this.add('HINT', `${w.type === 'INPUT' ? this.title(this.inputs.find((i) => i.name === w.input) ?? newInput({ name: w.id })) : name} is too low to show everything in it.`,
          { widget: w.id, fix: { label: 'Make it taller', apply: (d) => d.place(w.id, { x: w.x, y: w.y, w: w.w, h: least }) } });
      }
    }
  }

  /** People read a page from the top, so the button comes after the last thing to fill in. */
  private page(): void {
    const order = readingOrder(this.widgets);
    const run = order.findIndex((w) => w.type === 'RUN');
    const button = order[run];
    const tabs = new Set(button ? this.widgets.filter((w) => w.type === 'TABS' && w.parent === button.parent && w.tab === button.tab).map((w) => w.id) : []);
    // A button above tabs stays in view on each of them.
    const late = order.slice(run + 1).filter((w) => button && w.type === 'INPUT' && !tabs.has(w.parent ?? '') && !(w.parent === button.parent && w.tab === button.tab && w.y < button.y + button.h));
    for (const w of run < 0 ? [] : late) {
      this.add('HINT', `“${this.inputs.find((i) => i.name === w.input)?.label ?? w.input}” comes after the Run button, where people may miss it.`,
        { widget: w.id, fix: button && w.parent === button.parent && w.tab === button.tab ? { label: 'Move the button below it', apply: (d) => d.place(button.id, { x: button.x, y: w.y + w.h, w: button.w, h: button.h }) } : undefined });
    }
    this.mixed();
    const loose = this.widgets.filter((w) => w.type === 'INPUT' && !w.parent);
    if (loose.length > MANY_FIELDS) {
      this.add('HINT', `${loose.length} fields in one place are a lot to take in. Group them in sections or tabs.`);
    }
  }
}

/** Every item in the order that people meet it, going into sections and tabs. */
export function readingOrder(widgets: Widget[], parent: string | null = null): Widget[] {
  const tabs = [...new Set(widgets.filter((w) => w.parent === parent).map((w) => w.tab))].sort((a, b) => a - b);
  return tabs.flatMap((tab) => inOrder(widgets, parent, tab)).flatMap((w) => [w, ...readingOrder(widgets, w.id)]);
}
