// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, effect, inject, input, output, untracked } from '@angular/core';
import { Router } from '@angular/router';
import { InputValues, RunDetail, ToolForm } from '../core/models';
import { FilterBar } from './filter-bar';
import { PageView } from './page-view';
import { ScenarioBar } from './scenario-bar';
import { standardPage } from './standard-page';
import { ToolState } from './tool-state';

/** A tool as its users see it. */
@Component({
  selector: 'app-tool-view',
  imports: [FilterBar, PageView, ScenarioBar],
  providers: [ToolState],
  template: `@if (scenarios() && !closed() && !resultsOnly()) { <app-scenario-bar [toolId]="form().tool.id" [first]="scenario()" /> }<app-page-view [widgets]="page().widgets" data-tour-id="tool-page" /><app-filter-bar />`,
  styles: `:host { display: block; }`,
})
export class ToolView {
  private readonly state = inject(ToolState);
  private readonly router = inject(Router);
  readonly form = input.required<ToolForm>();
  /** Runs this version instead of the live one. */
  readonly version = input<number | null>(null);
  /** Shows an old run that cannot be repeated. */
  readonly closed = input(false);
  /** For someone who may not run anything. */
  readonly resultsOnly = input(false);
  /** Shows this run, and keeps the address up to date so that it can be shared. */
  readonly run = input<string | undefined>(undefined);
  readonly linkRuns = input(false);
  /** Offers to keep choices under a name. */
  readonly scenarios = input(false);
  /** A scenario to start with. */
  readonly scenario = input<string>();
  /** Reports the run on show, and each change to it. */
  readonly shown = output<RunDetail | undefined>();
  /** Reports what is chosen on the page. */
  readonly chosen = output<InputValues>();
  protected readonly page = computed(() => (this.form().page?.widgets.length ? this.form().page : null) ?? standardPage(this.form().inputs, this.form().steps, this.form().documents));

  constructor() {
    effect(() => this.shown.emit(this.state.run()));
    effect(() => this.chosen.emit(this.state.values()));
    effect(() => {
      const form = this.form();
      const source = { toolId: form.tool.id, version: this.version(), environment: form.environment, lockedResults: form.lockedResults, inputs: form.inputs, closed: this.closed(), resultsOnly: this.resultsOnly(), privateRuns: form.privateRuns !== false };
      untracked(() => this.state.open(source, form.values));
    });
    effect(() => {
      const run = this.run();
      if (run && untracked(() => this.state.run()?.run.id) !== run) {
        untracked(() => void this.state.follow(run));
      }
    });
    effect(() => {
      const run = this.state.run()?.run.id;
      if (this.linkRuns() && run && run !== untracked(this.run)) {
        void this.router.navigate([], { queryParams: { run }, replaceUrl: true });
      }
    });
  }

  /** Runs the tool. Returns why it could not start, if it could not. */
  async start(): Promise<string | null> {
    if (this.state.missing().length) {
      return `To test, first choose ${this.state.missing().join(', ')} below`;
    }
    if (this.state.running()) {
      return 'The last test is still running';
    }
    await this.state.start();
    return this.state.error() || null;
  }
}
