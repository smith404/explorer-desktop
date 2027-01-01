// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { NgTemplateOutlet } from '@angular/common';
import { Component, computed, effect, ElementRef, HostListener, inject, input, resource, signal, untracked } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { MatButtonToggle, MatButtonToggleGroup } from '@angular/material/button-toggle';
import { MatMenu, MatMenuItem, MatMenuTrigger } from '@angular/material/menu';
import { Router, RouterLink } from '@angular/router';
import { Api, errorText } from '../core/api';
import { Drafts, packageOf } from '../core/drafts';
import { Definition, Tool, Version } from '../core/models';
import { Canvas } from '../designer/canvas';
import { BenchFlow } from '../designer/bench-flow';
import { Connect } from '../designer/connect';
import { DataFlow } from '../designer/data-flow';
import { DesignState } from '../designer/design-state';
import { DragState } from '../designer/drag';
import { Findings } from '../designer/findings';
import { LimitsEditor } from '../designer/limits-editor';
import { ARRANGEMENTS } from '../designer/arrange-page';
import { Outline } from '../designer/outline';
import { FIELDS, fromLists, PALETTE, RESULTS, PaletteItem } from '../designer/palette';
import { Reviewer } from '../designer/reviewer';
import { Settings } from '../designer/settings';
import { fieldKey, shownKey } from '../flow/flow-layout';
import { FlowState } from '../flow/flow-state';
import { StepFields } from '../flow/step-fields';
import { StepFlow } from '../flow/step-flow';
import { StepResult } from '../flow/step-result';
import { download, fileName } from '../shared/download';
import { matches } from '../shared/matches';
import { PageHeader } from '../shared/page-header';
import { SaveConflict } from '../shared/save-conflict';
import { Tab, Tabs } from '../shared/tabs';
import { PageView } from '../tool-ui/page-view';
import { newestOf } from './release-path';
import { ToolState } from '../tool-ui/tool-state';

const FIRST_LISTS = 8;
const LATEST = 'latest';

type View = 'page' | 'steps' | 'try';
const WHY: Record<string, string> = {
  LIVE: 'is in production, so it cannot be changed.', SANDBOX: 'is being tested, so it cannot be changed.',
  RETIRED: 'was replaced by a newer one, so it cannot be changed.', CANCELLED: 'was cancelled, so it cannot be changed.',
};
const limit = (percent: number): number => Math.round(Math.min(80, Math.max(20, percent)));

/** The workbench: where admins design what people choose, see the data that makes, and connect it to queries. */
@Component({
  selector: 'app-designer',
  imports: [Canvas, Connect, DataFlow, Findings, LimitsEditor, MatButton, MatButtonToggle, MatButtonToggleGroup, MatMenu, MatMenuItem, MatMenuTrigger, NgTemplateOutlet, Outline, PageHeader, PageView, RouterLink, SaveConflict, Settings, StepFields, StepFlow, StepResult, Tabs],
  providers: [DesignState, DragState, Drafts, { provide: FlowState, useClass: BenchFlow }, Reviewer, ToolState],
  template: `
    <app-page-header [title]="tool()?.name ?? ''" [crumbs]="[{ name: 'Tools', link: '/tools' }]">
      <span badge class="muted">{{ stored() ? 'Version ' + stored()?.version : '' }}{{ readOnly() ? ', read only' : drafts.saving() ? ', saving…' : design.unsaved() ? ', not saved' : ', saved' }}</span>
      @if (!readOnly()) {
        <button mat-button type="button" [disabled]="!design.canUndo()" (click)="design.undo()">Undo</button>
        <button mat-button type="button" [disabled]="!design.canRedo()" (click)="design.redo()">Redo</button>
        <button mat-stroked-button type="button" [disabled]="!design.unsaved()" title="Ctrl+S" (click)="save()" data-tour-id="design-save">Save</button>
      }
      @if (state.running()) { <button mat-stroked-button type="button" (click)="state.cancel()">Stop</button> }
      <button mat-flat-button type="button" title="Ctrl+Enter" [disabled]="!runnable()" (click)="run()">{{ state.running() ? 'Running…' : 'Run' }}</button>
      @if (readOnly() && view() !== 'page') { <button mat-stroked-button type="button" (click)="change()">{{ changing() }}</button> }
      <a mat-button [routerLink]="['/tools', id(), 'manage']">Versions and release</a>
    </app-page-header>
    @if (error()) { <p class="notice problem" role="alert">{{ error() }}</p> }
    @if (drafts.theirs(); as theirs) { <app-save-conflict [theirs]="theirs" (downloaded)="downloadMine()" (loaded)="loadTheirs(theirs)" (kept)="keepMine(theirs)" /> }
    @if (design.definition(); as d) {
      <div class="views">
        <mat-button-toggle-group [value]="view()" (change)="view.set($event.value)" hideSingleSelectionIndicator aria-label="What to work on" data-tour-id="design-preview">
          @for (v of views; track v.id) { <mat-button-toggle [value]="v.id" [attr.data-shows]="v.shows">{{ v.name }}</mat-button-toggle> }
        </mat-button-toggle-group>
        @if (view() === 'page' && !readOnly()) {
          <button mat-stroked-button type="button" [matMenuTriggerFor]="arrange">Arrange the page ▾</button>
          <mat-menu #arrange="matMenu">@for (a of arrangements; track a.id) { <button mat-menu-item type="button" (click)="design.arrange(a.id)">{{ a.name }}<br /><small class="muted">{{ a.hint }}</small></button> }</mat-menu>
        }
        <span class="muted">{{ about() }}</span>
      </div>
      <div class="bench" [class.closed]="!open()" [style.--dock.%]="dock()">
        @if (view() === 'try') {
          <div class="try" data-tour-id="try-tool">
            <app-page-view [widgets]="design.widgets()" />
          </div>
        } @else if (view() === 'steps') {
          <div class="panes steps">
            <app-step-flow [readOnly]="readOnly()" [run]="state.run()" [around]="{ fields: d.inputs, uses: reviewer.review()?.uses ?? [], shown: shown() }" [item]="item()" (picked)="choose($event)" (joined)="join($event)" />
            <aside aria-label="Settings">
              @if (design.selected()) { <ng-container [ngTemplateOutlet]="settings" /> } @else if (reviewer.step(); as s) {
                <app-step-fields [readOnly]="readOnly()" />
                @if (!readOnly()) {
                  <section class="show"><h2>Show its result on the page</h2>
                    @for (item of showing(); track item.label) { <button mat-stroked-button type="button" (click)="design.showResult(s.id, item)">{{ item.label }}</button> }</section>
                }
              }
            </aside>
          </div>
        } @else {
          <div class="panes">
            <aside aria-label="Items to add" data-tour-id="design-palette">
              <app-tabs [tabs]="lefts" [(selected)]="left" label="Left side" />
              @if (left() === 'outline') { <app-outline role="tabpanel" aria-labelledby="tab-outline" /> } @else {
              <input type="search" class="find" placeholder="Find" aria-label="Find something to add" [value]="wanted()" (input)="wanted.set($any($event.target).value)" />
              @for (group of palette(); track group.name) {
                <h2 [class.in]="group.name === fieldsName || group.name === ready" [class.out]="group.name === resultsName">{{ group.name }}</h2>
                <fieldset class="plain" [disabled]="readOnly()" [attr.aria-label]="group.name">
                @for (item of group.items; track item.label) {
                  <button type="button" class="item" [title]="item.hint" (pointerdown)="drag($event, item)" (click)="add(item)"><span class="icon" aria-hidden="true">{{ item.icon }}</span>{{ item.label }}</button>
                }
                </fieldset>
                @if (group.name === ready && fields().length > group.items.length && !wanted()) { <p class="muted more">{{ fields().length - group.items.length }} more. Type to find them.</p> }
              }
              }
            </aside>
            <div class="paper">
              @if (readOnly()) {
                <div class="start fixed" role="status"><p><strong>Version {{ stored()?.version }} {{ why() }}</strong> {{ draft() ? 'Version ' + draft() + ' is in development and can be changed.' : 'To add or change fields, start a new version. Nothing changes for users until you release it.' }}</p>
                  <button mat-flat-button type="button" (click)="change()">{{ changing() }}</button></div>
              } @else if (!design.inputs().length) {
                <p class="start"><strong>Build the page that people will use.</strong> Click a field on the left, such as a dropdown, a slider or a checkbox, or drag it to where you want it.
                  Select it to set its label and choices on the right. Drag a field to move it, or drag its corner to resize it. <strong class="in">Input</strong> is what people choose. It becomes the JSON below, which queries and scripts use. <strong class="out">Output</strong> is what they get back.</p>
              }
              <app-canvas data-space="" data-tab="0" class="page" (pointerdown)="design.selectedId.set(null)" data-tour-id="design-canvas" /></div>
            <aside aria-label="Settings" data-tour-id="design-settings">
              <ng-container [ngTemplateOutlet]="settings" />
            </aside>
          </div>
        }
        <ng-template #settings>
              @if (field()) { <app-tabs [tabs]="sides" [(selected)]="side" label="About this field" /> }
              @if (field() && side() === 'data') {
                <div role="tabpanel" aria-labelledby="tab-data">@if (field(); as f) { <app-connect [field]="f" [readOnly]="readOnly()" /> }</div>
              } @else {
                @if (nearby().length) { <app-findings class="nearby" [findings]="nearby()" [here]="true" (connecting)="side.set('data')" /> }
                <fieldset class="plain" [disabled]="readOnly()" aria-label="Settings of the selected item"><app-settings [runId]="sampleRun()" (listed)="lists.reload()" /></fieldset>
              }
        </ng-template>
        <div class="split" role="separator" aria-orientation="horizontal" aria-label="Height of the lower part" tabindex="0" [attr.aria-valuenow]="dock()" aria-valuemin="20" aria-valuemax="80"
          (pointerdown)="resize($event)" (keydown.arrowup)="grow($event, 5)" (keydown.arrowdown)="grow($event, -5)"></div>
        <section class="dock" aria-label="Data and checks" data-tour-id="design-data">
          <app-tabs [tabs]="parts()" [(selected)]="part" label="Data and checks">
            <button mat-button type="button" [attr.aria-expanded]="open()" (click)="open.set(!open())">{{ open() ? 'Hide' : 'Show' }}</button>
          </app-tabs>
          @if (open()) {
            @if (part() === 'flow') {
              <div class="content" role="tabpanel" aria-labelledby="tab-flow"><app-data-flow [readOnly]="readOnly()" (again)="run(true)" /></div>
            } @else if (part() === 'limits') {
              <div class="content scroll" role="tabpanel" aria-labelledby="tab-limits"><app-limits-editor [readOnly]="readOnly()" [runId]="sampleRun()" /></div>
            } @else if (part() === 'result') {
              <div class="content scroll" role="tabpanel" aria-labelledby="tab-result">
                @if (state.error()) { <p class="error" role="alert">{{ state.error() }}</p> }
                @if (reviewer.step(); as s) {
                  <div class="chips">@for (other of reviewer.steps(); track other.id) { <button mat-button type="button" [attr.aria-pressed]="other.id === s.id" (click)="reviewer.show({ step: other.id })">{{ other.id }}</button> }
                    @if (reviewer.lastGood()) { <span class="spacer"></span><button mat-stroked-button type="button" [disabled]="!runnable()" title="Steps that did not change use their recent results, so long queries are not repeated" (click)="run(true)">Run again with recent results</button> }</div>
                  <app-step-result [step]="s" [run]="state.run()" [changed]="ranWith() ? design.definition() !== ranWith() : design.unsaved()" [readOnly]="readOnly()" />
                }
              </div>
            } @else {
              <div class="content scroll" role="tabpanel" aria-labelledby="tab-checks">
                @if (reviewer.problem()) { <p class="error" role="alert">{{ reviewer.problem() }}</p> }
                @if (reviewer.findings().length) { <app-findings [findings]="reviewer.findings()" (connecting)="side.set('data')" /> }
                @else if (!reviewer.review()) { <p class="muted" role="status">{{ reviewer.problem() ? '' : 'Checking…' }}</p> }
                @else { <p class="muted">Nothing to put right. Every field is used, and the queries work with nothing, something and everything chosen.</p> }
              </div>
            }
          }
        </section>
      </div>
    }
  `,
  styles: `
    app-page-header { margin-bottom: 8px; }
    .views { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 16px; margin-bottom: 8px; } .views .muted { flex: 1 1 200px; font: var(--mat-sys-body-small); } .views mat-button-toggle-group { flex: none; }
    .bench { display: grid; grid-template-rows: minmax(0, 1fr) 8px minmax(120px, var(--dock)); height: calc(100dvh - 204px); min-height: 560px; }
    .closed { grid-template-rows: minmax(0, 1fr) 8px auto; }
    .split { cursor: row-resize; touch-action: none; } .split::after { content: ''; display: block; width: 48px; height: 4px; margin: 2px auto; border-radius: 2px; background: var(--mat-sys-outline-variant); } .split:hover::after, .split:focus-visible::after { background: var(--mat-sys-primary); } .split:focus-visible { outline: 0; }
    .panes { display: grid; grid-template-columns: 176px minmax(0, 1fr) 316px; gap: 12px; min-height: 0; }
    .panes.steps { grid-template-columns: minmax(0, 1fr) 316px; } .show { margin-top: 20px; } .show button { margin: 0 6px 6px 0; } .chips { display: flex; flex-wrap: wrap; align-items: center; margin-bottom: 4px; } .chips [aria-pressed='true'] { background: var(--mat-sys-secondary-container); }
    aside { min-height: 0; overflow: auto; padding: 2px 6px 8px 2px; }
    aside h2 { margin: 12px 0 4px; font: var(--mat-sys-title-small); }
    h2.in, .start .in { color: var(--input-side); } h2.out, .start .out { color: var(--output-side); } small { font: var(--mat-sys-body-small); }
    .item { display: block; width: 100%; margin-bottom: 4px; padding: 6px 12px; text-align: left; font: inherit; color: inherit; cursor: grab; touch-action: none; background: var(--mat-sys-surface-container-lowest); border: 1px solid var(--mat-sys-outline-variant); border-radius: 6px; }
    .find { width: 100%; box-sizing: border-box; margin-bottom: 6px; padding: 6px 8px; font: inherit; color: inherit; background: var(--mat-sys-surface-container-lowest); border: 1px solid var(--mat-sys-outline); border-radius: 4px; } .more { margin: 0 0 8px; font: var(--mat-sys-body-small); }
    .item:hover { background: var(--mat-sys-surface-container-high); }
    .icon { display: inline-block; width: 24px; margin-right: 6px; text-align: center; font-size: 13px; color: var(--mat-sys-primary); }
    .start { margin: 8px; padding: 12px 16px; border-radius: 8px; background: var(--mat-sys-secondary-container); color: var(--mat-sys-on-secondary-container); }
    .fixed { position: sticky; top: 8px; z-index: 3; display: flex; flex-wrap: wrap; align-items: center; gap: 8px 16px; } .fixed p { flex: 1 1 280px; margin: 0; }
    .plain { all: unset; display: block; } .plain:disabled .item { cursor: not-allowed; opacity: 0.55; } .plain:disabled app-settings { opacity: 0.7; }
    .paper, .try { min-height: 0; overflow: auto; border: 1px dashed var(--mat-sys-outline); border-radius: 8px; }
    .page { padding: 8px 8px 200px; min-height: 100%; box-sizing: border-box; }
    .try { padding: 8px 12px; border-style: solid; border-color: var(--mat-sys-outline-variant); } .try > p { margin: 0 0 8px; }
    .nearby { display: block; margin-bottom: 12px; }
    aside app-tabs { margin-bottom: 12px; }
    .dock { display: flex; flex-direction: column; min-height: 0; padding: 0 16px 12px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 12px; background: var(--mat-sys-surface-container-lowest); }
    .dock app-tabs { margin-bottom: 8px; } .closed .dock { padding-bottom: 0; } .closed .dock app-tabs { margin: 0; border: 0; }
    .content { flex: 1; min-height: 0; } .scroll { overflow: auto; }
    @media (max-width: 1000px) {
      .split { display: none; } .bench { display: flex; flex-direction: column; height: auto; } .panes, .panes.steps { grid-template-columns: minmax(0, 1fr); }
      .item { display: inline-block; width: auto; margin-right: 4px; } .paper { overflow: visible; }
    }
  `,
})
export class Designer {
  private readonly api = inject(Api);
  protected readonly drafts = inject(Drafts);
  private readonly router = inject(Router);
  protected readonly design = inject(DesignState);
  protected readonly dragging = inject(DragState);
  protected readonly state = inject(ToolState);
  private readonly flow = inject(FlowState);
  private readonly element = inject<ElementRef<HTMLElement>>(ElementRef);
  readonly id = input.required<string>();
  readonly version = input.required<string>();
  protected readonly reviewer = inject(Reviewer);
  protected readonly lists = resource({ loader: () => this.api.tools('LIST') });
  protected readonly fields = computed(() => (this.lists.hasValue() ? fromLists(this.lists.value().map((l) => l.name)).items : []));
  protected readonly ready = fromLists([]).name;
  protected readonly wanted = signal('');
  protected readonly palette = computed(() => {
    const groups = PALETTE.flatMap((g) => (g.name === FIELDS ? [g, { name: this.ready, items: this.fields() }] : [g]));
    return groups.map((g) => ({ ...g, items: g.items.filter((i) => matches(this.wanted(), i.label, i.hint)).slice(0, g.name === this.ready ? FIRST_LISTS : undefined) })).filter((g) => g.items.length);
  });
  /** The field that is selected on the page. */
  protected readonly field = computed(() => this.design.inputs().find((i) => i.name === this.design.selected()?.input));
  protected readonly nearby = computed(() => this.reviewer.findings().filter((f) => f.widget && f.widget === this.design.selectedId()));
  protected readonly sides: Tab[] = [{ id: 'field', name: 'Input' }, { id: 'data', name: 'Data' }];
  protected readonly side = signal('field');
  protected readonly lefts: Tab[] = [{ id: 'add', name: 'Add' }, { id: 'outline', name: 'Outline' }];
  protected readonly left = signal('add');
  protected readonly arrangements = ARRANGEMENTS;
  protected readonly fieldsName = FIELDS;
  protected readonly resultsName = RESULTS;
  protected readonly parts = computed<Tab[]>(() => [{ id: 'flow', name: 'From choices to code' }, { id: 'result', name: 'Output of a step' }, { id: 'limits', name: 'Rules for runs', count: this.design.definition()?.limits?.length ?? 0 }, { id: 'checks', name: 'Checks', count: this.reviewer.findings().length }]);
  protected readonly part = signal('flow');
  protected readonly open = signal(true);
  /** Height of the lower part, in percent. */
  protected readonly dock = signal(40);
  protected readonly view = signal<View>('page');
  /** With each view, the part that a guided tour finds there. */
  protected readonly views: { id: View; name: string; shows: string }[] = [{ id: 'page', name: 'Page', shows: 'design-canvas' }, { id: 'steps', name: 'Steps', shows: 'step-flow' }, { id: 'try', name: 'Try it', shows: 'try-tool' }];
  protected readonly about = computed(() => ({
    page: 'What people will see. Blue is input, green is output.', steps: 'How input becomes output. Drag from one block to the next to connect them.',
    try: `The page as people see it, with test data.${this.readOnly() ? '' : ' Running it saves your changes first.'} What you choose appears below as data, and in the code.`,
  })[this.view()]);
  /** What shows results, for the picture of the steps. */
  protected readonly shown = computed(() => this.design.widgets().filter((w) => ['CHART', 'GRID', 'FIGURE', 'DOWNLOAD'].includes(w.type)));
  protected readonly showing = computed(() => PALETTE.flatMap((g) => g.items).filter((i) => (this.reviewer.step()?.type === 'DOCUMENT' ? ['DOWNLOAD'] : ['CHART', 'GRID', 'FIGURE']).includes(i.type)));
  /** What is selected in the picture, if it is not a step. */
  protected readonly item = computed(() => {
    const w = this.design.selected();
    return !w ? null : w.input ? fieldKey(w.input) : w.step ? shownKey(w.id) : null;
  });
  /** The definition that the latest run used. */
  protected readonly ranWith = signal<Definition | undefined>(undefined);
  private lastSave: Promise<boolean> = Promise.resolve(true);
  protected readonly error = signal('');
  /** The version in development, if there is one. */
  protected readonly draft = signal<number | null>(null);
  protected readonly stored = signal<Version | undefined>(undefined);
  protected readonly tool = signal<Tool | undefined>(undefined);
  protected readonly readOnly = computed(() => !!this.stored() && this.stored()?.stage !== 'DRAFT');
  protected readonly runnable = computed(() => !this.state.running() && !!this.design.definition()?.steps.length && this.stored()?.stage !== 'CANCELLED');
  /** Why this version cannot be changed. */
  protected readonly why = computed(() => WHY[this.stored()?.stage ?? ''] ?? 'can no longer be changed.');
  protected readonly changing = computed(() => (this.draft() ? `Go to version ${this.draft()} in development` : 'Change it in a new version'));

  private readonly pastRun = resource({
    params: () => this.id(),
    loader: async ({ params }) => (await this.api.runs(params)).find((r) => r.status === 'SUCCEEDED')?.id ?? null,
  });
  /** The latest finished run, which shows the settings pane what columns there are. */
  protected readonly sampleRun = computed(() => {
    const run = this.state.run()?.run;
    return run?.status === 'SUCCEEDED' ? run.id : this.pastRun.hasValue() ? this.pastRun.value() : null;
  });

  constructor() {
    // Items on the page are selected as soon as the button goes down, which is before the browser leaves the box.
    this.element.nativeElement.addEventListener('pointerdown', (event) => {
      if (event.target !== document.activeElement) {
        this.finishTyping(false);
      }
    }, { capture: true });
    effect(() => {
      const [id, version] = [this.id(), this.version()];
      untracked(() => void this.load(id, version));
    });
    effect(() => {
      const definition = this.design.definition();
      const stored = this.stored();
      if (definition && stored) {
        // Items on the canvas show real choices, so they need the inputs too.
        const source = { toolId: this.id(), version: stored.version, environment: 'SANDBOX' as const, inputs: definition.inputs, prepare: () => this.savedFirst() };
        untracked(() => this.state.open(source));
      }
    });
    // Opening a tool clears what was on show, so the earlier run is fetched only after that.
    const opened = computed(() => this.state.source()?.toolId === this.id());
    effect(() => {
      const run = this.sampleRun();
      if (opened() && run && !untracked(this.state.run)) {
        untracked(() => void this.state.follow(run));
      }
    });
  }

  /** @param version a number, or "latest" for the one in development or else the newest */
  private async load(id: string, version: string): Promise<void> {
    try {
      const versions = await this.api.versions(id);
      this.draft.set(versions.find((v) => v.stage === 'DRAFT')?.version ?? null);
      const [tool, stored] = await Promise.all([this.api.tool(id), this.api.version(id, version === LATEST ? (this.draft() ?? newestOf(versions)?.version ?? 1) : Number(version))]);
      this.tool.set(tool);
      this.stored.set(stored);
      this.design.locked.set(stored.stage !== 'DRAFT');
      this.design.open(stored.definition);
      this.drafts.theirs.set(undefined);
      this.flow.selectedId.set(this.design.definition()?.steps[0]?.id ?? null);
      this.view.set('page');
    } catch (e) {
      this.error.set(errorText(e));
    }
  }

  /** Goes to a version that can be changed, and makes one if there is none. */
  protected async change(): Promise<void> {
    try {
      const version = this.draft() ?? (await this.api.newDraft(this.id(), this.stored()?.version ?? 1)).version;
      await this.router.navigate(['/tools', this.id(), 'design', version]);
    } catch (e) {
      this.error.set(errorText(e));
    }
  }

  protected add(item: PaletteItem): void {
    this.design.add(item, this.design.spaceFor(item));
  }

  protected drag(event: PointerEvent, item: PaletteItem): void {
    if (event.button === 0 && !this.readOnly()) {
      this.dragging.track(event, item, { x: 20, y: 20 }, (drop) => this.design.add(item, { parent: drop.parent, tab: drop.tab }, drop));
    }
  }

  /** Saves what is there once the save before it is done, because each save continues from the one before. */
  protected save(): Promise<boolean> {
    this.lastSave = this.lastSave.then(() => !this.design.unsaved() || this.store());
    return this.lastSave;
  }

  private async store(): Promise<boolean> {
    const [stored, definition] = [this.stored(), this.design.definition()];
    if (!stored || !definition) {
      return false;
    }
    this.error.set('');
    try {
      const saved = await this.drafts.save(this.id(), stored, definition);
      if (saved && this.stored() === stored) {
        this.stored.set(saved.version);
        this.design.markSaved(definition);
      }
      return !!saved;
    } catch (e) {
      this.error.set(errorText(e));
      return false;
    }
  }

  protected downloadMine(): void {
    const [tool, stored, definition] = [this.tool(), this.stored(), this.design.definition()];
    if (tool && stored && definition) {
      download(fileName(tool.name, '.json'), packageOf(tool, stored, definition));
    }
  }

  protected loadTheirs(theirs: Version): Promise<void> {
    return this.load(this.id(), String(theirs.version));
  }

  /** Saves the changes made here over what someone else saved, or in a new version if theirs can no longer be changed. */
  protected async keepMine(theirs: Version): Promise<void> {
    this.error.set('');
    try {
      const place = await this.drafts.placeForMine(this.id(), theirs);
      this.stored.set(place);
      // Asked for even if everything here was undone, because what is stored is still different.
      this.lastSave = this.lastSave.then(() => this.store());
      if ((await this.lastSave) && place.version !== theirs.version) {
        await this.router.navigate(['/tools', this.id(), 'design', place.version]);
      }
    } catch (e) {
      this.error.set(errorText(e));
    }
  }

  /** @param reuse uses the recent results of steps that did not change */
  protected async run(reuse = false): Promise<void> {
    this.open.set(true);
    this.part.set('result');
    if (this.state.missing().length) {
      this.view.set('try');
      this.state.error.set(`To run it, first choose ${this.state.missing().join(', ')} in the page above`);
      return;
    }
    await this.state.start(reuse);
  }

  /** Something was chosen in the picture of the steps. */
  protected choose(key: string): void {
    const widget = this.design.widgets().find((w) => key === shownKey(w.id) || (w.input && key === fieldKey(w.input)));
    if (widget) {
      this.design.reveal(widget.id);
    } else {
      this.design.selectedId.set(null);
    }
  }

  /** A field that is dragged to a step still needs to know what to do there, so that is asked. A result can be shown straight away. */
  protected join({ from, to }: { from: string; to: string }): void {
    this.choose(from.startsWith('field:') ? from : to);
    if (from.startsWith('field:')) {
      this.reviewer.show({ step: to });
      this.side.set('data');
      this.part.set('flow');
    } else {
      this.design.update(this.design.selectedId() ?? '', (w) => (w.step = from));
    }
  }

  protected resize(event: PointerEvent): void {
    const bench = this.element.nativeElement.querySelector('.bench')?.getBoundingClientRect();
    if (bench && event.button === 0) {
      event.preventDefault();
      this.dragging.follow(event, (e) => this.dock.set(limit(((bench.bottom - e.clientY) / bench.height) * 100)), () => undefined);
    }
  }

  protected grow(event: Event, by: number): void {
    event.preventDefault();
    this.dock.update((d) => limit(d + by));
  }

  /** Most boxes pass on their text only when they are left. So they are left before something else is selected, saved or run. */
  private finishTyping(back: boolean): void {
    const box = document.activeElement;
    if (this.element.nativeElement.contains(box) && (box instanceof HTMLInputElement || (back && box instanceof HTMLTextAreaElement))) {
      box.blur();
      if (back) {
        box.focus({ preventScroll: true });
      }
    }
  }

  /** A run uses what is saved, so changes are saved before it. */
  private async savedFirst(): Promise<boolean> {
    const saved = this.readOnly() || !this.design.unsaved() || (await this.save());
    this.ranWith.set(this.design.definition());
    return saved;
  }

  @HostListener('window:beforeunload', ['$event'])
  protected warn(event: BeforeUnloadEvent): void {
    if (this.design.wouldLose() && !this.readOnly()) {
      event.preventDefault();
    }
  }

  canLeave(): boolean {
    return this.readOnly() || !this.design.wouldLose() || confirm('Leave without saving your changes?');
  }

  @HostListener('window:keydown', ['$event'])
  protected shortcut(event: KeyboardEvent): void {
    const command = event.ctrlKey || event.metaKey;
    if (command && (event.key === 'Enter' || event.key.toLowerCase() === 's')) {
      this.finishTyping(true);
    }
    if (command && event.key.toLowerCase() === 's') {
      event.preventDefault();
      if (!this.readOnly()) {
        void this.save();
      }
    } else if (command && event.key === 'Enter' && this.runnable()) {
      event.preventDefault();
      void this.run();
    } else if (!this.readOnly()) {
      this.design.shortcut(event);
    }
  }
}
