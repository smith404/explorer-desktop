// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DatePipe } from '@angular/common';
import { Component, computed, inject, input, linkedSignal, resource, signal, untracked } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { Router, RouterLink } from '@angular/router';
import { Api, errorText } from '../core/api';
import { RunDetail } from '../core/models';
import { Session } from '../core/session';
import { CopyLink } from '../shared/copy-link';
import { PageHeader } from '../shared/page-header';
import { ToolView } from '../tool-ui/tool-view';

interface Opened {
  id: string;
  run?: string;
  asked: number;
}

/** Where people use a tool. */
@Component({
  selector: 'app-tool',
  imports: [CopyLink, DatePipe, MatButton, PageHeader, RouterLink, ToolView],
  template: `
    @if (form.error()) {
      <p class="notice problem" role="alert">{{ describe(form.error()) }}</p>
      @if (session.editsTools()) { <a mat-button [routerLink]="['/tools', id(), 'manage']">Versions and release</a> }
    } @else if (loaded(); as form) {
      <app-page-header [title]="form.tool.name" [about]="form.tool.description" [crumbs]="[{ name: 'Tools', link: '/tools' }]">
        @if (run()) {
          <app-copy-link outlined [path]="'/tools/' + id() + '?run=' + run()" [hint]="shown()?.run?.privateRun ? 'Others cannot open these results while the run is private' : 'Opens these results, for anyone who may see results'" />
          <a mat-stroked-button [routerLink]="['/runs', run()]">Run details</a>
        }
        @else if (mine.hasValue() && mine.value(); as last) {
          <button mat-stroked-button type="button" [title]="'From ' + (last.requestedAt + 'Z' | date)" (click)="show(last.id)">{{ last.status === 'SUCCEEDED' ? 'Show my last results' : 'Show my run in progress' }}</button>
        }
        @if (session.editsTools()) {
          <a mat-stroked-button [routerLink]="['/tools', id(), 'design', 'latest']">Workbench</a>
          <a mat-stroked-button [routerLink]="['/tools', id(), 'manage']">Versions and release</a>
        }
      </app-page-header>
      @if (!session.runs()) {
        <p class="notice">{{ !run() ? 'There are no results of this tool to look at yet.' : replaced() ? 'These results are from version ' + form.version + ', which has been replaced.' : 'You are looking at the results of an earlier run.' }}
          <a routerLink="/runs" [queryParams]="{ find: form.tool.name }">All results of this tool</a></p>
      } @else if (replaced()) {
        <p class="notice">This run used version {{ form.version }}. <a [routerLink]="['/tools', id()]">Open the current version</a></p>
      } @else if (form.environment === 'SANDBOX') { <p class="notice">This is a test run of version {{ form.version }}.</p> }
      <app-tool-view [form]="form" [version]="form.environment === 'SANDBOX' ? form.version : null" [run]="run()" [closed]="replaced()" [resultsOnly]="!session.runs()" [linkRuns]="true" [scenarios]="form.environment === 'LIVE'" [scenario]="scenario()" (shown)="shown.set($event)" />
    }
  `,
})
export class ToolPage {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  protected readonly session = inject(Session);
  readonly id = input.required<string>();
  /** An earlier run to show, from the address. */
  readonly run = input<string>();
  /** Named choices to start with, from the address. */
  readonly scenario = input<string>();
  /** The run on the page. */
  protected readonly shown = signal<RunDetail | undefined>(undefined);
  /** Counts how often an earlier run was asked for on this page. Its choices must be loaded too. */
  private readonly asked = signal(0);
  /** This person's own newest run, offered until a run is on show. */
  protected readonly mine = resource({
    params: () => (this.session.runs() && !this.run() ? this.id() : undefined),
    loader: async ({ params }) => this.api.latestRun(params),
  });
  /** What to load. A run that was started here changes the address too, which must not load the page again. */
  private readonly opened = linkedSignal<Opened, Opened>({
    source: () => ({ id: this.id(), run: this.run(), asked: this.asked() }),
    computation: (now, before) => {
      const same = before?.source.id === now.id && before.source.asked === now.asked;
      const startedHere = !!now.run && now.run === untracked(this.shown)?.run.id;
      return same && (!before.source.run || before.source.run === now.run || startedHere) ? before.value : now;
    },
  });
  protected readonly form = resource({
    params: () => this.opened(),
    loader: async ({ params }) => {
      const run = params.run ?? (this.session.runs() ? undefined : await this.latest(params.id));
      return run ? this.api.runForm(run) : this.api.form(params.id);
    },
  });
  protected readonly loaded = computed(() => (this.form.hasValue() ? this.form.value() : undefined));
  /** A version that went live or was replaced after this run would now use other data or other steps. */
  protected readonly replaced = computed(() => {
    const form = this.loaded();
    return !!form && !!this.run() && (form.environment === 'LIVE') !== (form.version === form.tool.liveVersion);
  });
  protected readonly describe = errorText;

  protected async show(run: string): Promise<void> {
    await this.router.navigate([], { queryParams: { run }, replaceUrl: true });
    this.asked.update((n) => n + 1);
  }

  /** Someone who cannot run tools starts with the newest result there is. */
  private async latest(id: string): Promise<string | undefined> {
    const run = (await this.api.runs(id)).find((r) => r.status === 'SUCCEEDED')?.id;
    if (run) {
      await this.router.navigate([], { queryParams: { run }, replaceUrl: true });
    }
    return run;
  }
}
