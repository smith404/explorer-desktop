// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject, input, linkedSignal, signal } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { InputSpec } from '../core/models';
import { kindOf } from '../flow/step-types';
import { ToolState } from '../tool-ui/tool-state';
import { DesignState } from './design-state';
import { Reviewer } from './reviewer';
import { columnsIn, insertAt, mayBeEmpty, placeInSql, readings, recipes } from './snippets';

/** What a field turns into, where that goes, and a way to put it into a step without knowing the template language. */
@Component({
  selector: 'app-connect',
  imports: [MatButton],
  template: `
    @let spec = field();
    <section><h3>What it makes in the data</h3>
      <p>{{ shape() }}</p>
      <pre class="code">{{ made() }}</pre>
      @if (empty(); as text) { <p class="muted">{{ text }}</p> }
    </section>
    <section><h3>How a step reads it</h3>
      <dl>@for (r of ways(); track $index) { <div><dt>{{ r.where }}</dt><dd><code>{{ r.code }}</code>@if (r.note) { <span class="muted">{{ r.note }}</span> }</dd></div> }</dl>
    </section>
    <section><h3>Where it is used</h3>
      @if (reviewer.uses(spec.name); as uses) {
        @for (use of uses; track $index) {
          <button mat-button type="button" class="use" (click)="reviewer.show({ step: use.step, line: use.line || undefined })">{{ use.step }}{{ use.line ? ', line ' + use.line : '' }}</button>
        } @empty { <p class="muted">Nowhere yet, so choosing it changes nothing.</p> }
      }
    </section>
    @if (!readOnly()) {
      <section data-tour-id="connect-field"><h3>Use it in a step</h3>
        @if (steps().length) {
          <label>Step<select (change)="step.set($any($event.target).value)">
            @for (s of steps(); track s.id) { <option [value]="s.id" [selected]="s.id === step()">{{ s.id }} ({{ kind(s.type).label }})</option> }</select></label>
          <label>What should it do?<select (change)="recipeId.set($any($event.target).value)">
            @for (r of options(); track r.id) { <option [value]="r.id" [selected]="r.id === recipe()?.id">{{ r.label }}</option> }</select></label>
          @if (recipe()?.column) {
            <label>Which column?<input type="text" list="step-columns" [value]="column()" (input)="column.set($any($event.target).value)" placeholder="Such as country" />
              <datalist id="step-columns">@for (c of columns(); track c) { <option [value]="c"></option> }</datalist></label>
          }
          @if (recipe()) {
            <pre class="code" aria-label="What is added">{{ text() }}</pre>
            <button mat-flat-button type="button" [disabled]="recipe()?.column && !column().trim()" (click)="put()">Put it in {{ step() }}</button>
          }
          @if (told()) { <p class="muted" role="status">{{ told() }}</p> }
        } @else { <p class="muted">Add a query below first. Then it can be connected here.</p> }
      </section>
    }
  `,
  styles: `
    :host { display: flex; flex-direction: column; gap: 16px; }
    section { display: flex; flex-direction: column; gap: 8px; } h3, p { margin: 0; } h3 { font: var(--mat-sys-title-small); }
    pre.code { margin: 0; padding: 8px 10px; max-height: 160px; font-size: 12px; }
    label { display: flex; flex-direction: column; gap: 4px; font: var(--mat-sys-label-medium); }
    input, select { width: 100%; min-width: 0; box-sizing: border-box; padding: 6px 8px; font: var(--mat-sys-body-medium); color: inherit; background: var(--mat-sys-surface-container-lowest); border: 1px solid var(--mat-sys-outline); border-radius: 4px; }
    dl { margin: 0; display: flex; flex-direction: column; gap: 6px; } dl div { display: grid; grid-template-columns: 64px minmax(0, 1fr); gap: 8px; } dt { font: var(--mat-sys-label-medium); padding-top: 2px; }
    dd { margin: 0; display: flex; flex-wrap: wrap; gap: 0 8px; } dd code { padding: 0 4px; border-radius: 3px; background: color-mix(in srgb, #f9ab00 25%, transparent); overflow-wrap: anywhere; }
    .use, section > button { align-self: start; }
  `,
})
export class Connect {
  private readonly design = inject(DesignState);
  private readonly state = inject(ToolState);
  protected readonly reviewer = inject(Reviewer);
  readonly field = input.required<InputSpec>();
  readonly readOnly = input(false);
  protected readonly kind = kindOf;
  protected readonly ways = computed(() => readings(this.field()));
  private readonly name = computed(() => this.field().name);
  protected readonly steps = computed(() => this.reviewer.steps().filter((s) => recipes(this.field(), s).length));
  protected readonly step = linkedSignal(() => (this.steps().find((s) => s.id === this.reviewer.step()?.id) ?? this.steps()[0])?.id ?? '');
  protected readonly options = computed(() => {
    const step = this.steps().find((s) => s.id === this.step());
    return step ? recipes(this.field(), step) : [];
  });
  protected readonly recipeId = signal('');
  protected readonly recipe = computed(() => this.options().find((r) => r.id === this.recipeId()) ?? this.options()[0]);
  protected readonly column = linkedSignal({ source: this.name, computation: () => '' });
  protected readonly columns = computed(() => columnsIn(this.steps().find((s) => s.id === this.step())?.code ?? ''));
  protected readonly text = computed(() => this.recipe()?.make(this.column().trim() || 'column') ?? '');
  protected readonly told = linkedSignal({ source: this.name, computation: () => '' });

  protected readonly made = computed(() => `"${this.field().name}": ${JSON.stringify(this.state.values()[this.field().name] ?? null)}`);
  protected readonly shape = computed(() => {
    const spec = this.field();
    const kind = { TEXT: 'text', INTEGER: 'whole number', DECIMAL: 'number', DATE: 'date', BOOLEAN: 'true or false', TABLE: '' }[spec.type];
    return spec.type === 'TABLE' ? `A row for each value chosen in ${spec.parent ?? 'another field'}, with key and ${spec.columns.map((c) => c.name).join(', ')}.`
      : spec.multiple ? `A list of ${spec.type === 'TEXT' ? 'values' : `${kind}s`}.` : spec.type === 'BOOLEAN' ? 'True or false.' : `One ${kind === 'text' ? 'value' : kind}.`;
  });
  protected readonly empty = computed(() => (mayBeEmpty(this.field()) && this.field().type !== 'TABLE' ? `It is ${this.field().multiple ? 'an empty list' : 'empty'} when nothing is chosen, so queries need {% if ${this.field().name} %}. What is added below has it.` : ''));

  protected put(): void {
    const [recipe, step] = [this.recipe(), this.steps().find((s) => s.id === this.step())];
    if (!recipe || !step) {
      return;
    }
    const placed = recipe.place !== 'cursor' && step.type === 'SQL' ? placeInSql(step.code, this.text(), recipe.place) : null;
    const { code, from, to } = placed ?? insertAt(step.code, this.text(), this.reviewer.cursorIn(step.id) ?? step.code.length);
    this.design.setCode(step.id, code);
    this.column.set('');
    this.reviewer.show({ step: step.id, from, to });
    this.told.set(placed ? 'Added. It is selected in the query below.' : 'Added where the cursor was, and selected below. Check that it is in the right place.');
  }
}
