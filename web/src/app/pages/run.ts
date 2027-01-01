// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DatePipe, DecimalPipe } from '@angular/common';
import { Component, computed, DestroyRef, effect, inject, input, linkedSignal, resource } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { MatProgressBar } from '@angular/material/progress-bar';
import { RouterLink } from '@angular/router';
import { Api, errorText } from '../core/api';
import { RunDetail } from '../core/models';
import { Notices } from '../core/notices';
import { isPassing, nextLook, TRYING_AGAIN } from '../core/pace';
import { Session } from '../core/session';
import { CopyLink } from '../shared/copy-link';
import { DocumentButton } from '../shared/document-button';
import { LimitResults } from '../shared/limit-results';
import { PageHeader } from '../shared/page-header';
import { RanQuery } from '../shared/ran-query';
import { ResultGrid } from '../shared/result-grid';
import { describeInputs } from '../shared/run-inputs';
import { RunNotes } from '../shared/run-notes';
import { Status } from '../shared/status';
import { StepError } from '../shared/step-error';

const ENDED = ['SUCCEEDED', 'FAILED', 'CANCELLED'];

/** Follows a run and shows the results of its steps as they finish. */
@Component({
  selector: 'app-run',
  imports: [CopyLink, DatePipe, DecimalPipe, DocumentButton, LimitResults, MatButton, MatProgressBar, PageHeader, RanQuery, ResultGrid, RouterLink, RunNotes, Status, StepError],
  template: `
    @if (error()) { <p class="notice problem" role="alert">{{ error() }}</p> }
    @if (trouble()) { <p class="notice" role="status">{{ trouble() }}</p> }
    @if (detail(); as d) {
      <app-page-header [title]="d.run.toolName" [crumbs]="[{ name: 'Runs', link: '/runs' }]"
        [about]="'Version ' + d.run.version + ' on ' + (d.run.environment === 'LIVE' ? 'production' : 'test') + ' data, ' + (d.run.scenario ? 'scenario ' + d.run.scenario + ', ' : '') + 'requested by ' + d.run.requestedBy + ', ' + (d.run.requestedAt + 'Z' | date)">
        <app-status badge [value]="d.run.status" />
        @if (d.run.outcome) { <app-status badge [value]="d.run.outcome" /> }
        @if (d.run.decision) { <app-status badge [value]="d.run.decision" /> }
        @if (d.run.privateRun) { <app-status badge value="PRIVATE" /> }
        @if (d.canCancel) { <button mat-stroked-button type="button" (click)="cancel()">Cancel run</button> }
        @if (d.run.status === 'SUCCEEDED') { <a mat-stroked-button [routerLink]="['/runs', d.run.id, 'compare']" data-tour-id="run-compare">Compare with another run</a> }
        @if (d.mine && (d.run.privateRun || d.canBePrivate)) {
          <button mat-stroked-button type="button" [title]="d.run.privateRun ? 'Everyone who may see results can open it again' : 'Only you will be able to find and open it'" (click)="setPrivate(!d.run.privateRun)" data-tour-id="run-private">{{ d.run.privateRun ? 'Show to others' : 'Make private' }}</button>
        }
        <app-copy-link outlined [path]="'/runs/' + d.run.id" [hint]="d.run.privateRun ? 'Others cannot open it while the run is private' : 'For anyone who may see results'" />
        <a mat-flat-button [routerLink]="['/tools', d.run.toolId]" [queryParams]="{ run: d.run.id }">Open in the tool</a>
      </app-page-header>
      <div class="panel">
      @if (inputs().length) { <p class="inputs">@for (i of inputs(); track i[0]) { <span class="input">{{ i[0] }}: <strong>{{ i[1] }}</strong></span> }</p> }
      @if (d.run.resultsDeletedAt) { <p class="notice" role="status">The results were deleted on {{ d.run.resultsDeletedAt + 'Z' | date: 'mediumDate' }}, because this tool keeps them for a limited time. What was asked for is still here.</p> }
      @else if (d.run.keepUntil) { <p class="muted">Results are kept until {{ d.run.keepUntil + 'Z' | date: 'mediumDate' }}@if (d.run.resultsLocked) {, and nobody can change or delete them before then}.</p> }
      @if (d.lockMissing) { <p class="notice problem" role="status">This tool wants results that nobody can change, but the storage of this installation is not set up for that.</p> }
      @if (!ended()) { <mat-progress-bar mode="indeterminate" aria-label="Running" /> }
      <div class="table-scroll" data-tour-id="run-steps">
        <table class="data">
          <thead><tr><th scope="col">Step</th><th scope="col">Status</th><th scope="col" class="number">Rows</th><th scope="col">Result</th></tr></thead>
          <tbody>
            @for (step of d.steps; track step.stepId) {
              <tr [class.current]="step.stepId === shown()">
                <td>{{ step.stepId }}</td>
                <td><app-status [value]="step.status" />@if (step.reusedFrom) { <span class="muted reused">Reused, data read {{ step.reusedFrom + 'Z' | date }}</span> }@if (step.waiting) { <span class="muted reused">Waiting, because its data source is busy</span> }</td>
                <td class="number">{{ isDocument(step.stepId) ? '' : (step.rowCount | number) }}</td>
                <td>
                  @if (d.run.resultsDeletedAt) { <span class="muted">Deleted</span> } @else if (step.status === 'SUCCEEDED' && isDocument(step.stepId)) { <app-document-button [runId]="id()" [stepId]="step.stepId" /> }
                  @else if (step.status === 'SUCCEEDED') { <button mat-button type="button" (click)="chosen.set(step.stepId)">Show</button> }
                  @if (step.error) { <app-step-error class="problem" [step]="step" /> }
                </td>
              </tr>
            }
          </tbody>
        </table>
      </div>
      </div>
      @if (d.limits?.length) { <div class="panel" data-tour-id="run-limits"><h2>Limits</h2><app-limit-results [limits]="d.limits ?? []" /></div> }
      @if (!d.run.resultsDeletedAt && shown(); as step) {
        <div class="panel"><h2>Result of {{ step }}</h2>
        @if (session.editsTools()) { <app-ran-query [runId]="id()" [stepId]="step" /> }
        @for (key of [step]; track key) { <app-result-grid [runId]="id()" [stepId]="key" /> }</div>
      }
      <div class="panel" data-tour-id="run-notes"><h2>Notes and sign-off</h2><app-run-notes [runId]="id()" [canDecide]="!!d.canDecide" [ended]="d.run.status === 'SUCCEEDED'" [privateRun]="!!d.run.privateRun" (decided)="data.reload()" /></div>
    }
  `,
  styles: `.current td:first-child { box-shadow: inset 3px 0 var(--mat-sys-primary); font-weight: 600; } .inputs { margin: 0 0 12px; } .input { margin-right: 16px; } .problem { white-space: normal; } .reused { margin-left: 8px; }`,
})
export class RunPage {
  private readonly api = inject(Api);
  protected readonly session = inject(Session);
  private readonly notices = inject(Notices);
  readonly id = input.required<string>();
  /** Both belong to the run on show, and not to the next one. */
  protected readonly chosen = linkedSignal<string, string | null>({ source: this.id, computation: () => null });
  private readonly actionError = linkedSignal({ source: this.id, computation: () => '' });
  protected readonly data = resource({ params: () => this.id(), loader: ({ params }) => this.api.run(params) });

  /** Stays as it was while the server does not answer. */
  protected readonly detail = linkedSignal<{ id: string; value?: RunDetail }, RunDetail | undefined>({
    source: () => ({ id: this.id(), value: this.data.hasValue() ? this.data.value() : undefined }),
    computation: (now, before) => now.value ?? (before?.source.id === now.id ? before.value : undefined),
  });
  protected readonly trouble = computed(() => (isPassing(this.data.error()) ? TRYING_AGAIN : ''));
  protected readonly error = computed(() => this.actionError() || (this.data.error() && !this.trouble() ? errorText(this.data.error()) : ''));
  protected readonly ended = computed(() => ENDED.includes(this.detail()?.run.status ?? ''));
  protected readonly inputs = computed(() => describeInputs(this.detail()?.run.inputs));
  /** The chosen result, or that of the last step with rows once everything has finished. */
  protected readonly shown = computed(() => {
    const last = this.detail()?.steps.findLast((s) => !this.isDocument(s.stepId));
    return this.chosen() ?? (this.ended() && last?.status === 'SUCCEEDED' ? last.stepId : null);
  });

  protected isDocument(step: string): boolean {
    return !!this.detail()?.documents.includes(step);
  }

  constructor() {
    let timer: ReturnType<typeof setTimeout> | undefined;
    let following = { id: '', since: 0, faults: 0 };
    effect(() => {
      clearTimeout(timer);
      if (following.id !== this.id()) {
        following = { id: this.id(), since: Date.now(), faults: 0 };
      }
      if (this.detail()?.unseen) {
        this.notices.seen(this.id());
      }
      // A loading page decides when it is done.
      if (!this.data.isLoading() && !this.ended() && !this.error()) {
        following.faults = this.trouble() ? following.faults + 1 : 0;
        timer = setTimeout(() => this.data.reload(), nextLook(following.since, following.faults));
      }
    });
    effect((cleanUp) => {
      const id = this.id();
      this.notices.watching.add(id);
      cleanUp(() => this.notices.watching.delete(id));
    });
    inject(DestroyRef).onDestroy(() => clearTimeout(timer));
  }

  protected cancel(): Promise<void> {
    return this.attempt(() => this.api.cancelRun(this.id()));
  }

  protected setPrivate(wanted: boolean): Promise<void> {
    return this.attempt(() => this.api.setPrivate(this.id(), wanted));
  }

  private async attempt(action: () => Promise<void>): Promise<void> {
    this.actionError.set('');
    try {
      await action();
      this.data.reload();
    } catch (e) {
      this.actionError.set(errorText(e));
    }
  }
}
