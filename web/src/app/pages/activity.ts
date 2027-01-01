// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DatePipe, DecimalPipe } from '@angular/common';
import { Component, computed, inject, linkedSignal, resource, signal } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { RouterLink } from '@angular/router';
import { Api, errorText } from '../core/api';
import { ActivityEvent } from '../core/models';
import { Session } from '../core/session';
import { download } from '../shared/download';
import { PageHeader } from '../shared/page-header';
import { Pager, Paging } from '../shared/pager';
import { Tab, Tabs } from '../shared/tabs';

const MOST = 1000;
const day = (daysAgo: number): string => new Date(Date.now() - daysAgo * 86_400_000).toISOString().slice(0, 10);
/** Stops a spreadsheet from running text as a formula. */
const cell = (text: string): string => `"${(/^[=+\-@\t\r]/.test(text) ? `'${text}` : text).replaceAll('"', '""')}"`;

/** How much each tool is used and, for admins, who did what. */
@Component({
  selector: 'app-activity',
  imports: [DatePipe, DecimalPipe, MatButton, PageHeader, Pager, RouterLink, Tabs],
  template: `
    <app-page-header title="Activity" about="How tools are used, and what people have done. Nothing here can be changed." />
    <app-tabs [tabs]="tabs()" [(selected)]="tab" label="Activity" />
    @if (tab() === 'tools') {
      <div class="panel" role="tabpanel" aria-labelledby="tab-tools">
        <div class="filters"><label>Runs in the last <select (change)="days.set(+$any($event.target).value)">@for (d of [7, 30, 90, 365]; track d) { <option [value]="d" [selected]="d === days()">{{ d }} days</option> }</select></label></div>
        @if (usage.error()) { <p class="error" role="alert">{{ describe(usage.error()) }}</p> }
        <div class="table-scroll"><table class="data">
          <thead><tr><th scope="col">Tool in production</th><th scope="col" class="number">Runs</th><th scope="col" class="number">People</th><th scope="col" class="number">Failed</th><th scope="col" class="number">Limit breached</th><th scope="col" class="number">Minutes on average</th><th scope="col">Last run</th></tr></thead>
          <tbody>@for (t of usagePages.page(); track t.id) {
            <tr><td><a [routerLink]="['/tools', t.id]">{{ t.name }}</a></td><td class="number">{{ t.runs | number }}</td><td class="number">{{ t.people | number }}</td><td class="number">{{ t.failed | number }}</td><td class="number">{{ t.breached | number }}</td><td class="number">{{ t.minutes === null ? '–' : (t.minutes | number: '1.1-1') }}</td><td>{{ t.lastRunAt ? (t.lastRunAt + 'Z' | date) : 'Not used' }}</td></tr>
          } @empty { <tr><td colspan="7" class="nothing">{{ usage.isLoading() ? 'Loading…' : 'No tool is in production yet.' }}</td></tr> }</tbody>
        </table></div>
        <app-pager [paging]="usagePages" label="Pages of tools" />
      </div>
    } @else {
      <div class="panel" role="tabpanel" aria-labelledby="tab-people">
        <div class="filters">
          <label>From <input type="date" [value]="from()" (change)="from.set($any($event.target).value || from())" /></label>
          <label>to <input type="date" [value]="to()" (change)="to.set($any($event.target).value || to())" /></label>
          <label>Find <input type="search" placeholder="Person, action or name" [value]="find()" (change)="find.set($any($event.target).value)" /></label>
          <button mat-stroked-button type="button" [disabled]="!list().length" (click)="save()">Save as CSV</button>
        </div>
        @if (events.error()) { <p class="error" role="alert">{{ describe(events.error()) }}</p> }
        @if (list().length === most) { <p class="muted">Only the newest {{ most | number }} are shown. Choose fewer days to see the rest.</p> }
        <div class="table-scroll"><table class="data">
          <thead><tr><th scope="col">When</th><th scope="col">Who</th><th scope="col">What</th><th scope="col">Which</th><th scope="col">Details</th></tr></thead>
          <tbody>@for (e of eventPages.page(); track e.id) {
            <tr><td>{{ e.occurredAt + 'Z' | date }}</td><td [title]="'Id: ' + e.actorId">{{ e.actor }}</td><td>{{ words(e.action) }}</td><td>@if (e.runId) { <a [routerLink]="['/runs', e.runId]">{{ e.subject }}</a> } @else { {{ e.subject }} }</td><td class="wrap">{{ e.detail }}</td></tr>
          } @empty { <tr><td colspan="5" class="nothing">{{ events.isLoading() ? 'Loading…' : 'Nothing matches.' }}</td></tr> }</tbody>
        </table></div>
        <app-pager [paging]="eventPages" label="Pages of events" />
      </div>
    }
  `,
  styles: `input, select { height: 36px; box-sizing: border-box; margin-left: 4px; padding: 4px 10px; font: inherit; color: inherit; background: var(--mat-sys-surface-container-lowest); border: 1px solid var(--mat-sys-outline); border-radius: 4px; } .wrap { white-space: normal; }`,
})
export class Activity {
  private readonly api = inject(Api);
  private readonly session = inject(Session);
  protected readonly most = MOST;
  protected readonly describe = errorText;
  protected readonly tabs = computed<Tab[]>(() => [{ id: 'tools', name: 'Use of tools' }, ...(this.session.admin() ? [{ id: 'people', name: 'Who did what' }] : [])]);
  protected readonly tab = linkedSignal(() => this.tabs()[0]?.id ?? 'tools');
  protected readonly days = signal(90);
  protected readonly usage = resource({ params: () => this.days(), loader: ({ params }) => this.api.usage(params) });
  protected readonly usagePages = new Paging(computed(() => (this.usage.hasValue() ? this.usage.value() : [])));
  protected readonly from = signal(day(30));
  protected readonly to = signal(day(0));
  protected readonly find = signal('');
  protected readonly events = resource({
    params: () => (this.tab() === 'people' ? { from: this.from(), to: this.to(), find: this.find() } : undefined),
    loader: ({ params }) => this.api.activity(params.from, params.to, params.find),
  });
  protected readonly list = computed<ActivityEvent[]>(() => (this.events.hasValue() ? this.events.value() : []));
  protected readonly eventPages = new Paging(this.list);

  protected words(action: string): string {
    const text = action.replace('PROMOTED_LIVE', 'PUT_IN_PRODUCTION').replace('PROMOTED_SANDBOX', 'MOVED_TO_TEST').replaceAll('_', ' ').toLowerCase();
    return text.charAt(0).toUpperCase() + text.slice(1);
  }

  protected save(): void {
    const rows = this.list().map((e) => [`${e.occurredAt}Z`, e.actor, this.words(e.action), e.subject, e.detail ?? '', e.runId ?? '', e.actorId]);
    const text = [['When (UTC)', 'Who', 'What', 'Which', 'Details', 'Run', 'Id of person'], ...rows].map((r) => r.map(cell).join(',')).join('\r\n');
    download(`Activity ${this.from()} to ${this.to()}.csv`, `\ufeff${text}`, 'text/csv');
  }
}
