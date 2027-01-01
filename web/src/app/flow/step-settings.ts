// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, ElementRef, inject, input, linkedSignal, resource, viewChild } from '@angular/core';
import { MatFormField, MatHint, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { MatOption, MatSelect } from '@angular/material/select';
import { Api } from '../core/api';
import { InputValues, RunDetail, StepSpec } from '../core/models';
import { Tab, Tabs } from '../shared/tabs';
import { FlowState } from './flow-state';
import { QueryPreview } from './query-preview';
import { earlierResults } from './step-columns';
import { StepFields } from './step-fields';
import { StepResult } from './step-result';
import { isQuery, kindOf } from './step-types';

/** Common patterns, ready to be filled in. */
const BLOCKS = [
  { label: 'if', text: '{% if name %} … {% endif %}', hint: 'Include a part only when something is chosen' },
  { label: 'for', text: '{% for row in name %} {{ row.key }} {% endfor %}', hint: 'Repeat a part for each choice or row' },
  { label: 'column', text: '{{ name | column }}', hint: 'Let a choice from a shared list decide which column is used' },
];

/** Settings, code and latest result of the selected step of a shared list. Tools have the workbench. */
@Component({
  selector: 'app-step-settings',
  imports: [MatFormField, MatHint, MatInput, MatLabel, MatOption, MatSelect, QueryPreview, StepFields, StepResult, Tabs],
  template: `
    @if (flow.selected(); as step) {
      <div class="panes panel" data-tour-id="step-settings">
        <app-step-fields [readOnly]="readOnly()" />
        <div class="work">
          <app-tabs [tabs]="views()" [selected]="shown()" (selectedChange)="view.set($event)" label="Parts of this step" />
          <div role="tabpanel" aria-labelledby="tab-code" [hidden]="shown() !== 'code'">
          @if (step.type === 'LIST') {
            <mat-form-field><mat-label>Shared list</mat-label>
              <mat-select [value]="step.code" [disabled]="readOnly()" (selectionChange)="set(step, 'code', $event.value)">
                @for (name of lists(); track name) { <mat-option [value]="name">{{ name }}</mat-option> }
              </mat-select><mat-hint>{{ kind()?.hint }}</mat-hint></mat-form-field>
          } @else {
            @if (!readOnly() && (query() || (usesResults() && step.dependsOn.length))) {
              <div class="insert"><span class="muted">Insert</span>
                @if (step.type === 'SCRIPT') { @for (id of step.dependsOn; track id) { <button type="button" (click)="insert(step, readRows(id))">{{ id }}</button> } }
                @if (query()) {
                  @for (id of step.dependsOn; track id) { <button type="button" (click)="insert(step, kind()?.reference(id) ?? '')">{{ kind()?.reference(id) }}</button> }
                  @for (block of blocks; track block.label) { <button type="button" [title]="block.hint" (click)="insert(step, block.text)">{{ block.label }}</button> }
                }
              </div>
            }
            <mat-form-field class="code"><mat-label>{{ step.type === 'STORAGE' ? 'Path' : step.type === 'SCRIPT' ? 'Script' : 'Query' }}</mat-label>
              <textarea #code matInput [value]="step.code" [readonly]="readOnly()" [rows]="step.type === 'STORAGE' ? 1 : 13" spellcheck="false" (input)="set(step, 'code', $any($event.target).value)"></textarea>
              <mat-hint>{{ kind()?.hint }}</mat-hint></mat-form-field>
            @if (usesResults()) {
              @for (source of columns(); track source.id) { @if (source.names.length) { <p class="columns"><strong>{{ source.id }}</strong> {{ source.names.join(', ') }}</p> } }
            }
          }
          </div>
          @if (shown() === 'preview') {
            <div role="tabpanel" aria-labelledby="tab-preview"><app-query-preview [step]="step" [configuration]="configuration()" [run]="run()" /></div>
          }
          @if (shown() === 'result') {
            <div role="tabpanel" aria-labelledby="tab-result">
              <app-step-result [step]="step" [run]="run()" [changed]="changed()" [readOnly]="readOnly()" />
            </div>
          }
        </div>
      </div>
    }
  `,
  styles: `
    .panes { margin-top: 12px; display: grid; grid-template-columns: 280px minmax(0, 1fr); gap: 24px; }
    .work mat-form-field { width: 100%; }
    .code { --mat-form-field-container-text-font: Consolas, 'Cascadia Mono', monospace; --mat-form-field-container-text-size: 13px; --mat-form-field-container-text-line-height: 20px; --mat-form-field-container-text-tracking: 0; }
    p.muted { margin: 0 0 8px; } .work app-tabs { margin-top: -8px; }
    .insert { display: flex; flex-wrap: wrap; gap: 6px; align-items: center; margin-bottom: 8px; }
    .insert button { all: unset; cursor: pointer; padding: 2px 8px; border-radius: 6px; font: 12px/18px Consolas, monospace; background: var(--mat-sys-surface-container-high); }
    .insert button:focus-visible { outline: 2px solid var(--mat-sys-primary); }
    .columns { margin: 4px 0; font: var(--mat-sys-body-small); overflow-wrap: anywhere; }
    @media (max-width: 800px) { .panes { grid-template-columns: minmax(0, 1fr); } }
  `,
})
export class StepSettings {
  private readonly api = inject(Api);
  /** A new test shows its result. After that, the choice is kept from step to step. */
  protected readonly view = linkedSignal<string | undefined, string>({ source: () => this.run()?.run.id, computation: (run, before) => (run ? 'result' : before?.value ?? 'code') });
  protected readonly views = computed<Tab[]>(() => [
    { id: 'code', name: this.codeName() },
    ...(this.query() ? [{ id: 'preview', name: 'Preview' }] : []),
    { id: 'result', name: 'Result' },
  ]);
  protected readonly shown = computed(() => (this.views().some((v) => v.id === this.view()) ? this.view() : 'code'));
  private codeName(): string {
    const type = this.flow.selected()?.type;
    return type === 'SCRIPT' ? 'Script' : type === 'STORAGE' ? 'File' : type === 'LIST' ? 'List' : 'Query';
  }

  protected readonly flow = inject(FlowState);
  readonly readOnly = input(false);
  readonly run = input<RunDetail | undefined>(undefined);
  /** What is chosen in the test. */
  readonly configuration = input<InputValues>({});
  /** True if there are changes that the run does not include. */
  readonly changed = input(false);
  private readonly code = viewChild<ElementRef<HTMLTextAreaElement>>('code');
  private readonly allLists = resource({ loader: () => this.api.tools('LIST') });
  protected readonly lists = computed(() => (this.allLists.hasValue() ? this.allLists.value().map((l) => l.name) : []));
  protected readonly kind = computed(() => {
    const step = this.flow.selected();
    return step && kindOf(step.type);
  });
  protected readonly query = computed(() => !!this.flow.selected() && isQuery(this.flow.selected() as StepSpec));
  protected readonly usesResults = computed(() => this.query() || this.flow.selected()?.type === 'SCRIPT');
  protected readonly blocks = BLOCKS;
  /** Columns that a script or query can read, once the steps before it have run. */
  protected readonly columns = earlierResults(this.api, computed(() => (this.usesResults() ? this.flow.selected() : undefined)), this.run);

  protected readonly readRows = (id: string): string => `rows('${id}')`;

  protected set(step: StepSpec, field: 'code', value: string): void {
    this.flow.update(step.id, (s) => (s[field] = value), field === 'code' && step.type !== 'LIST' ? `code ${step.id}` : null);
  }

  /** Puts text where the cursor is. */
  protected insert(step: StepSpec, text: string): void {
    const box = this.code()?.nativeElement;
    if (box) {
      box.setRangeText(text, box.selectionStart, box.selectionEnd, 'end');
      this.set(step, 'code', box.value);
      box.focus();
    }
  }
}
