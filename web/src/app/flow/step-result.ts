// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DatePipe } from '@angular/common';
import { Component, computed, input } from '@angular/core';
import { RunDetail, StepSpec } from '../core/models';
import { DocumentButton } from '../shared/document-button';
import { PdfPreview } from '../shared/pdf-preview';
import { RanQuery } from '../shared/ran-query';
import { ResultGrid } from '../shared/result-grid';
import { StepError } from '../shared/step-error';
import { kindOf } from './step-types';

/** What a step gave in the latest run. */
@Component({
  selector: 'app-step-result',
  imports: [DatePipe, DocumentButton, PdfPreview, RanQuery, ResultGrid, StepError],
  template: `
    @if (result(); as r) {
      <p class="muted">From the run at {{ run()?.run?.requestedAt + 'Z' | date }}@if (changed()) {, before your latest changes}</p>
      @if (asks() && r.status !== 'PENDING') { <app-ran-query [runId]="run()?.run?.id ?? ''" [stepId]="step().id" /> }
      @if (r.error) { <app-step-error [step]="r" /> }
      @if (r.status === 'SUCCEEDED' && step().type === 'DOCUMENT') {
        <app-document-button [runId]="run()?.run?.id ?? ''" [stepId]="step().id" label="Download the document" />
        @if (step().layout) { <app-pdf-preview [runId]="run()?.run?.id ?? ''" [stepId]="step().id" /> }
      } @else if (r.status === 'SUCCEEDED') {
        <!-- A new grid for each result, because sorting and searching belong to one result's columns. -->
        @for (id of [run()?.run?.id + '/' + step().id]; track id) { <app-result-grid [runId]="run()?.run?.id ?? ''" [stepId]="step().id" /> }
      } @else if (!r.error) { <p class="muted">No result: this step {{ r.status === 'SKIPPED' ? 'was skipped' : 'has not finished' }}.</p> }
    } @else { <p class="nothing">There is no result yet. {{ readOnly() ? 'Run this version to see it.' : 'Run the tool to see it.' }}</p> }
  `,
  styles: 'p.muted { margin: 0 0 8px; }',
})
export class StepResult {
  readonly step = input.required<StepSpec>();
  readonly run = input<RunDetail | undefined>(undefined);
  /** True if there are changes that the run does not include. */
  readonly changed = input(false);
  readonly readOnly = input(false);
  protected readonly result = computed(() => this.run()?.steps.find((s) => s.stepId === this.step().id));
  protected readonly asks = computed(() => !!kindOf(this.step().type).source);
}
