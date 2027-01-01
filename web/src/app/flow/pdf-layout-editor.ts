// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject, input, signal } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { Column, PdfBlock, PdfBlockType, PdfChart, PdfColumn, PdfLayout, StepSpec } from '../core/models';
import { FlowState } from './flow-state';
import { newBlock, plainColumn } from './pdf-blocks';

const KINDS: { type: PdfBlockType; name: string }[] = [
  { type: 'HEADING', name: 'Heading' }, { type: 'SUBHEADING', name: 'Smaller heading' }, { type: 'TEXT', name: 'Text' }, { type: 'FIGURES', name: 'Key figures' },
  { type: 'TABLE', name: 'Table' }, { type: 'CHART', name: 'Chart' }, { type: 'PAGE_BREAK', name: 'New page' },
];
const NUMBERS = new Set(['LONG', 'DOUBLE', 'DECIMAL']);

/** Designs a PDF as a list of parts, from top to bottom. */
@Component({
  selector: 'app-pdf-layout-editor',
  imports: [MatButton],
  template: `
    @let l = layout();
    <fieldset [disabled]="readOnly()">
      <div class="paper">
        <label>Paper<select (change)="edit(set('paper', $any($event.target).value))">
          <option value="A4" [selected]="l.paper === 'A4'">A4</option><option value="LETTER" [selected]="l.paper === 'LETTER'">US Letter</option></select></label>
        <label class="check"><input type="checkbox" [checked]="l.landscape" (change)="edit(set('landscape', $any($event.target).checked))" />On its side</label>
        <label class="wide">Top of every page<input type="text" [value]="l.header ?? ''" (input)="edit(set('header', $any($event.target).value), 'header')" /></label>
        <label class="wide">Bottom of every page, beside the page number<input type="text" [value]="l.footer ?? ''" (input)="edit(set('footer', $any($event.target).value), 'footer')" /></label>
      </div>
      <ol>
        @for (block of l.blocks; track $index; let i = $index) {
          <li [class.open]="i === opened()">
            <div class="head">
              <button type="button" class="name" [attr.aria-expanded]="i === opened()" (click)="opened.set(i === opened() ? -1 : i)">
                <strong>{{ nameOf(block.type) }}</strong>&ngsp;<span class="muted">{{ summary(block) }}</span></button>
              @if (!readOnly()) {
                <button type="button" class="icon" [disabled]="i === 0" [attr.aria-label]="'Move part ' + (i + 1) + ' up'" (click)="move(i, -1)">↑</button>
                <button type="button" class="icon" [disabled]="i === l.blocks.length - 1" [attr.aria-label]="'Move part ' + (i + 1) + ' down'" (click)="move(i, 1)">↓</button>
                <button type="button" class="icon" [attr.aria-label]="'Remove part ' + (i + 1)" (click)="remove(i)">×</button>
              }
            </div>
            @if (i === opened() && block.type !== 'PAGE_BREAK') {
              <div class="settings">
                @if (block.type === 'TEXT') {
                  <label>Text<textarea rows="4" [value]="block.text ?? ''" (input)="part(i, setText($any($event.target).value), 'text')"></textarea></label>
                } @else if (block.type !== 'FIGURES') {
                  <label>{{ block.type === 'TABLE' || block.type === 'CHART' ? 'Title' : 'Text' }}<input type="text" [value]="block.text ?? ''" (input)="part(i, setText($any($event.target).value), 'text')" /></label>
                }
                @if (block.type === 'FIGURES') {
                  @for (figure of block.figures; track $index; let f = $index) {
                    <div class="line">
                      <label>Name<input type="text" [value]="figure.label" (input)="part(i, setFigure(f, 'label', $any($event.target).value), 'figure ' + f)" /></label>
                      <label class="grow">Figure<input type="text" [value]="figure.text" (input)="part(i, setFigure(f, 'text', $any($event.target).value), 'figure ' + f + ' text')" /></label>
                      <button type="button" class="icon" [attr.aria-label]="'Remove figure ' + (f + 1)" (click)="part(i, dropFigure(f))">×</button>
                    </div>
                  }
                  <button mat-button type="button" (click)="part(i, addFigure)">Add a figure</button>
                }
                @if (block.type === 'TABLE' || block.type === 'CHART') {
                  <label>Rows of<select (change)="choose(i, $any($event.target).value)">
                    @if (!block.step) { <option value="" selected>Choose a step</option> }
                    @for (id of sources(); track id) { <option [value]="id" [selected]="id === block.step">{{ id }}</option> }</select></label>
                }
                @if (block.type === 'TABLE') {
                  @if (block.columns.length) {
                    <div class="table-scroll"><table class="data"><thead><tr><th scope="col">Column</th><th scope="col">Heading</th><th scope="col">Format</th><th scope="col">Total</th><th scope="col"><span class="hidden">Actions</span></th></tr></thead>
                      <tbody>
                        @for (column of block.columns; track $index; let c = $index) {
                          <tr>
                            <td><input type="text" [attr.list]="'columns-' + i" [attr.aria-label]="'Column ' + (c + 1)" [value]="column.name" (change)="part(i, setColumn(c, 'name', $any($event.target).value.trim()))" /></td>
                            <td><input type="text" [attr.aria-label]="'Heading of ' + column.name" [placeholder]="column.name" [value]="column.label ?? ''" (input)="part(i, setColumn(c, 'label', $any($event.target).value || null), 'heading ' + c)" /></td>
                            <td><input type="text" list="pdf-formats" [attr.aria-label]="'Format of ' + column.name" placeholder="As it is" [value]="column.format ?? ''" (input)="part(i, setColumn(c, 'format', $any($event.target).value || null), 'format ' + c)" /></td>
                            <td><input type="checkbox" [attr.aria-label]="'Total of ' + column.name" [checked]="column.total" (change)="part(i, setColumn(c, 'total', $any($event.target).checked))" /></td>
                            <td class="actions"><button type="button" class="icon" [disabled]="c === 0" [attr.aria-label]="'Move ' + column.name + ' left'" (click)="part(i, moveColumn(c))">↑</button>
                              <button type="button" class="icon" [attr.aria-label]="'Remove ' + column.name" (click)="part(i, dropColumn(c))">×</button></td>
                          </tr>
                        }
                      </tbody></table></div>
                    <button mat-button type="button" (click)="part(i, addColumn)">Add a column</button>
                  } @else {
                    <p class="muted">It shows every column. <button mat-button type="button" (click)="part(i, listColumns)">Choose columns and formats</button></p>
                  }
                }
                @if (block.type === 'CHART' && block.chart; as chart) {
                  <div class="line">
                    <label>Kind<select (change)="part(i, setChart('kind', $any($event.target).value))">
                      <option value="BAR" [selected]="chart.kind === 'BAR'">Bars</option><option value="LINE" [selected]="chart.kind === 'LINE'">Lines</option></select></label>
                    <label class="grow">Along the axis<input type="text" [attr.list]="'columns-' + i" [value]="chart.x" (change)="part(i, setChart('x', $any($event.target).value.trim()))" /></label>
                    @if (!numbers(block.step).length) {
                      <label class="grow">Values, with commas between columns<input type="text" [value]="chart.y.join(', ')" (change)="part(i, setChart('y', split($any($event.target).value)))" /></label>
                    }
                  </div>
                  @if (numbers(block.step).length) {
                    <div class="line" role="group" aria-label="Values"><span class="values">Values</span>
                      @for (name of offered(block); track name) {
                        <label class="check"><input type="checkbox" [checked]="chart.y.includes(name)" (change)="part(i, setValue(name, $any($event.target).checked))" />{{ name }}</label>
                      }</div>
                  }
                  @if (chart.kind === 'BAR') {
                    <label class="check"><input type="checkbox" [checked]="chart.horizontal" (change)="part(i, setChart('horizontal', $any($event.target).checked))" />Bars from left to right, which suits long names</label>
                  }
                }
                @if (block.step && !names(block.step).length && !readOnly()) { <p class="muted small">Its columns are offered here once {{ block.step }} has run. Until then, type their names.</p> }
                <datalist [id]="'columns-' + i">@for (name of names(block.step); track name) { <option [value]="name"></option> }</datalist>
              </div>
            }
          </li>
        } @empty { <li class="muted">Nothing yet. Add the first part below.</li> }
      </ol>
    </fieldset>
    <datalist id="pdf-formats">@for (f of formats; track f) { <option [value]="f"></option> }</datalist>
    @if (!readOnly()) {
      <div class="add"><span class="muted">Add</span>@for (kind of kinds; track kind.type) { <button mat-stroked-button type="button" (click)="add(kind.type)">{{ kind.name }}</button> }</div>
    }
  `,
  styles: `
    :host { display: block; }
    fieldset { border: 0; margin: 0; padding: 0; min-width: 0; }
    .paper, .line, .add { display: flex; flex-wrap: wrap; gap: 8px 12px; align-items: end; }
    label { display: flex; flex-direction: column; gap: 4px; font: var(--mat-sys-label-medium); min-width: 0; }
    .wide { flex: 1 1 220px; } .grow { flex: 1 1 160px; }
    .check { flex-direction: row; align-items: center; gap: 6px; font: var(--mat-sys-body-medium); padding: 6px 0; }
    input[type='text'], select, textarea { width: 100%; min-width: 0; box-sizing: border-box; padding: 6px 8px; font: var(--mat-sys-body-medium); color: inherit; background: var(--mat-sys-surface-container-lowest); border: 1px solid var(--mat-sys-outline); border-radius: 4px; }
    ol { list-style: none; margin: 12px 0; padding: 0; display: flex; flex-direction: column; gap: 6px; }
    li { border: 1px solid var(--mat-sys-outline-variant); border-radius: 8px; padding: 4px 8px 4px 12px; }
    .open { border-color: var(--mat-sys-primary); }
    .head { display: flex; align-items: center; gap: 4px; }
    .name { all: unset; cursor: pointer; flex: 1; min-width: 0; padding: 6px 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .name:focus-visible, .icon:focus-visible { outline: 2px solid var(--mat-sys-primary); border-radius: 4px; }
    .icon { all: unset; cursor: pointer; width: 28px; height: 28px; text-align: center; font: 16px/28px sans-serif; border-radius: 50%; flex: none; }
    .icon:hover { background: var(--mat-sys-surface-container-high); } .icon:disabled { opacity: 0.3; cursor: default; background: none; }
    .settings { display: flex; flex-direction: column; gap: 10px; padding: 4px 4px 10px 0; } .settings > button { align-self: start; }
    .values { font: var(--mat-sys-label-medium); padding: 6px 0; } .settings p { margin: 0; } .small { font: var(--mat-sys-body-small); }
    td { padding: 4px; } td input[type='text'] { min-width: 110px; } .actions { white-space: nowrap; }
    .hidden { position: absolute; clip-path: inset(50%); width: 1px; height: 1px; overflow: hidden; }
    .add { align-items: center; gap: 8px; }
  `,
})
export class PdfLayoutEditor {
  private readonly flow = inject(FlowState);
  readonly step = input.required<StepSpec>();
  readonly layout = input.required<PdfLayout>();
  readonly readOnly = input(false);
  /** The columns of steps that were tested, by step. */
  readonly columns = input<Record<string, Column[]>>({});
  protected readonly opened = signal(0);
  protected readonly kinds = KINDS;
  protected readonly formats = ['#,##0', '#,##0.00', '0.0%', 'd MMM yyyy', 'yyyy-MM-dd'];
  /** Steps that are linked, or could be. Choosing one links it. */
  protected readonly sources = computed(() => this.flow.steps().map((s) => s.id).filter((id) => this.step().dependsOn.includes(id) || this.flow.canConnect(id, this.step().id)));

  protected nameOf(type: PdfBlockType): string {
    return KINDS.find((k) => k.type === type)?.name ?? type;
  }

  protected summary(block: PdfBlock): string {
    const text = block.type === 'FIGURES' ? block.figures.map((f) => f.label).join(', ') : (block.text ?? '');
    return block.step ? `${text || 'No title'}, from ${block.step}` : text;
  }

  protected names(step: string | null): string[] {
    return (this.columns()[step ?? ''] ?? []).map((c) => c.name);
  }

  protected numbers(step: string | null): string[] {
    return (this.columns()[step ?? ''] ?? []).filter((c) => NUMBERS.has(c.type)).map((c) => c.name);
  }

  /** Columns with numbers, and those that are chosen but no longer there, so that they can be taken out. */
  protected offered(block: PdfBlock): string[] {
    return [...new Set([...this.numbers(block.step), ...(block.chart?.y ?? [])])];
  }

  protected split(text: string): string[] {
    return text.split(',').map((name) => name.trim()).filter(Boolean);
  }

  protected edit(change: (layout: PdfLayout) => void, key?: string): void {
    this.flow.update(this.step().id, (s) => {
      if (s.layout) {
        change(s.layout);
      }
    }, key ? `layout ${this.step().id} ${key}` : null);
  }

  protected part(index: number, change: (block: PdfBlock) => void, key?: string): void {
    this.edit((l) => l.blocks.slice(index, index + 1).forEach(change), key && `${index} ${key}`);
  }

  protected set<K extends keyof PdfLayout>(key: K, value: PdfLayout[K]): (layout: PdfLayout) => void {
    return (layout) => (layout[key] = value);
  }

  protected setText(text: string): (block: PdfBlock) => void {
    return (block) => (block.text = text);
  }

  protected add(type: PdfBlockType): void {
    const at = this.opened() < 0 ? this.layout().blocks.length : Math.min(this.opened() + 1, this.layout().blocks.length);
    const step = this.step().dependsOn[0] ?? null;
    this.edit((l) => l.blocks.splice(at, 0, newBlock(type, step, this.columns()[step ?? ''] ?? [])));
    this.opened.set(at);
  }

  protected remove(index: number): void {
    this.edit((l) => l.blocks.splice(index, 1));
    this.opened.set(-1);
  }

  protected move(index: number, by: number): void {
    this.edit((l) => l.blocks.splice(index + by, 0, ...l.blocks.splice(index, 1)));
    this.opened.update((open) => (open === index ? index + by : open === index + by ? index : open));
  }

  /** Shows another step, whose columns are different. */
  protected choose(index: number, step: string): void {
    const type = this.layout().blocks[index]?.type;
    if (type && step) {
      this.flow.showInLayout(this.step().id, index, step, newBlock(type, step, this.columns()[step] ?? []));
    }
  }

  protected readonly listColumns = (block: PdfBlock): void => {
    const known = this.columns()[block.step ?? ''] ?? [];
    block.columns = known.length ? known.map(plainColumn) : [{ name: '', label: null, format: null, total: false }];
  };

  protected readonly addColumn = (block: PdfBlock): void => {
    const next = (this.columns()[block.step ?? ''] ?? []).find((c) => !block.columns.some((used) => used.name === c.name));
    block.columns.push(next ? plainColumn(next) : { name: '', label: null, format: null, total: false });
  };

  protected setColumn<K extends keyof PdfColumn>(index: number, key: K, value: PdfColumn[K]): (block: PdfBlock) => void {
    return (block) => block.columns.slice(index, index + 1).forEach((c) => (c[key] = value));
  }

  protected moveColumn(index: number): (block: PdfBlock) => void {
    return (block) => block.columns.splice(index - 1, 0, ...block.columns.splice(index, 1));
  }

  protected dropColumn(index: number): (block: PdfBlock) => void {
    return (block) => block.columns.splice(index, 1);
  }

  protected readonly addFigure = (block: PdfBlock): void => {
    block.figures.push({ label: 'Name', text: '' });
  };

  protected setFigure(index: number, key: 'label' | 'text', value: string): (block: PdfBlock) => void {
    return (block) => block.figures.slice(index, index + 1).forEach((f) => (f[key] = value));
  }

  protected dropFigure(index: number): (block: PdfBlock) => void {
    return (block) => block.figures.splice(index, 1);
  }

  protected setValue(name: string, chosen: boolean): (block: PdfBlock) => void {
    return (block) => {
      if (block.chart) {
        block.chart.y = chosen ? [...block.chart.y, name] : block.chart.y.filter((y) => y !== name);
      }
    };
  }

  protected setChart<K extends keyof PdfChart>(key: K, value: PdfChart[K]): (block: PdfBlock) => void {
    return (block) => {
      if (block.chart) {
        block.chart[key] = value;
      }
    };
  }
}
