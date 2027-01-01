// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject, input, output, resource } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { RouterLink } from '@angular/router';
import { Api } from '../core/api';
import { Calculation, ChartKind, Column, InputSpec, InputType, TableColumn, Widget, WidgetOptions } from '../core/models';
import { givesRows } from '../flow/step-types';
import { DesignState } from './design-state';
import { NewList } from './new-list';
import { kindName } from './outline';
import { family, isContainer } from '../tool-ui/layout';

const NAME = /^[A-Za-z]\w{0,39}$/;

/** Settings of the selected item, and of the input behind it. */
@Component({
  selector: 'app-settings',
  imports: [MatButton, NewList, RouterLink],
  template: `
    @if (design.selected(); as w) {
      <h2>{{ kindName(w) }}</h2>
      @if (w.type === 'TEXT') {
        @if (w.options.look !== 'line') { <label>Text<textarea rows="3" [value]="w.options.text ?? ''" (input)="option('text', $any($event.target).value)"></textarea></label> }
        <label>Look<select (change)="option('look', $any($event.target).value || undefined)">
          @for (l of textLooks; track l.id) { <option [value]="l.id" [selected]="l.id === (w.options.look ?? '')">{{ l.name }}</option> }</select></label>
        @if (w.options.look !== 'line') { <label class="check"><input type="checkbox" [checked]="w.options.heading" (change)="option('heading', $any($event.target).checked)" />Heading</label> }
      } @else if (w.type === 'TABS') {
        <fieldset><legend>Tabs</legend>
          @for (name of w.options.tabs ?? []; track $index; let first = $first, last = $last, count = $count) {
            <div class="tab"><input type="text" [attr.aria-label]="'Name of tab ' + ($index + 1)" [value]="name" (change)="renameTab($index, $any($event.target).value)" />
              <button type="button" title="Move it earlier" [attr.aria-label]="'Move ' + name + ' earlier'" [disabled]="first" (click)="moveTab($index, -1)">↑</button>
              <button type="button" title="Move it later" [attr.aria-label]="'Move ' + name + ' later'" [disabled]="last" (click)="moveTab($index, 1)">↓</button>
              <button type="button" title="Remove this tab. What is on it moves to the one before" [attr.aria-label]="'Remove ' + name" [disabled]="count === 1" (click)="removeTab($index)">×</button></div>
          }
          <button mat-button type="button" (click)="addTab()">Add a tab</button></fieldset>
      } @else if (w.type !== 'INPUT') {
        <label>{{ w.type === 'RUN' || w.type === 'RESET' ? 'Button text' : 'Title' }}<input type="text" [value]="w.title ?? ''" (input)="title($any($event.target).value)" /></label>
      }

      @if (w.type === 'PANEL') {
        <label class="check"><input type="checkbox" [checked]="w.options.folds" (change)="option('folds', $any($event.target).checked || undefined)" />People can fold it away</label>
        @if (w.options.folds) { <label class="check"><input type="checkbox" [checked]="w.options.closed" (change)="option('closed', $any($event.target).checked || undefined)" />Folded away at the start</label> }
      }

      @if (spec(); as spec) {
        <label>Label<input type="text" [value]="spec.label ?? ''" (input)="edit('label', $any($event.target).value || null)" /></label>
        <label>Name in the data<input type="text" [value]="spec.name" (change)="rename($any($event.target))" />
          <small>Queries and scripts follow when you change it</small></label>
        <label>Help text<input type="text" [value]="spec.help ?? ''" (input)="edit('help', $any($event.target).value || null)" /></label>
        @if (spec.type === 'TABLE') {
          <label>One row for each value of
            <select (change)="edit('parent', $any($event.target).value || null)">
              <option value="">Choose…</option>
              @for (name of rowSources(); track name) { <option [value]="name" [selected]="name === spec.parent">{{ name }}</option> }
            </select></label>
          <h3>Columns</h3>
          @for (column of spec.columns; track $index) {
            <fieldset>
              <label>Name<input type="text" [value]="column.name" (change)="editColumn($index, 'name', $any($event.target).value)" /></label>
              <label>Label<input type="text" [value]="column.label ?? ''" (input)="editColumn($index, 'label', $any($event.target).value || null)" /></label>
              <label>Type<select (change)="editColumn($index, 'type', $any($event.target).value)">
                @for (t of columnTypes; track t.type) { <option [value]="t.type" [selected]="t.type === column.type">{{ t.name }}</option> }</select></label>
              <div class="pair">
                <label>Lowest<input type="number" [value]="column.min" (change)="editColumn($index, 'min', number($event))" /></label>
                <label>Highest<input type="number" [value]="column.max" (change)="editColumn($index, 'max', number($event))" /></label>
              </div>
              <label>Starting value<input type="text" [value]="column.defaultValue ?? ''" (change)="editColumn($index, 'defaultValue', $any($event.target).value || null)" /></label>
              @if (spec.columns.length > 1) { <button mat-button type="button" (click)="removeColumn($index)">Remove column</button> }
            </fieldset>
          }
          <button mat-button type="button" (click)="addColumn()">Add column</button>
        } @else {
          @if (looks().length) {
            <label>Show as<select (change)="look($any($event.target).value)">
              @for (l of looks(); track l.id) { <option [value]="l.id" [selected]="l.id === (w.options.display ?? '')">{{ l.name }}</option> }</select></label>
          }
          <label>Type<select (change)="edit('type', $any($event.target).value)">
            @for (t of types; track t.type) { <option [value]="t.type" [selected]="t.type === spec.type">{{ t.name }}</option> }</select></label>
          @if (spec.type !== 'BOOLEAN') {
            <label>Choices from
              <select (change)="edit('list', $any($event.target).value || null)">
                <option value="">{{ ['dropdown', 'buttons', 'segments'].includes(w.options.display ?? '') ? 'Choose a list…' : 'Anything can be entered' }}</option>
                @for (name of lists(); track name) { <option [value]="name" [selected]="name === spec.list">{{ name }}</option> }
              </select>
              <small><a routerLink="/lists">Manage shared lists</a></small></label>
            @if (spec.type !== 'DATE') { <app-new-list [suggestion]="spec.label ?? ''" (created)="useList($event)" /> }
            <label class="check"><input type="checkbox" [checked]="spec.multiple" (change)="edit('multiple', $any($event.target).checked)" />Allow several values</label>
          }
          @if (spec.list) {
            <label>Only show choices in the groups picked in
              <select (change)="edit('parent', $any($event.target).value || null)">
                <option value="">Show all choices</option>
                @for (name of narrowers(); track name) { <option [value]="name" [selected]="name === spec.parent">{{ name }}</option> }
              </select></label>
            <label>Starts with
              <select (change)="edit('initial', $any($event.target).value || null)">
                <option value="">Nothing, or the starting value below</option>
                <option value="FIRST" [selected]="spec.initial === 'FIRST'">The first choice</option>
                <option value="LATEST" [selected]="spec.initial === 'LATEST'">The latest or highest choice</option>
                @if (spec.multiple) { <option value="ALL" [selected]="spec.initial === 'ALL'">Everything</option> }
              </select></label>
          }
          <label>Starting value<input type="text" [value]="spec.defaultValue ?? ''" (change)="edit('defaultValue', $any($event.target).value || null)" />
            @if (spec.multiple) { <small>Separate values with commas</small> }</label>
          @if (spec.type === 'INTEGER' || spec.type === 'DECIMAL') {
            <div class="pair">
              <label>Lowest<input type="number" step="any" [value]="spec.min" (change)="edit('min', number($event))" /></label>
              <label>Highest<input type="number" step="any" [value]="spec.max" (change)="edit('max', number($event))" /></label>
            </div>
          }
          <label class="check"><input type="checkbox" [checked]="spec.required" (change)="edit('required', $any($event.target).checked)" />Must be filled in</label>
        }
      }

      @if (w.type === 'CHART' || w.type === 'GRID' || w.type === 'FIGURE' || w.type === 'DOWNLOAD') {
        <label>{{ w.type === 'DOWNLOAD' ? 'Saves the document of' : 'Shows the result of' }}
          <select (change)="setStep($any($event.target).value)">
            <option value="">Choose a step…</option>
            @for (step of sources(); track step.id) { <option [value]="step.id" [selected]="step.id === w.step">{{ step.id }}</option> }
          </select></label>
      }
      @if (w.type === 'CHART' || w.type === 'FIGURE' || (w.type === 'GRID' && w.options.click)) {
        @if (w.step && !columns().length) { <p class="muted">Test this version once to choose columns from a list. Until then, type their names.</p> }
        <datalist id="columns">@for (c of columns(); track c.name) { <option [value]="c.name"></option> }</datalist>
      }
      @if (w.type === 'CHART') {
        <label>Kind<select (change)="option('kind', $any($event.target).value)">
          @for (k of kinds; track k.kind) { <option [value]="k.kind" [selected]="k.kind === w.options.kind">{{ k.name }}</option> }</select></label>
        <label>{{ acrossName(w.options.kind) }}
          <input type="text" list="columns" [value]="w.options.x ?? ''" (change)="option('x', $any($event.target).value || undefined)" /></label>
        @for (y of (w.options.y ?? []).concat(''); track $index) {
          @if ($index === 0 || (!w.options.split && severalValues(w.options.kind))) {
            <label>{{ $index ? 'Another value' : 'Value' }}<input type="text" list="columns" [value]="y" (change)="setValue($index, $any($event.target).value)" /></label>
          }
        }
        @if (w.options.kind !== 'scatter') { <label>Calculated as<select (change)="option('calculation', $any($event.target).value)">
          @for (c of calculations; track c.id) { <option [value]="c.id" [selected]="c.id === w.options.calculation">{{ c.name }}</option> }</select></label> }
        @if (w.options.kind !== 'pie' && w.options.kind !== 'waterfall') { <label>{{ w.options.kind === 'pivot' || w.options.kind === 'heatmap' ? 'Columns' : w.options.kind === 'treemap' ? 'In groups of' : 'A colour for each' }}<input type="text" list="columns" [value]="w.options.split ?? ''" (change)="option('split', $any($event.target).value || undefined)" /></label> }
        @if (w.options.kind !== 'scatter') {
          <label>Order<select (change)="option('order', $any($event.target).value)">
            <option value="x">By name or date</option><option value="largest" [selected]="w.options.order === 'largest'">Largest first</option></select></label>
        }
        @if (w.options.kind === 'bar' || w.options.kind === 'area') {
          <label class="check"><input type="checkbox" [checked]="w.options.stacked" (change)="option('stacked', $any($event.target).checked)" />Stack the values</label>
        }
        @if (w.options.kind === 'bar') {
          <label class="check"><input type="checkbox" [checked]="w.options.horizontal" (change)="option('horizontal', $any($event.target).checked)" />Horizontal bars</label>
        }
      }
      @if (w.type === 'FIGURE') {
        <label>Column<input type="text" list="columns" [value]="w.options.column ?? ''" (change)="option('column', $any($event.target).value || undefined)" /></label>
        <label>Calculated as<select (change)="option('calculation', $any($event.target).value)">
          @for (c of calculations; track c.id) { <option [value]="c.id" [selected]="c.id === w.options.calculation">{{ c.name }}</option> }</select></label>
        <div class="pair">
          <label>Before<input type="text" [value]="w.options.prefix ?? ''" (input)="option('prefix', $any($event.target).value)" /></label>
          <label>After<input type="text" [value]="w.options.suffix ?? ''" (input)="option('suffix', $any($event.target).value)" /></label>
          <label>Decimals<input type="number" min="0" max="10" [value]="w.options.decimals" (change)="option('decimals', number($event) ?? undefined)" /></label>
        </div>
        <div class="pair">
          <label>Limit<input type="number" step="any" [value]="w.options.high" (change)="option('high', number($event) ?? undefined)" /></label>
          <label>Warn from<input type="number" step="any" [value]="w.options.alert" (change)="option('alert', number($event) ?? undefined)" /></label>
        </div>
        <small>With a limit, the figure is also shown as a bar.</small>
      }
      @if (w.type === 'CHART' || w.type === 'GRID') {
        <label>When a value is clicked<select (change)="option('click', $any($event.target).value || undefined)">
          <option value="">Do nothing</option>
          <option value="filter" [selected]="w.options.click === 'filter'">Filter the other results on the page</option>
          <option value="input" [selected]="w.options.click === 'input'">Fill in an input</option></select></label>
        @if (w.options.click && w.type === 'GRID') {
          <label>Column to click<input type="text" list="columns" [value]="w.options.clickColumn ?? ''" (change)="option('clickColumn', $any($event.target).value || undefined)" /></label>
        }
        @if (w.options.click === 'filter') { <small>This applies to every result that has a column of the same name.</small> }
        @if (w.options.click === 'input') {
          <label>Input to fill in<select (change)="option('clickInput', $any($event.target).value || undefined)">
            <option value="">Choose…</option>
            @for (name of fillable(); track name) { <option [value]="name" [selected]="name === w.options.clickInput">{{ name }}</option> }</select></label>
          <label class="check"><input type="checkbox" [checked]="w.options.clickRun" (change)="option('clickRun', $any($event.target).checked)" />Run again straight away</label>
        }
      }
      <fieldset class="where"><legend>Where it is</legend>
        <label>Placed in<select (change)="place($any($event.target).value)">
          @for (p of places(); track p.id) { <option [value]="p.id" [selected]="p.id === (w.parent ?? '') + '/' + w.tab">{{ p.name }}</option> }
          <option value="new">A new section</option></select></label>
        <div class="widths" role="group" aria-label="Width">@for (width of widths; track width.w) {
          <button type="button" [attr.aria-pressed]="w.w === width.w" [title]="width.name" (click)="resize(width.w)">{{ width.sign }}</button> }</div>
      </fieldset>
      <button mat-stroked-button type="button" class="remove" (click)="design.remove(w.id)">Remove from page</button>
    } @else { <p class="muted">{{ design.locked() ? 'Select an item on the page to see its settings.' : 'Select an item on the page to change it, or add one from the left.' }}</p> }
  `,
  styles: `
    :host { display: flex; flex-direction: column; gap: 10px; }
    h2, h3 { margin: 0; } h3 { font: var(--mat-sys-title-small); }
    label { display: flex; flex-direction: column; gap: 4px; font: var(--mat-sys-label-medium); }
    .check { flex-direction: row; align-items: center; font: var(--mat-sys-body-medium); }
    input:not([type='checkbox']), select, textarea { width: 100%; min-width: 0; box-sizing: border-box; padding: 6px 8px; font: var(--mat-sys-body-medium); color: inherit; background: var(--mat-sys-surface-container-lowest); border: 1px solid var(--mat-sys-outline); border-radius: 4px; }
    .where { margin-top: 8px; } .widths { display: flex; gap: 4px; } .widths button, .tab button { min-width: 30px; height: 30px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 4px; color: inherit; background: var(--mat-sys-surface-container-lowest); font: inherit; cursor: pointer; } .widths button { flex: 1; } button:disabled { opacity: 0.4; }
    .widths [aria-pressed='true'] { border-color: var(--mat-sys-primary); background: var(--mat-sys-secondary-container); } .tab { display: flex; gap: 4px; }
    small { color: var(--mat-sys-on-surface-variant); }
    fieldset { display: flex; flex-direction: column; gap: 8px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 6px; margin: 0; min-width: 0; }
    .pair { display: flex; gap: 8px; } .pair label { flex: 1; min-width: 0; }
    .remove { margin-top: 8px; }
  `,
})
export class Settings {
  protected readonly design = inject(DesignState);
  private readonly api = inject(Api);
  /** A finished run of this tool, used to find out which columns each step returns. */
  readonly runId = input<string | null>(null);

  protected readonly types: { type: InputType; name: string }[] = [
    { type: 'TEXT', name: 'Text' }, { type: 'INTEGER', name: 'Whole number' }, { type: 'DECIMAL', name: 'Decimal number' },
    { type: 'DATE', name: 'Date' }, { type: 'BOOLEAN', name: 'Yes or no' },
  ];
  protected readonly columnTypes = this.types;
  protected readonly kinds: { kind: ChartKind; name: string }[] = [
    { kind: 'bar', name: 'Bars' }, { kind: 'line', name: 'Lines' }, { kind: 'area', name: 'Areas' }, { kind: 'pie', name: 'Ring' }, { kind: 'scatter', name: 'Scatter' },
    { kind: 'waterfall', name: 'Waterfall' }, { kind: 'treemap', name: 'Treemap' }, { kind: 'heatmap', name: 'Heatmap' }, { kind: 'pivot', name: 'Pivot table' },
  ];
  protected readonly calculations: { id: Calculation; name: string }[] = [
    { id: 'SUM', name: 'Total' }, { id: 'AVERAGE', name: 'Average' }, { id: 'MIN', name: 'Lowest' }, { id: 'MAX', name: 'Highest' },
    { id: 'COUNT', name: 'Number of values' }, { id: 'DISTINCT', name: 'Number of different values' },
  ];

  protected readonly spec = computed(() => this.design.inputs().find((i) => i.name === this.design.selected()?.input));
  /** The steps that the selected item can show. */
  protected readonly sources = computed(() => (this.design.definition()?.steps ?? []).filter((s) => givesRows(s) !== (this.design.selected()?.type === 'DOWNLOAD')));
  private readonly allLists = resource({ loader: () => this.api.tools('LIST') });
  protected readonly lists = computed(() => (this.allLists.hasValue() ? this.allLists.value().map((l) => l.name) : []));
  protected readonly rowSources = computed(() => this.design.inputs().filter((i) => i.multiple && i.type !== 'TABLE').map((i) => i.name));
  protected readonly fillable = computed(() => this.design.inputs().filter((i) => i.type !== 'TABLE').map((i) => i.name));
  protected readonly narrowers = computed(() => this.design.inputs().filter((i) => i.list && i.name !== this.spec()?.name && i.parent !== this.spec()?.name).map((i) => i.name));
  private readonly sample = resource({
    params: () => {
      const [run, step] = [this.runId(), this.design.selected()?.step];
      return run && step && this.design.selected()?.type !== 'DOWNLOAD' ? { run, step } : undefined;
    },
    loader: ({ params }) => this.api.rows(params.run, params.step, { offset: 0, limit: 1, sort: null, descending: false, search: '' }),
  });
  protected readonly columns = computed<Column[]>(() => (this.sample.hasValue() ? this.sample.value().columns : []));
  /** A list was made here, so that others can offer it too. */
  readonly listed = output();

  /** The ways to show what the field holds. */
  protected readonly looks = computed<{ id: NonNullable<WidgetOptions['display']> | ''; name: string }[]>(() => {
    const spec = this.spec();
    if (!spec || spec.type === 'DATE' || spec.type === 'TABLE') {
      return [];
    }
    if (spec.type === 'BOOLEAN') {
      return [{ id: '', name: 'Dropdown with Yes and No' }, { id: 'checkbox', name: 'Checkbox' }, { id: 'switch', name: 'Switch' }];
    }
    const lists = [{ id: 'dropdown' as const, name: 'Dropdown' }, { id: 'buttons' as const, name: spec.multiple ? 'Checkbox list' : 'Radio buttons' }, { id: 'segments' as const, name: 'Button group' }];
    if (spec.list) {
      return this.design.selected()?.options.display ? lists : [{ id: '', name: 'Dropdown' }, ...lists.slice(1)];
    }
    const number = spec.type !== 'TEXT' && !spec.multiple ? [{ id: 'slider' as const, name: 'Slider' }, { id: 'stepper' as const, name: 'Number with − and +' }] : [];
    return [{ id: '', name: spec.type === 'TEXT' ? 'Text box' : 'Number box' }, ...(spec.type === 'TEXT' ? [{ id: 'area' as const, name: spec.multiple ? 'Box to paste a list in' : 'Long text' }] : []), ...number, ...lists];
  });
  protected readonly textLooks = [{ id: '', name: 'Plain' }, { id: 'note', name: 'Note' }, { id: 'warning', name: 'Warning' }, { id: 'line', name: 'Dividing line' }];

  protected acrossName(kind: ChartKind | undefined): string {
    return { pie: 'Slices', scatter: 'Across (number)', treemap: 'Areas', heatmap: 'Rows', pivot: 'Rows', waterfall: 'Changes by', bar: 'Across', line: 'Across', area: 'Across' }[kind ?? 'bar'];
  }

  protected severalValues(kind: ChartKind | undefined): boolean {
    return ['bar', 'line', 'area', 'pivot'].includes(kind ?? 'bar');
  }

  protected look(display: string): void {
    const spec = this.spec();
    this.option('display', (display || undefined) as WidgetOptions['display']);
    if (spec && display === 'slider') {
      // A slider needs two ends.
      this.design.updateInput(spec.name, (i) => Object.assign(i, { min: i.min ?? 0, max: i.max ?? 100 }), `${this.design.selectedId()} display`);
    }
  }

  protected useList(name: string): void {
    this.allLists.reload();
    this.edit('list', name);
    this.listed.emit();
  }

  protected readonly kindName = kindName;
  protected readonly widths = [{ w: 12, sign: '1', name: 'Full width' }, { w: 8, sign: '⅔', name: 'Two thirds' }, { w: 6, sign: '½', name: 'Half' }, { w: 4, sign: '⅓', name: 'A third' }, { w: 3, sign: '¼', name: 'A quarter' }];
  /** The page, and every section and tab that the selected item can go into. */
  protected readonly places = computed(() => {
    const [id, widgets] = [this.design.selectedId() ?? '', this.design.widgets()];
    const own = family(widgets, id);
    return [{ id: '/0', name: 'The page' }, ...widgets.filter((w) => isContainer(w) && !own.has(w.id)).flatMap((w) => (w.type === 'PANEL' ? [{ id: `${w.id}/0`, name: `Section: ${w.title || w.id}` }]
      : (w.options.tabs ?? []).map((name, i) => ({ id: `${w.id}/${i}`, name: `Tab: ${name}` }))))];
  });

  protected place(to: string): void {
    const id = this.design.selectedId();
    if (id && to === 'new') {
      this.design.wrap(id);
    } else if (id) {
      const [parent, tab] = to.split('/');
      this.design.moveInto(id, { parent: parent || null, tab: Number(tab) });
    }
  }

  protected resize(width: number): void {
    const w = this.design.selected();
    if (w) {
      this.design.place(w.id, { x: Math.min(w.x, 12 - width), y: w.y, w: width, h: w.h });
    }
  }

  protected number(event: Event): number | null {
    const text = (event.target as HTMLInputElement).value;
    return text === '' ? null : Number(text);
  }

  private updateWidget(key: string, edit: (w: Widget) => void): void {
    const id = this.design.selectedId();
    if (id) {
      this.design.update(id, edit, `${id} ${key}`);
    }
  }

  protected title(title: string): void {
    this.updateWidget('title', (w) => (w.title = title || null));
  }

  protected setStep(step: string): void {
    this.updateWidget('step', (w) => (w.step = step || null));
  }

  protected option<K extends keyof WidgetOptions>(key: K, value: WidgetOptions[K]): void {
    this.updateWidget(key, (w) => {
      // Settings without a value are left out when the design is saved.
      w.options[key] = value;
    });
  }

  private changeTabs(edit: (tabs: { name: string; from: number }[]) => void, key: string | null = null): void {
    const w = this.design.selected();
    if (w) {
      const tabs = (w.options.tabs ?? []).map((name, from) => ({ name, from }));
      edit(tabs);
      this.design.setTabs(w.id, tabs.map((t) => t.name), tabs.map((t) => t.from), key);
    }
  }

  protected addTab(): void {
    this.changeTabs((tabs) => tabs.push({ name: `Tab ${tabs.length + 1}`, from: -1 }));
  }

  protected renameTab(index: number, name: string): void {
    this.changeTabs((tabs) => tabs.splice(index, 1, { name: name.trim() || `Tab ${index + 1}`, from: index }));
  }

  protected moveTab(index: number, by: number): void {
    this.changeTabs((tabs) => tabs.splice(index + by, 0, ...tabs.splice(index, 1)));
  }

  protected removeTab(index: number): void {
    this.changeTabs((tabs) => tabs.splice(index, 1));
  }

  protected setValue(index: number, column: string): void {
    const values = [...(this.design.selected()?.options.y ?? [])];
    values[index] = column.trim();
    this.option('y', values.filter(Boolean));
  }

  protected edit<K extends keyof InputSpec>(key: K, value: InputSpec[K]): void {
    const name = this.spec()?.name;
    if (name) {
      this.design.updateInput(name, (i) => {
        i[key] = value;
        if (key === 'list' || key === 'multiple' || key === 'type') {
          i.parent = i.list || i.type === 'TABLE' ? i.parent : null;
          i.initial = i.list && (i.multiple || i.initial !== 'ALL') ? i.initial : null;
          i.multiple = i.multiple && i.type !== 'BOOLEAN';
          i.list = i.type === 'BOOLEAN' ? null : i.list;
        }
      }, `${name} ${key}`);
    }
  }

  protected rename(box: HTMLInputElement): void {
    const name = this.spec()?.name;
    const wanted = box.value.trim();
    if (name && wanted !== name) {
      if (NAME.test(wanted) && !this.design.inputs().some((i) => i.name === wanted)) {
        this.design.renameInput(name, wanted);
      } else {
        box.value = name;
      }
    }
  }

  protected editColumn<K extends keyof TableColumn>(index: number, key: K, value: TableColumn[K]): void {
    this.columnsOf(`column ${index} ${key}`, (columns) => {
      const column = columns[index];
      if (column) {
        column[key] = value;
      }
    });
  }

  protected addColumn(): void {
    this.columnsOf(null, (columns) => columns.push({ name: `column${columns.length + 1}`, label: null, type: 'DECIMAL', defaultValue: null, min: null, max: null }));
  }

  protected removeColumn(index: number): void {
    this.columnsOf(null, (columns) => columns.splice(index, 1));
  }

  private columnsOf(key: string | null, edit: (columns: TableColumn[]) => void): void {
    const name = this.spec()?.name;
    if (name) {
      this.design.updateInput(name, (i) => edit(i.columns), key && `${name} ${key}`);
    }
  }
}
