// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DatePipe } from '@angular/common';
import { Component, computed, inject, input } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButton } from '@angular/material/button';
import { MatCheckbox } from '@angular/material/checkbox';
import { MatProgressBar } from '@angular/material/progress-bar';
import { MatTooltip } from '@angular/material/tooltip';
import { Filter, Widget } from '../core/models';
import { Notices } from '../core/notices';
import { DocumentButton } from '../shared/document-button';
import { LimitResults } from '../shared/limit-results';
import { ResultGrid } from '../shared/result-grid';
import { Status } from '../shared/status';
import { StepError } from '../shared/step-error';
import { ChartView } from './chart-view';
import { FigureView } from './figure-view';
import { InputField } from './input-field';
import { MatrixView } from './matrix-view';
import { ToolState } from './tool-state';

const same = (a: Filter[], b: Filter[]): boolean => JSON.stringify(a) === JSON.stringify(b);

/** Shows one widget that is not a container. */
@Component({
  selector: 'app-widget',
  imports: [ChartView, DatePipe, DocumentButton, FigureView, FormsModule, InputField, LimitResults, MatButton, MatCheckbox, MatProgressBar, MatrixView, MatTooltip, ResultGrid, Status, StepError],
  template: `
    @let w = widget();
    @switch (w.type) {
      @case ('INPUT') { <fieldset [disabled]="!!state.source()?.resultsOnly"><app-input-field [widget]="w" /></fieldset> }
      @case ('TEXT') {
        @if (w.options.look === 'line') { <hr /> } @else if (w.options.look) { <p class="text callout" [class.alarm]="w.options.look === 'warning'"><strong aria-hidden="true">{{ w.options.look === 'warning' ? '!' : 'i' }}</strong>{{ w.options.text }}</p> }
        @else if (w.options.heading) { <h2>{{ w.options.text }}</h2> } @else { <p class="text">{{ w.options.text }}</p> }
      }
      @case ('RESET') { <div class="row reset"><button mat-stroked-button type="button" [disabled]="!!state.source()?.resultsOnly" (click)="state.reset()">{{ w.title || 'Reset' }}</button></div> }
      @case ('RUN') {
        @if (state.source()?.resultsOnly) { <p class="muted">You can look at results. Running tools needs the Tool User role.</p> } @else {
        <div class="row">
          <button mat-flat-button type="button" [disabled]="state.running() || state.missing().length > 0 || !!state.source()?.closed" (click)="state.start()">{{ w.title || 'Run' }}</button>
          @if (!state.source()?.lockedResults) { <mat-checkbox [ngModel]="state.reuse()" (ngModelChange)="state.reuse.set($event)" [disabled]="state.running() || !!state.source()?.closed"
            matTooltip="Queries and scripts that have not changed use their results from the last 24 hours. Leave this off to read all data again.">Reuse recent results</mat-checkbox> }
          @if (state.run(); as r) { <app-status [value]="r.run.status" />@if (r.run.outcome; as outcome) { <app-status [value]="outcome" /> } }
          @if (state.running() && state.run()?.canCancel) { <button mat-button type="button" (click)="state.cancel()">Cancel</button> }
          @if (state.running() && notices.canAsk()) { <button mat-button type="button" (click)="notices.ask()">Alert me when it finishes</button> }
          @if (state.error()) { <span class="error" role="alert">{{ state.error() }}</span> }
          @else if (state.trouble()) { <span class="warning" role="status">{{ state.trouble() }}</span> }
          @else if (state.running() && waiting()) { <span class="muted" role="status">Waiting, because a data source is busy</span> }
          @else if (state.source()?.closed) { <span class="muted">This run used an earlier version, which can no longer be run</span> }
          @else if (state.missing().length) { <span class="muted">Choose {{ state.missing().join(', ') }} first</span> }
          @else if (state.outdated()) { <span class="warning" role="status">The results are from different choices. Run again to update them.</span> }
          @else if (!state.running() && state.reusedFrom()) { <span class="muted" role="status">Includes data read {{ state.reusedFrom() + 'Z' | date }}</span> }
        </div>
        }
        @if (state.running()) { <mat-progress-bar mode="indeterminate" aria-label="Running" /> }
      }
      @case ('LIMITS') {
        <h3>{{ w.title || 'Limits' }}</h3>
        <div class="result">@if (state.run()?.limits?.length) { <app-limit-results [limits]="state.run()?.limits ?? []" /> } @else { <p class="muted">{{ state.running() ? 'Working…' : state.run() ? 'This tool has no limits.' : 'Results appear here after a run.' }}</p> }</div>
      }
      @case ('DOWNLOAD') {
        <div class="row">
          <app-document-button [runId]="runId()" [stepId]="w.step ?? ''" [label]="w.title || 'Download'" [ready]="step()?.status === 'SUCCEEDED'" />
          @if (step(); as s) { @if (s.error) { <app-step-error [step]="s" /> } }
          @if (!step()?.error && step()?.status !== 'SUCCEEDED') { <span class="muted">{{ state.running() ? 'Being made…' : step() ? 'No document' : 'Ready after a run' }}</span> }
        </div>
      }
      @default {
        @if (w.title) { <h3>{{ w.title }}</h3> }
        <div class="result">
          @if (step(); as s) {
            @if (s.status === 'SUCCEEDED') {
              @switch (w.type) {
                @case ('GRID') { <app-result-grid [runId]="runId()" [stepId]="s.stepId" [filters]="filters()" [clickColumn]="w.options.click ? w.options.clickColumn : undefined" [selected]="selected()" (pick)="state.pick(w, $event)" /> }
                @case ('CHART') { @if (w.options.kind === 'pivot' || w.options.kind === 'heatmap') { <app-matrix [runId]="runId()" [stepId]="s.stepId" [options]="w.options" [label]="w.title || 'Table of ' + s.stepId" [filters]="filters()" [clickable]="!!w.options.click" [selected]="selected()" (pick)="state.pick(w, $event)" /> }
                  @else { <app-chart [runId]="runId()" [stepId]="s.stepId" [options]="w.options" [label]="w.title || 'Chart of ' + s.stepId" [filters]="filters()" [clickable]="!!w.options.click" [selected]="selected()" (pick)="state.pick(w, $event)" /> } }
                @case ('FIGURE') { <app-figure [runId]="runId()" [stepId]="s.stepId" [options]="w.options" [filters]="filters()" /> }
              }
            } @else if (s.error) { <app-step-error [step]="s" /> }
            @else { <p class="muted">{{ state.running() ? 'Working…' : 'No result' }}</p> }
          } @else { <p class="muted">Results appear here after a run.</p> }
        </div>
      }
    }
  `,
  styles: `
    :host { display: flex; flex-direction: column; height: 100%; min-height: 0; min-width: 0; box-sizing: border-box; }
    fieldset { display: contents; } h2, h3 { margin: 0; } h3 { font: var(--mat-sys-title-small); }
    .reset { --mat-button-outlined-container-height: 32px; }
    hr { width: 100%; margin: auto 0; border: 0; border-top: 1px solid var(--mat-sys-outline-variant); }
    .callout { display: flex; gap: 10px; box-sizing: border-box; max-height: 100%; padding: 8px 12px; border-radius: 6px; border-left: 4px solid var(--mat-sys-primary); background: color-mix(in srgb, var(--mat-sys-primary) 8%, transparent); } .alarm { border-color: light-dark(#b26a00, #f9ab00); background: color-mix(in srgb, #f9ab00 14%, transparent); }
    .warning { font-weight: 600; }
    .text { margin: 0; white-space: pre-line; overflow: auto; }
    .result { flex: 1; min-height: 0; overflow: auto; }
    mat-progress-bar { margin-top: 8px; }
  `,
})
export class WidgetView {
  protected readonly state = inject(ToolState);
  /** True while a step waits for its turn at a data source. */
  protected readonly waiting = computed(() => !!this.state.run()?.steps.some((s) => s.waiting));
  protected readonly notices = inject(Notices);
  readonly widget = input.required<Widget>();
  protected readonly runId = computed(() => this.state.run()?.run.id ?? '');
  protected readonly filters = computed(() => this.state.filters(this.widget().id), { equal: same });
  protected readonly selected = computed(() => this.state.selected(this.widget().id), { equal: same });
  protected readonly step = computed(() => this.state.run()?.steps.find((s) => s.stepId === this.widget().step));
}
