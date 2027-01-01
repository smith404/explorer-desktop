// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject, input, resource, signal } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { MatCheckbox } from '@angular/material/checkbox';
import { MatFormField, MatHint, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { MatOption, MatSelect } from '@angular/material/select';
import { Api } from '../core/api';
import { StepSpec } from '../core/models';
import { FlowState } from './flow-state';
import { givesRows, kindOf } from './step-types';

/** The name of the selected step, where it gets data, and which results it can use. */
@Component({
  selector: 'app-step-fields',
  imports: [MatButton, MatCheckbox, MatFormField, MatHint, MatInput, MatLabel, MatOption, MatSelect],
  template: `
    @if (flow.selected(); as step) {
      <mat-form-field><mat-label>Step name</mat-label>
        <input matInput [value]="step.id" [readonly]="readOnly()" (change)="rename(step, $any($event.target))" />
        @if (nameProblem()) { <mat-hint class="error">{{ nameProblem() }}</mat-hint> }</mat-form-field>
      @if (kind()?.source) {
        <mat-form-field><mat-label>Data source</mat-label>
          <mat-select [value]="step.connection" [disabled]="readOnly()" (selectionChange)="set(step, 'connection', $event.value)">
            @for (source of sources(); track source.name) { <mat-option [value]="source.name">{{ source.name }}@if (!source.live) { (test only) } @else if (!source.sandbox) { (production only) }</mat-option> }
          </mat-select>
          <mat-hint>{{ sources().length ? sourceHint() : 'None of this type is set up in the functions' }}</mat-hint></mat-form-field>
      }
      @if (step.type === 'STORAGE') {
        <mat-form-field><mat-label>Format</mat-label>
          <mat-select [value]="step.format" [disabled]="readOnly()" (selectionChange)="set(step, 'format', $event.value)">
            @for (format of ['CSV', 'PARQUET', 'JSON']; track format) { <mat-option [value]="format">{{ format }}</mat-option> }
          </mat-select></mat-form-field>
      }
      @if (others().length) {
        <fieldset><legend>{{ step.type === 'LIST' ? 'Runs after' : 'Can use results of' }}</legend>
          @for (other of others(); track other.id) {
            <mat-checkbox [checked]="step.dependsOn.includes(other.id)" [disabled]="readOnly() || other.barred"
              (change)="$event.checked ? flow.connect(other.id, step.id) : flow.disconnect(other.id, step.id)">{{ other.id }}{{ other.barred ? ' (comes later)' : '' }}</mat-checkbox>
          }
        </fieldset>
      }
      @if (!readOnly()) { <button mat-button type="button" (click)="flow.remove(step.id)">Remove this step</button> }
    }
  `,
  styles: `
    :host { display: flex; flex-direction: column; gap: 16px; align-items: stretch; min-width: 0; }
    fieldset { border: 0; padding: 0; margin: 0; display: flex; flex-direction: column; min-width: 0; }
    legend { padding: 0; font: var(--mat-sys-label-large); } button { align-self: start; }
  `,
})
export class StepFields {
  private readonly api = inject(Api);
  protected readonly flow = inject(FlowState);
  readonly readOnly = input(false);
  protected readonly nameProblem = signal('');
  private readonly allSources = resource({ loader: () => this.api.dataSources() });
  protected readonly kind = computed(() => {
    const step = this.flow.selected();
    return step && kindOf(step.type);
  });
  protected readonly sources = computed(() => (this.allSources.hasValue() ? this.allSources.value().filter((s) => s.type === this.kind()?.source) : []));
  protected readonly sourceHint = computed(() => this.sources().find((s) => s.name === this.flow.selected()?.connection)?.description ?? '');
  protected readonly others = computed(() => {
    const id = this.flow.selected()?.id ?? '';
    const linked = this.flow.selected()?.dependsOn ?? [];
    return this.flow.steps().filter((s) => s.id !== id && givesRows(s)).map((s) => ({ id: s.id, barred: !linked.includes(s.id) && !this.flow.canConnect(s.id, id) }));
  });

  protected set<K extends 'connection' | 'format'>(step: StepSpec, field: K, value: StepSpec[K]): void {
    this.flow.update(step.id, (s) => (s[field] = value));
  }

  protected rename(step: StepSpec, box: HTMLInputElement): void {
    const accepted = this.flow.rename(step.id, box.value.trim());
    this.nameProblem.set(accepted ? '' : 'Use a new name of letters, numbers and _, starting with a letter');
    if (!accepted) {
      box.value = step.id;
    }
  }
}
