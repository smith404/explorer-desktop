// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DatePipe } from '@angular/common';
import { Component, computed, inject, input, linkedSignal, resource, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonToggle, MatButtonToggleGroup } from '@angular/material/button-toggle';
import { MatFormField, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { MatOption, MatSelect } from '@angular/material/select';
import { Router, RouterLink } from '@angular/router';
import { Api, errorText } from '../core/api';
import { Run } from '../core/models';
import { Session } from '../core/session';
import { PageHeader } from '../shared/page-header';
import { Pager, Paging } from '../shared/pager';
import { matches } from '../shared/matches';
import { Status } from '../shared/status';

const ENDED = new Set(['SUCCEEDED', 'FAILED', 'CANCELLED']);

/** A person's own runs, or everyone's, with what is needed to find one. */
@Component({
  selector: 'app-runs',
  imports: [DatePipe, FormsModule, MatButtonToggle, MatButtonToggleGroup, MatFormField, MatInput, MatLabel, MatOption, MatSelect, PageHeader, Pager, RouterLink, Status],
  template: `
    <app-page-header title="Runs" [about]="mine() ? 'Your latest 200 runs, newest first. Long runs carry on after you leave the page.' : 'The latest 200 runs of everyone, newest first. Other people\u2019s private runs are not shown.'">
      @if (session.runs()) {
        <mat-button-toggle-group [value]="mine() ? 'mine' : 'everyone'" (change)="choose($event.value)" aria-label="Whose runs" hideSingleSelectionIndicator data-tour-id="runs-of">
          <mat-button-toggle value="mine">My runs</mat-button-toggle><mat-button-toggle value="everyone">Everyone’s runs</mat-button-toggle>
        </mat-button-toggle-group>
      }
    </app-page-header>
    @if (runs.error()) { <p class="notice problem" role="alert">{{ describe(runs.error()) }}</p> }
    <div class="panel">
      <div class="filters">
        <mat-form-field class="find"><mat-label>{{ mine() ? 'Find by tool or scenario' : 'Find by tool, scenario or person' }}</mat-label><input matInput type="search" name="find" [(ngModel)]="text" /></mat-form-field>
        <mat-form-field><mat-label>Status</mat-label>
          <mat-select name="status" [(ngModel)]="status"><mat-option value="">All</mat-option><mat-option value="active">In progress</mat-option><mat-option value="SUCCEEDED">Succeeded</mat-option><mat-option value="FAILED">Failed</mat-option><mat-option value="CANCELLED">Cancelled</mat-option></mat-select></mat-form-field>
        <mat-form-field><mat-label>Data</mat-label>
          <mat-select name="data" [(ngModel)]="environment"><mat-option value="">All</mat-option><mat-option value="LIVE">Production</mat-option><mat-option value="SANDBOX">Test</mat-option></mat-select></mat-form-field>
        <mat-form-field><mat-label>Limits and sign-off</mat-label>
          <mat-select name="review" [(ngModel)]="review"><mat-option value="">All</mat-option><mat-option value="BREACHED">Limit breached</mat-option><mat-option value="WARNING">Close to a limit</mat-option><mat-option value="UNKNOWN">Not fully checked</mat-option><mat-option value="open">Not signed off</mat-option><mat-option value="SIGNED_OFF">Signed off</mat-option><mat-option value="SENT_BACK">Sent back</mat-option></mat-select></mat-form-field>
      </div>
      <div class="table-scroll" data-tour-id="run-list">
        <table class="data">
          <thead><tr><th scope="col">Tool</th><th scope="col">Status</th><th scope="col">Limits</th><th scope="col">Sign-off</th><th scope="col">Data</th><th scope="col">Version</th><th scope="col">Requested by</th><th scope="col">Requested</th></tr></thead>
          <tbody>
            @for (run of paging.page(); track run.id) {
              <tr>
                <td><a [routerLink]="['/runs', run.id]">{{ run.toolName }}</a>@if (run.scenario) { <span class="muted"> {{ run.scenario }}</span> }@if (run.privateRun) {&ngsp;<app-status value="PRIVATE" /> }</td>
                <td><app-status [value]="run.status" /></td>
                <td>@if (run.outcome) { <app-status [value]="run.outcome" /> }</td>
                <td>@if (run.decision) { <app-status [value]="run.decision" /> }</td>
                <td><app-status [value]="run.environment" /></td>
                <td>{{ run.version }}</td>
                <td>{{ run.requestedBy }}</td>
                <td>{{ run.requestedAt + 'Z' | date }}</td>
              </tr>
            } @empty {
              <tr><td colspan="8" class="nothing">{{ runs.isLoading() ? 'Loading…' : runs.hasValue() && runs.value().length ? 'Nothing matches.' : mine() ? 'You have not run anything yet.' : 'Nothing has been run yet.' }}</td></tr>
            }
          </tbody>
        </table>
      </div>
      <app-pager [paging]="paging" label="Pages of runs" />
    </div>
  `,
})
export class Runs {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  protected readonly session = inject(Session);
  /** Whose runs to show, from the address. People who run tools start with their own. Others have none. */
  readonly of = input<string>();
  protected readonly mine = computed(() => this.session.runs() && this.of() !== 'everyone');
  protected readonly runs = resource({ params: () => ({ mine: this.mine() }), loader: ({ params }) => this.api.runs(undefined, params.mine) });
  protected readonly describe = errorText;
  /** What to look for first, from the address. */
  readonly find = input<string>();
  protected readonly text = linkedSignal(() => this.find() ?? '');
  protected readonly status = signal('');
  protected readonly environment = signal('');
  protected readonly review = signal('');
  protected readonly paging = new Paging(computed(() => (this.runs.hasValue() ? this.runs.value() : []).filter((r) =>
    matches(this.text(), r.toolName, r.requestedBy, r.scenario ?? null) && this.reviewed(r) && (!this.environment() || r.environment === this.environment())
    && (!this.status() || r.status === this.status() || (this.status() === 'active' && !ENDED.has(r.status))))));

  protected choose(whose: string): void {
    void this.router.navigate([], { queryParams: { of: whose === 'everyone' ? whose : null }, queryParamsHandling: 'merge', replaceUrl: true });
  }

  private reviewed(run: Run): boolean {
    const wanted = this.review();
    return !wanted || run.outcome === wanted || run.decision === wanted || (wanted === 'open' && run.status === 'SUCCEEDED' && run.decision !== 'SIGNED_OFF');
  }
}
