// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject, input } from '@angular/core';
import { InputSpec, InputValue, TableRow, Widget } from '../core/models';
import { ChoicePicker } from './choice-picker';
import { DatePicker } from './date-picker';
import { NumberBox } from './number-box';
import { TableInput } from './table-input';
import { ToolState } from './tool-state';

/** Shows the right kind of field for an input. */
@Component({
  selector: 'app-input-field',
  imports: [ChoicePicker, DatePicker, NumberBox, TableInput],
  template: `
    @if (spec(); as spec) {
      @if (display() === 'checkbox' || display() === 'switch') {
        <label class="tick"><input type="checkbox" [class.switch]="display() === 'switch'" [attr.role]="display() === 'switch' ? 'switch' : null" [checked]="text() === 'true'" (change)="set($any($event.target).checked ? 'true' : 'false')" /><span>{{ label() }}</span></label>
      } @else {
        <span class="label" [title]="spec.help ?? ''">{{ label() }}@if (spec.required && spec.type !== 'TABLE') { <span aria-hidden="true"> *</span> }</span>
      }
      @if (spec.type === 'TABLE') {
        <app-table-input class="grow" [spec]="spec" [rows]="rows()" [label]="label()" [parentLabel]="parentLabel()" [labels]="rowLabel" (changed)="set($event)" />
      } @else if (spec.type === 'DATE') {
        <app-date-picker [dates]="spec.list ? dates() : null" [value]="many()" [multiple]="spec.multiple" [label]="label()" (changed)="choose($event)" />
      } @else if (display() === 'buttons' && spec.list) {
        <div class="grow buttons" [attr.role]="spec.multiple ? 'group' : 'radiogroup'" [attr.aria-label]="label()">
          @for (c of choices(); track c.value) {
            <label class="tick"><input [type]="spec.multiple ? 'checkbox' : 'radio'" [name]="widget().id" [checked]="many().includes(c.value)" (change)="tick(c.value, $any($event.target).checked)" /><span>{{ c.label || c.value }}</span></label>
          }
        </div>
      } @else if (display() === 'segments' && spec.list) {
        <div class="segments" [attr.role]="spec.multiple ? 'group' : 'radiogroup'" [attr.aria-label]="label()">
          @for (c of choices(); track c.value) {
            <label><input [type]="spec.multiple ? 'checkbox' : 'radio'" [name]="widget().id" [checked]="many().includes(c.value)" (change)="tick(c.value, $any($event.target).checked)" /><span>{{ c.label || c.value }}</span></label>
          }
        </div>
      } @else if (display() === 'none') {
        <span class="box none">No choices yet</span>
      } @else if (spec.list) {
        <app-choice-picker [items]="choices()" [value]="many()" [multiple]="spec.multiple" [label]="label()" (changed)="choose($event)" />
      } @else if (spec.type === 'BOOLEAN') {
        @if (display() !== 'checkbox' && display() !== 'switch') {
        <select class="box" [attr.aria-label]="label()" [value]="text()" (change)="set($any($event.target).value)">
          <option value="" [selected]="text() === ''">Choose…</option>
          <option value="true" [selected]="text() === 'true'">Yes</option>
          <option value="false" [selected]="text() === 'false'">No</option>
        </select>
        }
      } @else if (display() === 'area') {
        <textarea class="box area" [attr.aria-label]="label()" [placeholder]="spec.multiple ? 'One on each line' : ''" [value]="many().join('\n')" (change)="spec.multiple ? split($any($event.target).value) : set($any($event.target).value)"></textarea>
        @if (spec.multiple && many().length) { <span class="muted note">{{ many().length }} values</span> }
      } @else if (display() === 'stepper') {
        <span class="stepper"><button type="button" [attr.aria-label]="'Less ' + label()" (click)="step(-1)">−</button>
          <input class="box" type="number" [step]="spec.type === 'INTEGER' ? 1 : 'any'" [min]="spec.min" [max]="spec.max" [attr.aria-label]="label()" [appNumber]="text()" [unfinished]="unfinished()" (numberChange)="number($event)" />
          <button type="button" [attr.aria-label]="'More ' + label()" (click)="step(1)">+</button></span>
      } @else if (spec.multiple) {
        <input class="box" type="text" [attr.aria-label]="label()" placeholder="Separate values with commas" [value]="many().join(', ')" (change)="split($any($event.target).value)" />
      } @else if (display() === 'slider') {
        <span class="slider"><input type="range" [attr.aria-label]="label()" [min]="spec.min" [max]="spec.max" [step]="spec.type === 'INTEGER' ? 1 : 'any'" [value]="text() || spec.min"
          (input)="set($any($event.target).value)" /><output>{{ text() || '–' }}</output></span>
      } @else if (spec.type === 'TEXT') {
        <input class="box" type="text" [attr.aria-label]="label()" [value]="text()" (input)="set($any($event.target).value)" />
      } @else {
        <input class="box" type="number" [step]="spec.type === 'INTEGER' ? 1 : 'any'" [min]="spec.min" [max]="spec.max" [attr.aria-label]="label()" [appNumber]="text()" [unfinished]="unfinished()" (numberChange)="number($event)" />
      }
      @if (unfinished()) { <span class="error note" role="alert">This is not a number yet</span> }
      @else if (status()?.problem; as problem) { <span class="error note" role="alert">{{ problem }}</span> }
      @else if (status()?.loading && !status()?.items?.length) { <span class="muted note">Loading choices…</span> }
      @else if (spec.help) { <span class="muted note">{{ spec.help }}</span> }
    } @else { <span class="muted">Choose an input for this field</span> }
  `,
  styles: `
    :host { display: flex; flex-direction: column; gap: 4px; height: 100%; min-width: 0; }
    .label { font: var(--mat-sys-label-large); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .grow { flex: 1; min-height: 0; }
    .box { height: 40px; width: 100%; box-sizing: border-box; padding: 0 12px; font: inherit; color: inherit; background: var(--mat-sys-surface-container-lowest); border: 1px solid var(--mat-sys-outline); border-radius: 4px; }
    .box:disabled { color: var(--mat-sys-on-surface-variant); background: transparent; border-color: var(--mat-sys-outline-variant); }
    .box:focus-visible { outline: 2px solid var(--mat-sys-primary); }
    .tick { display: flex; align-items: center; gap: 8px; min-height: 32px; } .tick input { flex: none; width: 18px; height: 18px; margin: 0; accent-color: var(--mat-sys-primary); }
    .switch { appearance: none; width: 36px !important; height: 20px !important; border-radius: 10px; cursor: pointer; background: var(--mat-sys-outline); transition: background 0.15s; }
    .switch::after { content: ''; display: block; width: 14px; height: 14px; margin: 3px; border-radius: 50%; background: var(--mat-sys-surface-container-lowest); transition: transform 0.15s; }
    .switch:checked { background: var(--mat-sys-primary); } .switch:checked::after { transform: translateX(16px); } .switch:focus-visible { outline: 2px solid var(--mat-sys-primary); outline-offset: 2px; }
    @media (prefers-reduced-motion: reduce) { .switch, .switch::after { transition: none; } }
    .segments { display: flex; min-height: 40px; overflow: auto; } .segments label { position: relative; flex: 1; min-width: max-content; } .segments input { position: absolute; inset: 0; width: 100%; height: 100%; margin: 0; opacity: 0; cursor: pointer; }
    .segments span { display: flex; align-items: center; justify-content: center; height: 38px; padding: 0 12px; margin-left: -1px; border: 1px solid var(--mat-sys-outline); background: var(--mat-sys-surface-container-lowest); }
    .segments label:first-child span { margin-left: 0; border-radius: 4px 0 0 4px; } .segments label:last-child span { border-radius: 0 4px 4px 0; }
    .segments :checked + span { font-weight: 600; color: var(--mat-sys-on-secondary-container); background: var(--mat-sys-secondary-container); } .segments :focus-visible + span { outline: 2px solid var(--mat-sys-primary); outline-offset: -2px; }
    .area { flex: 1; height: auto; min-height: 40px; padding: 8px 12px; resize: none; }
    .stepper { display: flex; gap: 4px; } .stepper .box { flex: 1; min-width: 0; text-align: center; } .stepper button { flex: none; width: 40px; height: 40px; border: 1px solid var(--mat-sys-outline); border-radius: 4px; font: 18px/1 sans-serif; color: inherit; background: var(--mat-sys-surface-container-lowest); cursor: pointer; }
    .buttons { overflow: auto; } .none { display: flex; align-items: center; color: var(--mat-sys-on-surface-variant); border-style: dashed; }
    .slider { display: flex; align-items: center; gap: 8px; height: 40px; }
    .slider input { flex: 1; min-width: 0; accent-color: var(--mat-sys-primary); }
    output { min-width: 40px; text-align: right; font-variant-numeric: tabular-nums; }
    .note { font: var(--mat-sys-body-small); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  `,
})
export class InputField {
  private readonly state = inject(ToolState);
  readonly widget = input.required<Widget>();
  protected readonly spec = computed(() => this.state.input(this.widget().input));
  /** How the field can look, given what it holds. */
  protected readonly display = computed(() => {
    const [spec, wanted] = [this.spec(), this.widget().options.display];
    switch (wanted) {
      case 'slider': return spec?.min !== null && spec?.max !== null && !spec?.multiple ? wanted : null;
      case 'stepper': return spec && ['INTEGER', 'DECIMAL'].includes(spec.type) && !spec.multiple && !spec.list ? wanted : null;
      case 'area': return spec?.type === 'TEXT' && !spec.list ? wanted : null;
      case 'checkbox': case 'switch': return spec?.type === 'BOOLEAN' ? wanted : null;
      case 'dropdown': case 'buttons': case 'segments': return spec?.list || spec?.type === 'BOOLEAN' || spec?.type === 'DATE' ? wanted : 'none';
      default: return null;
    }
  });
  protected readonly label = computed(() => this.widget().title || this.spec()?.label || this.spec()?.name || '');
  private readonly value = computed<InputValue>(() => this.state.values()[this.spec()?.name ?? ''] ?? '');
  protected readonly text = computed(() => (typeof this.value() === 'string' ? (this.value() as string) : ''));
  protected readonly many = computed(() => (typeof this.value() === 'string' ? [this.text()].filter(Boolean) : (this.value() as string[])));
  protected readonly rows = computed(() => (Array.isArray(this.value()) ? (this.value() as TableRow[]) : []));
  protected readonly status = computed(() => this.withSpec((s) => this.state.listStatus(s)));
  protected readonly choices = computed(() => this.withSpec((s) => this.state.choices(s)) ?? []);
  protected readonly dates = computed(() => this.choices().map((c) => c.value));
  private readonly parent = computed(() => this.state.input(this.spec()?.parent ?? null));
  protected readonly parentLabel = computed(() => this.parent()?.label || this.parent()?.name || 'the related field');
  protected readonly rowLabel = (key: string) => this.state.label(this.parent(), key);

  private withSpec<T>(read: (spec: InputSpec) => T): T | undefined {
    const spec = this.spec();
    return spec && read(spec);
  }

  protected set(value: InputValue): void {
    this.withSpec((s) => this.state.set(s.name, value));
  }

  protected readonly unfinished = computed(() => this.state.unfinished().has(this.spec()?.name ?? ''));

  protected number(typed: string | null): void {
    this.withSpec((s) => this.state.set(s.name, typed ?? '', typed === null));
  }

  protected choose(values: string[]): void {
    this.withSpec((s) => this.state.set(s.name, s.multiple ? values : (values[0] ?? '')));
  }

  /** Adds to a number, or takes from it, without going past its limits. */
  protected step(by: number): void {
    const { min, max } = this.spec() ?? { min: null, max: null };
    const next = Number(this.text() || (min ?? 0)) + (this.text() ? by : 0);
    this.set(String(Number(Math.min(max ?? Infinity, Math.max(min ?? -Infinity, next)).toFixed(10))));
  }

  protected tick(value: string, on: boolean): void {
    this.choose(this.spec()?.multiple ? this.choices().map((c) => c.value).filter((v) => (v === value ? on : this.many().includes(v))) : [value]);
  }

  protected split(text: string): void {
    this.set([...new Set(text.split(/[\n\t,;]/))].map((v) => v.trim()).filter(Boolean));
  }
}
