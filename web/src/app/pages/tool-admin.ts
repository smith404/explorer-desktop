// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DatePipe } from '@angular/common';
import { afterNextRender, Component, computed, effect, HostListener, inject, Injector, input, linkedSignal, resource, signal, viewChild } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { MatMenu, MatMenuItem, MatMenuTrigger } from '@angular/material/menu';
import { Router, RouterLink } from '@angular/router';
import { Api, errorText } from '../core/api';
import { Drafts, packageOf } from '../core/drafts';
import { givesRows } from '../flow/step-types';
import { Definition, InputValues, RunDetail, Stage, ToolForm, Version, VersionSummary } from '../core/models';
import { download, fileName } from '../shared/download';
import { PageHeader } from '../shared/page-header';
import { SaveConflict } from '../shared/save-conflict';
import { Status } from '../shared/status';
import { Tab, Tabs } from '../shared/tabs';
import { ToolView } from '../tool-ui/tool-view';
import { DefinitionEditor } from './definition-editor';
import { newestOf, ReleasePath } from './release-path';

/** Tests, promotes and exports the versions of a tool, which is built in the workbench. A shared list has no workbench, so it is also edited here. */
@Component({
  selector: 'app-tool-admin',
  imports: [DatePipe, DefinitionEditor, MatButton, MatMenu, MatMenuItem, MatMenuTrigger, PageHeader, ReleasePath, RouterLink, SaveConflict, Status, Tabs, ToolView],
  providers: [Drafts],
  template: `
    @if (data.hasValue()) {
      @let tool = data.value().tool;
      <app-page-header [title]="tool.name" [about]="isList() ? tool.description : 'Versions and release. Try a version, then move it towards production.'" [crumbs]="isList() ? [{ name: 'Shared lists', link: '/lists' }] : [{ name: 'Tools', link: '/tools' }]">
        @if (selected(); as version) { <span badge class="version">Version {{ version.version }} <app-status [value]="version.stage" /></span> }
        @if (selected(); as version) {
          @if (!isList()) {
            <a mat-flat-button [routerLink]="['/tools', id(), 'design', version.version]" data-tour-id="open-designer">{{ version.stage === 'DRAFT' ? 'Open the workbench' : 'See it in the workbench' }}</a>
          } @else if (version.stage === 'DRAFT') {
            @if (unsaved()) { <span class="muted" role="status">Not saved</span> }
            @if (editor()?.canTest()) { <button mat-button type="button" [disabled]="drafts.saving()" (click)="editor()?.test()" data-tour-id="test-draft">Save and test</button> }
            <button mat-stroked-button type="button" [disabled]="drafts.saving()" (click)="editor()?.save()" data-tour-id="save-draft">Save</button>
          }
        }
        <button mat-stroked-button type="button" [matMenuTriggerFor]="more">More <span aria-hidden="true">▾</span></button>
        <mat-menu #more="matMenu">
          @if (!isList() && tool.liveVersion) { <a mat-menu-item [routerLink]="['/tools', id()]">Open it as users see it</a> }
          <button mat-menu-item type="button" [disabled]="!selected()" (click)="export()">Export this version</button>
          <a mat-menu-item routerLink="/transfer">Import a file</a>
        </mat-menu>
      </app-page-header>
      <app-release-path [versions]="data.value().versions" [selected]="selected()?.version" [unsaved]="unsaved()" [what]="isList() ? 'list' : 'tool'"
        (opened)="look($event)" (promoted)="promote($event.version, $event.target)" (copied)="draftFrom($event)" (cancelled)="cancel($event)" />
    }
    @if (error()) { <div class="notice problem" role="alert">{{ error() }}</div> }
    @if (drafts.theirs(); as theirs) { <app-save-conflict [theirs]="theirs" (downloaded)="downloadMine()" (loaded)="loadTheirs(theirs)" (kept)="keepMine(theirs)" /> }
    @if (selected(); as version) {
      @if (problems().length) {
        <div class="notice problem" role="alert"><strong>To put right before this can be promoted</strong><ul>@for (problem of problems(); track problem) { <li>{{ problem }}</li> }</ul></div>
      }
      <app-tabs [tabs]="tabs()" [selected]="tab()" (selectedChange)="show($event)" />
      <!-- Parts that are not on show stay, so that edits, undo and test results are kept. -->
      @if (isList()) {
      <div role="tabpanel" aria-labelledby="tab-values" [hidden]="tab() !== 'values'">
        @if (version.stage !== 'DRAFT') {
          <div class="notice"><span>{{ fixed(version.stage) }}</span>
            <button mat-button type="button" (click)="draftFrom(version.version)">New version from this</button></div>
        }
        <app-definition-editor [definition]="version.definition" [readOnly]="version.stage !== 'DRAFT'" [run]="testRun()" [configuration]="configuration()" (saved)="store($event)" (tested)="test($event)" />
      </div>
      }
      <div role="tabpanel" aria-labelledby="tab-test" [hidden]="tab() !== 'test'" data-tour-id="test-area">
        <p class="muted">{{ version.stage === 'LIVE' ? 'Runs on production data.' : 'Runs on test data, and looks as its users will see it.' }}
          @if (unsaved()) { This uses the version as it was last saved. }</p>
        @if (version.definition.steps.length) {
          @if (form(); as form) { <app-tool-view [form]="form" [version]="version.version" (shown)="run.set($event)" (chosen)="configuration.set($event)" /> }
        } @else { <p class="panel nothing">There is nothing to run until a step has been added and saved.</p> }
      </div>
    }
    @if (data.hasValue()) {
      <div role="tabpanel" aria-labelledby="tab-versions" [hidden]="tab() !== 'versions'">
        <div class="panel">
          <p class="muted">Every version is kept. Start a new version from any of them, or put an earlier one back into production. Users only ever get the version in production.</p>
          <div class="table-scroll" data-tour-id="tool-versions">
            <table class="data">
              <thead><tr><th scope="col">Version</th><th scope="col">Stage</th><th scope="col">Author</th><th scope="col">Promoted</th><th scope="col">Actions</th></tr></thead>
              <tbody>
                @for (v of data.value().versions; track v.version) {
                  <tr [class.current]="v.version === selected()?.version">
                    <td>{{ v.version }}</td>
                    <td><app-status [value]="v.stage" /></td>
                    <td>{{ v.author }}</td>
                    <td>{{ v.promotedAt ? v.promotedBy + ', ' + (v.promotedAt + 'Z' | date) : '' }}</td>
                    <td>
                      @if (isList()) { <button mat-button type="button" (click)="look(v.version)">Open</button> } @else {
                        <a mat-button [routerLink]="['/tools', id(), 'design', v.version]">Workbench</a>
                        @if (v.stage !== 'CANCELLED') { <button mat-button type="button" (click)="tryOut(v.version)">{{ v.stage === 'LIVE' ? 'Run' : 'Test' }}</button> }
                      }
                      @if (v.stage !== 'DRAFT') { <button mat-button type="button" (click)="draftFrom(v.version)">New version from this</button> }
                      @if (v.stage === 'RETIRED') { <button mat-button type="button" (click)="promote(v, 'LIVE')">Restore to production</button> }
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
        </div>
      </div>
    }
  `,
  styles: `
    .current td:first-child { box-shadow: inset 3px 0 var(--mat-sys-primary); font-weight: 600; }
    .version { white-space: nowrap; color: var(--mat-sys-on-surface-variant); }
    p.muted { margin: 0 0 12px; }
  `,
})
export class ToolAdmin {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  protected readonly drafts = inject(Drafts);
  readonly id = input.required<string>();
  /** The tab to start with, from the address, so that it is kept when the page is loaded again. */
  readonly part = input<string>();
  protected readonly data = resource({
    params: () => this.id(),
    loader: async ({ params }) => ({ tool: await this.api.tool(params), versions: await this.api.versions(params) }),
  });
  protected readonly selected = signal<Version | undefined>(undefined);
  protected readonly problems = signal<string[]>([]);
  protected readonly error = signal('');
  private readonly injector = inject(Injector);
  private readonly view = viewChild(ToolView);
  protected readonly editor = viewChild(DefinitionEditor);
  /** Only the values of a list are changed here. */
  protected readonly unsaved = computed(() => this.editor()?.unsaved() ?? false);
  protected readonly run = signal<RunDetail | undefined>(undefined);
  protected readonly configuration = signal<InputValues>({});
  /** The run on show, if it was of the version being edited. */
  protected readonly testRun = computed(() => (this.run()?.run.version === this.selected()?.version ? this.run() : undefined));
  protected readonly isList = computed(() => this.data.hasValue() && this.data.value().tool.kind === 'LIST');
  /** A list whose values are typed has nothing to run. */
  protected readonly tabs = computed<Tab[]>(() => {
    const test = (this.isList() && !this.selected()?.definition.steps.length) || this.selected()?.stage === 'CANCELLED' ? [] : [{ id: 'test', name: this.selected()?.stage === 'LIVE' ? 'Run' : 'Test' }];
    const versions = { id: 'versions', name: 'Versions', count: this.data.hasValue() ? this.data.value().versions.length : 0 };
    return this.isList() ? [{ id: 'values', name: 'Values' }, ...test, versions] : [versions, ...test];
  });
  private readonly first = computed(() => this.tabs()[0]?.id ?? 'versions');
  private readonly wanted = linkedSignal(() => this.part() ?? this.first());
  protected readonly tab = computed(() => (this.tabs().some((t) => t.id === this.wanted()) ? this.wanted() : this.first()));
  protected readonly form = computed<ToolForm | undefined>(() => {
    const version = this.selected();
    return version && this.data.hasValue() ? {
      tool: this.data.value().tool, version: version.version, environment: version.stage === 'LIVE' ? 'LIVE' : 'SANDBOX',
      inputs: version.definition.inputs, steps: version.definition.steps.map((s) => s.id), documents: version.definition.steps.filter((s) => !givesRows(s)).map((s) => s.id), page: version.definition.page ?? null, values: null,
    } : undefined;
  });

  constructor() {
    effect(() => {
      const newest = this.data.hasValue() ? newestOf(this.data.value().versions) : undefined;
      if (newest && !this.selected()) {
        void this.open(newest.version);
      }
    });
  }

  protected show(tab: string): void {
    this.wanted.set(tab);
    void this.router.navigate([], { queryParams: { part: tab === this.first() ? null : tab }, replaceUrl: true });
  }

  protected fixed(stage: Stage): string {
    return { DRAFT: '', SANDBOX: 'This version is in test, so it cannot be changed.', LIVE: 'This version is in production, so it cannot be changed.', RETIRED: 'This version was replaced, so it cannot be changed.', CANCELLED: 'This version was cancelled, so it cannot be changed or run.' }[stage];
  }

  /** Chooses a version. For a list, it also shows its values. */
  protected async look(version: number): Promise<void> {
    await this.open(version);
    if (this.isList() && this.selected()?.version === version) {
      this.show('values');
    }
  }

  protected async tryOut(version: number): Promise<void> {
    await this.open(version);
    this.show('test');
  }

  protected open(version: number): Promise<void> {
    if (!this.canLeave()) {
      return Promise.resolve();
    }
    return this.attempt(() => this.fetch(version));
  }

  private async fetch(version: number): Promise<void> {
    this.selected.set(await this.api.version(this.id(), version));
    this.problems.set([]);
    this.drafts.theirs.set(undefined);
  }

  @HostListener('window:beforeunload', ['$event'])
  protected warn(event: BeforeUnloadEvent): void {
    if (this.unsaved()) {
      event.preventDefault();
    }
  }

  canLeave(): boolean {
    return !this.unsaved() || confirm('Leave without saving your changes?');
  }

  /** Saves a list, then runs its steps. */
  protected async test(definition: Definition): Promise<void> {
    if (!(await this.store(definition)) || this.problems().length) {
      return;
    }
    // The first save of a new draft is what makes the test area appear.
    await new Promise<void>((done) => afterNextRender(() => done(), { injector: this.injector }));
    const problem = await this.view()?.start();
    if (problem) {
      this.error.set(problem);
      this.show('test');
    }
  }

  /** Returns true if it was saved. */
  protected async store(definition: Definition): Promise<boolean> {
    const version = this.selected();
    let done = false;
    await this.attempt(async () => {
      const saved = version && (await this.drafts.save(this.id(), version, definition));
      if (saved && this.selected() === version) {
        this.selected.set(saved.version);
        this.problems.set(saved.problems);
        done = true;
      }
    });
    return done;
  }

  protected downloadMine(): void {
    const [version, definition] = [this.selected(), this.editor()?.current()];
    if (version && definition && this.data.hasValue()) {
      download(fileName(this.data.value().tool.name, '.json'), packageOf(this.data.value().tool, version, definition));
    }
  }

  protected loadTheirs(theirs: Version): Promise<void> {
    return this.attempt(async () => {
      await this.fetch(theirs.version);
      this.data.reload();
    });
  }

  /** Saves the changes made here over what someone else saved, or in a new version if theirs can no longer be changed. */
  protected keepMine(theirs: Version): Promise<void> {
    return this.attempt(async () => {
      const place = await this.drafts.placeForMine(this.id(), theirs);
      // The editor keeps what it has, because the definition stays the same.
      this.selected.update((mine) => mine && { ...place, definition: mine.definition });
      this.editor()?.save();
      this.data.reload();
    });
  }

  protected promote(version: VersionSummary, target: Stage): Promise<void> {
    if (target === 'LIVE' && !confirm(`Move version ${version.version} to production? Everyone will use it from now on.`)) {
      return Promise.resolve();
    }
    return this.attempt(async () => {
      await this.api.promote(this.id(), version.version, target);
      this.data.reload();
      await this.open(version.version);
    });
  }

  /** Gives up a version, then shows the newest that is left. */
  protected cancel(version: VersionSummary): Promise<void> {
    if (!confirm(`Cancel version ${version.version}? It stays in the list of versions, and you can start a new version from it later. Users are not affected.`)) {
      return Promise.resolve();
    }
    return this.attempt(async () => {
      await this.api.cancelVersion(this.id(), version.version);
      const left = this.data.hasValue() ? this.data.value().versions.filter((v) => v.version !== version.version) : [];
      this.data.reload();
      await this.fetch((newestOf(left) ?? version).version);
    });
  }

  /** Saves a file that can be edited elsewhere and imported again. */
  protected export(): Promise<void> {
    return this.attempt(async () => {
      if (this.unsaved()) {
        throw new Error('Save your changes first, so that they are in the export.');
      }
      const name = this.data.hasValue() ? this.data.value().tool.name : '';
      download(fileName(name, '.json'), await this.api.exportPackage([this.id()], true, this.selected()?.version));
    });
  }

  /** Copies a version into development, in place of what is there if the user agrees. A tool is then changed in the workbench. */
  protected draftFrom(version: number): Promise<void> {
    const before = this.data.hasValue() ? this.data.value().versions.find((v) => v.stage === 'DRAFT') : undefined;
    if (before && !confirm(`Version ${before.version} is already in development. Replace what is in it with a copy of version ${version}? Its changes are lost.`)) {
      return Promise.resolve();
    }
    return this.attempt(async () => {
      if (before) {
        const [from, draft] = await Promise.all([this.api.version(this.id(), version), this.api.version(this.id(), before.version)]);
        const { revision, problems } = await this.api.saveDraft(this.id(), draft, from.definition);
        this.selected.set({ ...draft, revision, definition: from.definition });
        this.problems.set(problems);
      } else {
        this.selected.set(await this.api.newDraft(this.id(), version));
        this.problems.set([]);
      }
      if (this.isList()) {
        this.data.reload();
        this.show('values');
      } else {
        await this.router.navigate(['/tools', this.id(), 'design', this.selected()?.version]);
      }
    });
  }

  private async attempt(action: () => Promise<void>): Promise<void> {
    this.error.set('');
    try {
      await action();
    } catch (e) {
      this.error.set(errorText(e));
    }
  }
}
