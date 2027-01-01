// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, effect, inject, input, output, resource, Signal, signal, untracked, viewChild } from '@angular/core';
import { Api } from '../core/api';
import { DataSource, StepSpec } from '../core/models';
import { DocumentSettings } from '../flow/document-settings';
import { FlowState } from '../flow/flow-state';
import { earlierResults } from '../flow/step-columns';
import { isQuery, kindOf, mentions } from '../flow/step-types';
import { ToolState } from '../tool-ui/tool-state';
import { CodeBox } from './code-box';
import { Usable } from './completion';
import { DesignState } from './design-state';
import { Reviewer } from './reviewer';
import { groovy, starter } from './snippets';

/** Follows choices from the page: the data they make, the step that uses it, and the query that comes out. */
@Component({
  selector: 'app-data-flow',
  imports: [CodeBox, DocumentSettings],
  template: `
    <div class="tried" role="group" aria-label="Choices to look at">
      <span class="muted">With</span>
      @for (t of reviewer.trials(); track t.id) {
        <button type="button" class="chip" [attr.aria-pressed]="t.id === reviewer.trial().id" [title]="reviewer.trouble(t.id)" (click)="reviewer.trialId.set(t.id)">
          {{ t.name }} @if (reviewer.review()) { <span [class]="reviewer.trouble(t.id) ? 'bad' : 'good'">{{ reviewer.trouble(t.id) ? '✕' : '✓' }}</span> }</button>
      }
      <span class="spacer"></span>
      <span class="muted">Step</span>
      @for (s of reviewer.steps(); track s.id) {
        <button type="button" class="chip" [attr.aria-pressed]="s.id === step()?.id" (click)="reviewer.show({ step: s.id })">{{ s.id }}
          @if (wrong(s)) { <span class="bad" aria-label="has a problem">✕</span> }</button>
      }
      @if (!readOnly() && sources().length) {
        <select aria-label="Add a step" #add (change)="addStep(add.value); add.value = ''"><option value="">+ Add a step</option>
          @for (s of sources(); track s.name) { <option [value]="s.name">Query on {{ s.name }}{{ s.description ? ': ' + s.description : '' }}</option> }
          <option [value]="script">Groovy script</option></select>
      }
    </div>
    <div class="flow" [class.document]="step()?.type === 'DOCUMENT'">
      <section aria-label="Data"><h3>1. Input: what people choose, as JSON</h3>
        <div class="json"><div>{{ '{' }}</div>
          @for (line of data(); track line.name; let last = $last) {
            <div class="pair" [class.mine]="line.name === selected()">
              <span class="label">{{ line.label }}</span>
              @if (line.reference) { <button type="button" class="use" [disabled]="readOnly()" [title]="'Put ' + line.reference + ' where the cursor is'" (mousedown)="$event.preventDefault()" (click)="insert(line.reference)">{{ line.reference }}</button> }
              <button type="button" class="value" [title]="'Select ' + line.label + ' on the page'" (click)="select(line.name)"><b>"{{ line.name }}"</b>: {{ line.value }}{{ last ? '' : ',' }}</button>
            </div>
          } @empty { <div class="muted note">Add an input to the page, and what people choose in it appears here.</div> }
          <div>{{ '}' }}</div>
          @for (e of usable().earlier; track e.id) {
            <div class="pair earlier"><span class="label">Result of {{ e.id }}</span>
              @if (step(); as s) { <button type="button" class="use" [disabled]="readOnly()" [title]="'Put it where the cursor is'" (mousedown)="$event.preventDefault()" (click)="insert(read(s, e.id))">{{ read(s, e.id) }}</button> }
              <span class="value">{{ e.names.length ? e.names.join(', ') : 'Run the tool to see its columns' }}</span></div>
          }
        </div>
      </section>
      <section aria-label="Step"><h3>2. Step{{ step() ? ': ' + step()?.id : '' }}</h3>
        @if (step(); as s) {
          @for (id of [s.id]; track id) {
            @if (s.type === 'DOCUMENT') {
              <div class="scroll">
                @if (!readOnly() && made()) {
                  <p class="again"><button type="button" class="chip" [disabled]="state.running()" (click)="again.emit()">Save and make it again</button>&ngsp;<span class="muted">This uses the results of recent queries, so they are not repeated.</span></p>
                }
                <app-document-settings [step]="s" [readOnly]="readOnly()" [run]="state.run()" [earlier]="reviewer.lastGood()" /></div>
            } @else if (s.type === 'LIST') {
              <select aria-label="Shared list" [disabled]="readOnly()" (change)="design.setCode(s.id, $any($event.target).value)"><option value="">Choose a list…</option>
                @for (name of lists(); track name) { <option [value]="name" [selected]="name === s.code">{{ name }}</option> }</select>
              <p class="muted note">{{ hint(s) }}</p>
            } @else {
              <app-code-box #box [code]="s.code" [type]="s.type" [name]="selected()" [usable]="usable()" [faults]="faults()" [readOnly]="readOnly()" [label]="'Text of ' + s.id" [hint]="hint(s)"
                (changed)="design.setCode(s.id, $event, true)" (picked)="pick($event)" />
              @if (!readOnly()) {
                <p class="muted note">@if (s.type === 'SCRIPT' && !s.code.trim()) { <button type="button" class="chip" (click)="start(s)">Start with an example</button> } Names are suggested as you type. Ctrl+Space shows them all.</p>
              }
            }
          }
        } @else { <p class="muted note">There is no step yet. Choose <strong>Add a step</strong> above to say where the data comes from.</p> }
      </section>
      @if (step()?.type !== 'DOCUMENT') {
        <section aria-label="Outcome"><h3>3. {{ step()?.type === 'SCRIPT' ? 'What the script receives' : 'What is sent to the data source' }}</h3>
          @if (step()?.type === 'SCRIPT') {
            @if (object(); as text) { <pre class="code" tabindex="0" aria-label="Object with these choices">{{ text }}</pre> } @else { <p class="error note">{{ refused() }}</p> }
          } @else if (outcome(); as o) {
            @if (o.problem) { <p [class]="o.waiting ? 'muted note' : 'error note'" role="status">{{ o.problem }}</p> }
            @if (o.query) { <pre class="code" tabindex="0" aria-label="Query with these choices">{{ o.query }}</pre> }
          } @else if (step(); as s) {
            <p class="note" [class.error]="refused()" [class.muted]="!refused()">{{ refused() || (asks(s) ? 'Write a query to see it with these choices.' : 'This step reads the values of a shared list.') }}</p>
          }
        </section>
      }
    </div>
  `,
  styles: `
    :host { display: flex; flex-direction: column; gap: 8px; min-height: 0; height: 100%; }
.json { border-left: 4px solid var(--input-side); }
    .tried { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
    .chip, select { padding: 4px 12px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 14px; font: var(--mat-sys-body-small); color: inherit; background: var(--mat-sys-surface-container-lowest); cursor: pointer; }
    select { max-width: 150px; } .chip[aria-pressed='true'] { border-color: var(--mat-sys-primary); background: var(--mat-sys-secondary-container); }
    .chip:focus-visible, .json button:focus-visible { outline: 2px solid var(--mat-sys-primary); }
    .good { color: light-dark(#137333, #81c995); } .bad { color: var(--mat-sys-error); font-weight: 700; }
    .flow { flex: 1; min-height: 0; display: grid; grid-template-columns: minmax(0, 4fr) minmax(0, 6fr) minmax(0, 4fr); gap: 16px; } .document { grid-template-columns: minmax(0, 4fr) minmax(0, 10fr); }
    .scroll { flex: 1; min-height: 0; overflow: auto; }
    section { display: flex; flex-direction: column; gap: 4px; min-height: 0; } h3 { margin: 0; font: var(--mat-sys-label-large); }
    .json { flex: 1; min-height: 0; overflow: auto; padding: 8px 10px; border-radius: 6px; background: var(--mat-sys-surface-container); font: 13px/20px Consolas, 'Cascadia Mono', monospace; }
    .pair { display: flex; flex-wrap: wrap; align-items: center; gap: 0 8px; margin-left: 12px; padding: 1px 4px; border-radius: 3px; } .pair:hover { background: var(--mat-sys-surface-container-high); }
    .json .mine, .json .mine:hover { background: color-mix(in srgb, #f9ab00 35%, transparent); }
    .label { flex: 1; min-width: 0; font: var(--mat-sys-body-small); color: var(--mat-sys-on-surface-variant); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .json button { border: 0; background: none; color: inherit; font: inherit; text-align: left; cursor: pointer; } .json b { font-weight: 600; color: var(--input-side); }
    .json .use { max-width: 60%; padding: 0 6px; border-radius: 3px; font-size: 12px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; background: color-mix(in srgb, var(--mat-sys-primary) 14%, transparent); }
    .value { flex: 1 0 100%; min-width: 0; padding: 0; overflow-wrap: anywhere; } .earlier { margin: 6px 0 0; padding-top: 4px; border-top: 1px solid var(--mat-sys-outline-variant); border-radius: 0; }
    app-code-box { flex: 1; } pre.code { flex: 1; min-height: 0; margin: 0; max-height: none; padding: 8px 10px; border-radius: 6px; }
    .again { margin: 0 0 8px; font: var(--mat-sys-body-small); }
    .note { margin: 0; font: var(--mat-sys-body-small); font-size: 13px; }
    @media (max-width: 1000px) { .flow { grid-template-columns: minmax(0, 1fr); } .json, app-code-box, pre.code { min-height: 160px; max-height: 320px; } app-code-box { flex: none; height: 220px; } }
  `,
})
export class DataFlow {
  private readonly api = inject(Api);
  protected readonly design = inject(DesignState);
  protected readonly reviewer = inject(Reviewer);
  protected readonly state = inject(ToolState);
  private readonly flow = inject(FlowState);
  readonly readOnly = input(false);
  /** Asks to run again with the recent results of steps that did not change. */
  readonly again = output();
  /** True if the latest run got as far as the step on show. */
  protected readonly made = computed(() => this.state.run()?.steps.some((s) => s.stepId === this.step()?.id) ?? false);
  protected readonly script = 'groovy script';
  private readonly box = viewChild(CodeBox);
  protected readonly step = this.reviewer.step;
  protected readonly selected = computed(() => this.design.selected()?.input ?? null);
  protected readonly data = computed(() => Object.entries(this.reviewer.trial().values).map(([name, value]) => {
    const step = this.step();
    return { name, value: JSON.stringify(value), label: this.design.inputs().find((i) => i.name === name)?.label || name, reference: step && step.type !== 'LIST' ? kindOf(step.type).reference(name) : '' };
  }));
  /** What the step on show can use, for suggestions. */
  protected readonly usable: Signal<Usable>;
  /** The object that a script gets, as it would be written in the script. */
  protected readonly object = computed(() => {
    const inputs = this.reviewer.forScripts();
    return inputs && !this.refused() ? `inputs = ${groovy(inputs)}` : '';
  });
  protected readonly faults = computed(() => this.reviewer.findings().filter((f) => f.step === this.step()?.id && f.level !== 'HINT').map((f) => f.line ?? 0));
  private readonly allLists = resource({ loader: () => this.api.tools('LIST') });
  protected readonly lists = computed(() => (this.allLists.hasValue() ? this.allLists.value().map((l) => l.name) : []));
  protected readonly outcome = computed(() => this.reviewer.outcome(this.step()?.id ?? ''));
  /** Why these choices lead to no query at all. */
  protected readonly refused = computed(() => {
    const index = this.reviewer.trials().findIndex((t) => t.id === this.reviewer.trial().id);
    return this.reviewer.problem() || this.reviewer.review()?.cases[index]?.problem || '';
  });
  private readonly allSources = resource({ loader: () => this.api.dataSources() });
  protected readonly sources = computed<DataSource[]>(() => (this.allSources.hasValue() ? this.allSources.value() : []));
  protected readonly asks = (s: StepSpec): boolean => isQuery(s) || s.type === 'STORAGE';
  /** The spot that was pointed out last, so that each is pointed out once. */
  private readonly done = signal<unknown>(null);

  constructor() {
    const earlier = earlierResults(this.api, this.step, this.state.run);
    this.usable = computed(() => ({ inputs: this.design.inputs(), earlier: earlier() }));
    this.reviewer.cursorIn = (step) => (this.step()?.id === step ? this.box()?.cursor() : undefined);
    effect(() => {
      const [spot, box] = [this.reviewer.spot(), this.box()];
      if (spot && box && spot !== untracked(this.done) && spot.step === this.step()?.id) {
        this.done.set(spot);
        // The new text reaches the box after this.
        setTimeout(() => {
          if (spot.from !== undefined && spot.to !== undefined) {
            box.select(spot.from, spot.to);
          } else if (spot.line) {
            box.selectLine(spot.line);
          }
        });
      }
    });
  }

  protected wrong(step: StepSpec): boolean {
    return this.reviewer.findings().some((f) => f.step === step.id && f.level === 'ERROR');
  }

  protected hint(step: StepSpec): string {
    return step.type === 'SQL' ? 'SELECT country, SUM(exposure) AS exposure\nFROM holding\nGROUP BY country\n\nWrite the query here. Then select a field and choose Data to connect it.' : kindOf(step.type).hint;
  }

  protected select(name: string): void {
    const widget = this.design.widgets().find((w) => w.input === name);
    if (widget) {
      this.design.reveal(widget.id);
    }
  }

  protected pick(text: string): void {
    const name = this.design.inputs().find((i) => mentions(text, i.name))?.name;
    if (name) {
      this.select(name);
    }
  }

  protected insert(text: string): void {
    this.box()?.insert(text);
  }

  protected read(step: StepSpec, id: string): string {
    return step.type === 'SCRIPT' ? `rows('${id}')` : kindOf(step.type).reference(id);
  }

  protected start(step: StepSpec): void {
    this.design.setCode(step.id, starter(this.usable().earlier));
  }

  protected addStep(name: string): void {
    if (name === this.script) {
      this.flow.add('SCRIPT');
      return;
    }
    const source = this.sources().find((s) => s.name === name);
    if (source) {
      this.reviewer.show({ step: this.design.addQuery(source), from: 0, to: 0 });
    }
  }
}
