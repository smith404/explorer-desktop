// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, effect, HostListener, inject, input, linkedSignal, output, untracked } from '@angular/core';
import { MatButtonToggle, MatButtonToggleGroup } from '@angular/material/button-toggle';
import { MatFormField, MatHint, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { Definition, InputValues, ListSpec, RunDetail } from '../core/models';
import { FlowState } from '../flow/flow-state';
import { StepFlow } from '../flow/step-flow';
import { StepSettings } from '../flow/step-settings';
import { formatItems, parseItems } from '../shared/list-items';

/** Edits the values of a shared list, and the steps that fetch them. */
@Component({
  selector: 'app-definition-editor',
  imports: [MatButtonToggle, MatButtonToggleGroup, MatFormField, MatHint, MatInput, MatLabel, StepFlow, StepSettings],
  providers: [FlowState],
  template: `
    @if (flow.definition(); as d) {
      @if (d.list; as list) {
       <div class="panel">
        <div class="row">
          <mat-button-toggle-group [value]="typed()" (change)="typed.set($event.value)" [disabled]="readOnly()" aria-label="Where the values come from" hideSingleSelectionIndicator>
            <mat-button-toggle [value]="true">Type the values</mat-button-toggle>
            <mat-button-toggle [value]="false">Get them from a query</mat-button-toggle>
          </mat-button-toggle-group>
        </div>
        @if (typed()) {
          <mat-form-field class="values"><mat-label>Values</mat-label>
            <textarea matInput rows="14" [readonly]="readOnly()" [value]="itemsText()" (change)="setList('items', parse($any($event.target).value))"></textarea>
            <mat-hint>One on each line: value, label, group. The label and group can be left out. You can paste cells from a spreadsheet.</mat-hint></mat-form-field>
        } @else {
          <div class="row">
            @for (field of columnFields; track field.name) {
              <mat-form-field><mat-label>{{ field.label }}</mat-label>
                <input matInput [readonly]="readOnly()" [value]="list[field.name] ?? ''" (change)="setList(field.name, $any($event.target).value || null)" /></mat-form-field>
            }
            <mat-form-field><mat-label>Load again after (hours)</mat-label>
              <input matInput type="number" min="1" [readonly]="readOnly()" [value]="list.refreshHours ?? ''" (change)="setList('refreshHours', +$any($event.target).value || null)" /></mat-form-field>
          </div>
        }
       </div>
      }
      @if (usesSteps()) {
        <h2>Steps</h2><p class="muted">The values come from the last step.</p>
        <app-step-flow [readOnly]="readOnly()" [run]="run()" />
        <app-step-settings [readOnly]="readOnly()" [run]="run()" [configuration]="configuration()" [changed]="unsaved()" />
      }
    }
  `,
  styles: `
    .values { width: 100%; } .values textarea { font-family: Consolas, monospace; }
    mat-button-toggle-group { margin-bottom: 12px; }
  `,
})
export class DefinitionEditor {
  protected readonly flow = inject(FlowState);
  readonly definition = input.required<Definition>();
  readonly readOnly = input(false);
  /** The latest test of this version. */
  readonly run = input<RunDetail | undefined>(undefined);
  /** What is chosen in the test, for previews. */
  readonly configuration = input<InputValues>({});
  readonly saved = output<Definition>();
  /** Asks to save, then to run the steps. */
  readonly tested = output<Definition>();

  /** A change that is made while saving stays. */
  protected readonly typed = linkedSignal<Definition, boolean>({
    source: this.definition,
    computation: (saved, before) => (before && saved === this.sent?.definition && before.value !== this.sent.typed ? before.value : !saved.steps.length),
  });
  protected readonly itemsText = computed(() => formatItems(this.flow.definition()?.list?.items ?? []));
  protected readonly usesSteps = computed(() => !this.flow.definition()?.list || !this.typed());
  readonly unsaved = computed(() => !!this.flow.definition() && (this.flow.unsaved() || (!!this.definition().list && this.typed() !== !this.definition().steps.length)));
  protected readonly parse = parseItems;
  protected readonly columnFields = [
    { name: 'valueColumn', label: 'Value column' }, { name: 'labelColumn', label: 'Label column' }, { name: 'groupColumn', label: 'Group column' },
  ] as const;
  /** What was last sent to be saved, and the edit it came from. */
  private sent?: { definition: Definition; from: Definition; typed: boolean };

  constructor() {
    effect(() => {
      const definition = this.definition();
      untracked(() => {
        if (definition === this.sent?.definition) {
          // Undo still works after saving.
          this.flow.markSaved(this.sent.from);
        } else {
          this.flow.open(definition);
        }
      });
    });
  }

  protected setList<K extends keyof ListSpec>(field: K, value: ListSpec[K]): void {
    this.flow.change((d) => {
      if (d.list) {
        d.list[field] = value;
      }
    });
  }

  /** True if there are steps to run. */
  readonly canTest = computed(() => this.usesSteps() && this.flow.steps().length > 0);

  save(): void {
    this.send(this.saved);
  }

  test(): void {
    this.send(this.tested);
  }

  protected send(target: { emit: (definition: Definition) => void }): void {
    const [from, definition] = [this.flow.definition(), this.current()];
    if (from && definition) {
      this.sent = { definition, from, typed: this.typed() };
      target.emit(definition);
    }
  }

  /** What would be saved now: only the half of a list that is in use. */
  current(): Definition | undefined {
    const definition = structuredClone(this.flow.definition());
    if (definition?.list && this.typed()) {
      definition.steps = [];
      definition.list = { items: definition.list.items, valueColumn: null, labelColumn: null, groupColumn: null, refreshHours: null };
    } else if (definition?.list) {
      definition.list.items = [];
    }
    return definition;
  }

  @HostListener('window:keydown', ['$event'])
  protected shortcut(event: KeyboardEvent): void {
    if (!this.readOnly()) {
      this.flow.shortcut(event);
    }
  }
}
