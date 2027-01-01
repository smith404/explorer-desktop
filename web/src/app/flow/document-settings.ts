// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject, input, resource, signal } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { MatFormField, MatHint, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { Api, errorText } from '../core/api';
import { Column, DocumentFormat, RunDetail, StepSpec } from '../core/models';
import { download } from '../shared/download';
import { FlowState } from './flow-state';
import { newLayout } from './pdf-blocks';
import { PdfLayoutEditor } from './pdf-layout-editor';
import { givesRows } from './step-types';

/** Something that can be typed into a template. */
interface Tag {
  text: string;
  about: string;
}

const CONTENT = 'application/vnd.openxmlformats-officedocument';

/** What a document is made from: a Word or Excel template, or the layout of a PDF. */
@Component({
  selector: 'app-document-settings',
  imports: [MatButton, MatFormField, MatHint, MatInput, MatLabel, PdfLayoutEditor],
  template: `
    @let s = step();
    @if (s.layout; as layout) {
      <div class="design" data-tour-id="pdf-layout">
        <app-pdf-layout-editor [step]="s" [layout]="layout" [readOnly]="readOnly()" [columns]="known()" />
        @if (!readOnly()) {
          <p class="start">@if (borrowed().length) { <span class="muted">The columns of {{ borrowed().join(', ') }} are from an earlier run. Test this version if they changed.</span> }
            <button mat-button type="button" (click)="leaveLayout()">Use a Word or Excel file instead</button></p>
        }
      </div>
    } @else {
    <div class="template" data-tour-id="document-template" [class.over]="over()" (dragover)="hover($event)" (dragleave)="over.set(false)" (drop)="drop($event)">
      @if (s.template; as t) {
        <div class="row"><strong class="name">{{ t.name }}</strong>
          <button mat-button type="button" (click)="fetch(t.id, t.name)">Download it</button>
          @if (!readOnly()) { <button mat-stroked-button type="button" [disabled]="busy()" (click)="file.click()">Replace it</button> }
        </div>
        @if (!readOnly()) { <p class="muted">To change it, download it, edit it in Word or Excel, and replace it here. This version of the tool keeps its own copy.</p> }
      } @else if (readOnly()) { <p class="muted">There is no template.</p> } @else {
        <p>Make a Word or Excel file that looks the way the document should, with tags such as <code>{{ example }}</code> where the figures go.</p>
        <div class="row">
          <button mat-flat-button type="button" [disabled]="busy()" (click)="file.click()">Upload a file</button>
          <span class="muted">or drop it here</span>
        </div>
        <p class="start">Or make a PDF: <button mat-button type="button" (click)="design()">Design a PDF here</button></p>
      }
      <input #file type="file" hidden accept=".docx,.xlsx" aria-label="Template file" (change)="upload(file.files); file.value = ''" />
      @if (!readOnly()) {
        <p class="start">Start from a file with every field in it:
          <button mat-button type="button" [disabled]="busy()" (click)="starter('WORD')">Word</button><button mat-button type="button" [disabled]="busy()" (click)="starter('EXCEL')">Excel</button>
          @if (untested().length) { <span class="muted">Test this version first to include the columns of {{ untested().join(', ') }}.</span> }
        </p>
      }
      @if (problem()) { <p class="error" role="alert">{{ problem() }}</p> }
    </div>
    }

    <mat-form-field class="wide"><mat-label>Name of the document</mat-label>
      <input matInput [value]="s.code" [readonly]="readOnly()" (input)="rename($any($event.target).value)" />
      <mat-hint>What people get when they download it. It can hold choices, such as {{ exampleName }}</mat-hint></mat-form-field>

    @if (s.template) {
      <h3>What the template fills in</h3>
      @if (fields.error()) { <p class="error" role="alert">{{ describe(fields.error()) }}</p> }
      @else if (fields.hasValue()) {
        @if (wrong(); as n) { <p class="error" role="status">{{ n === 1 ? '1 field needs' : n + ' fields need' }} attention</p> }
        @else { <p class="muted" role="status">{{ fields.value().length ? 'Everything it asks for is there.' : 'It has no tags, so every document will be the same.' }}</p> }
        @if (fields.value().length) {
          <div class="table-scroll"><table class="data"><thead><tr><th scope="col">Field</th><th scope="col">Where</th><th scope="col">Match</th></tr></thead>
            <tbody>
              @for (f of fields.value(); track $index) {
                <tr><td><code>{{ f.text }}</code></td><td>{{ f.place }}</td><td [class.error]="f.problem">{{ f.problem ? capital(f.problem) : '✓ Found' }}</td></tr>
              }
            </tbody></table></div>
        }
      }
    }

    <details><summary>Tags you can type</summary>
      <p class="muted">Click one to copy it. Give numbers and dates a format with <code>{{ exampleFormat }}</code>.
        To repeat a table row, put <code>{{ exampleFor }}</code> in its first cell and <code>{{ exampleEnd }}</code> in its last.
        To leave a paragraph out, put <code>{{ exampleIf }}</code> and <code>{{ exampleEndIf }}</code> in paragraphs of their own around it.
        In Excel, give the cell a number format. Charts and totals over a repeated row grow with it.</p>
      <div class="tags">
        @for (tag of tags(); track tag.text) { <button type="button" [title]="tag.about" (click)="copy(tag.text)">{{ tag.text }}</button> }
        @empty { <span class="muted">Link this step to others, or add inputs in the workbench.</span> }
      </div>
      <span class="muted" role="status">{{ copied() }}</span>
    </details>
  `,
  styles: `
    :host { display: block; }
    .design { margin: 4px 0 16px; } .template { border: 1px dashed var(--mat-sys-outline-variant); border-radius: 8px; padding: 12px 16px; margin: 4px 0 16px; }
    .over { border-color: var(--mat-sys-primary); background: var(--mat-sys-secondary-container); }
    .row { gap: 8px; } .name { overflow-wrap: anywhere; } .template p { margin: 4px 0 8px; } .start { margin-bottom: 0; }
    .wide { width: 100%; } h3 { margin: 8px 0 0; font: var(--mat-sys-title-small); }
    details { margin-top: 12px; } summary { cursor: pointer; }
    .tags { display: flex; flex-wrap: wrap; gap: 6px; }
    .tags button { all: unset; cursor: copy; padding: 2px 8px; border-radius: 6px; font: 12px/18px Consolas, monospace; background: var(--mat-sys-surface-container-high); overflow-wrap: anywhere; }
    .tags button:focus-visible { outline: 2px solid var(--mat-sys-primary); }
  `,
})
export class DocumentSettings {
  private readonly api = inject(Api);
  private readonly flow = inject(FlowState);
  readonly step = input.required<StepSpec>();
  readonly readOnly = input(false);
  /** The latest test, which shows what columns the steps have. */
  readonly run = input<RunDetail | undefined>(undefined);
  /** The latest finished run of any version, for steps that were not tested yet. */
  readonly earlier = input<RunDetail | undefined>(undefined);
  protected readonly busy = signal(false);
  protected readonly over = signal(false);
  protected readonly problem = signal('');
  protected readonly copied = signal('');
  protected readonly describe = errorText;
  protected readonly example = '{{ totals.exposure }}';
  protected readonly exampleName = 'Exposure {{ cob_date }}';
  protected readonly exampleFormat = "{{ totals.exposure | format: '#,##0.00' }}";
  protected readonly exampleFor = '{% for row in totals %}';
  protected readonly exampleEnd = '{% endfor %}';
  protected readonly exampleIf = '{% if countries %}';
  protected readonly exampleEndIf = '{% endif %}';

  private readonly tested = computed(() => {
    const done = this.run()?.steps.filter((s) => s.status === 'SUCCEEDED').map((s) => s.stepId) ?? [];
    return this.step().dependsOn.filter((id) => done.includes(id));
  });
  protected readonly untested = computed(() => this.step().dependsOn.filter((id) => !this.tested().includes(id)));
  /** What decides whether fields are found. Queries are left out, so that typing does not ask the server again. */
  private readonly tool = computed(() => {
    const d = this.flow.definition();
    return d && {
      definition: { schemaVersion: d.schemaVersion, inputs: d.inputs, steps: d.steps.map((s) => ({ ...s, code: '' })) },
      stepId: this.step().id, runId: this.tested().length ? (this.run()?.run.id ?? null) : null,
    };
  }, { equal: (a, b) => JSON.stringify(a) === JSON.stringify(b) });
  protected readonly fields = resource({
    params: () => {
      const [tool, template] = [this.tool(), this.step().template];
      return tool && template ? { tool, id: template.id } : undefined;
    },
    loader: ({ params }) => this.api.templateFields(params.id, params.tool),
  });
  protected readonly wrong = computed(() => (this.fields.hasValue() ? this.fields.value().filter((f) => f.problem).length : 0));
  /** For each step with rows, the run that shows its columns: the test of this version, or else an earlier run. */
  private readonly samples = computed(() => this.flow.steps().filter(givesRows).flatMap(({ id }) => {
    const run = [this.run(), this.earlier()].find((r) => r?.steps.some((s) => s.stepId === id && s.status === 'SUCCEEDED'));
    return run ? [{ run: run.run.id, id }] : [];
  }), { equal: (a, b) => JSON.stringify(a) === JSON.stringify(b) });
  private readonly columns = resource({
    params: () => (this.samples().length ? this.samples() : undefined),
    // The result of one step may be gone, which should not hide the columns of the others.
    loader: async ({ params }) => (await Promise.allSettled(params.map(async ({ run, id }) => {
      const page = await this.api.rows(run, id, { offset: 0, limit: 1, sort: null, descending: false, search: '' });
      return { id, columns: page.columns };
    }))).flatMap((r) => (r.status === 'fulfilled' ? [r.value] : [])),
  });
  /** The columns of each step that ran. */
  protected readonly known = computed<Record<string, Column[]>>(() => Object.fromEntries((this.columns.hasValue() ? this.columns.value() : []).map((s) => [s.id, s.columns])));
  /** Linked steps whose columns come from a run of another version. */
  protected readonly borrowed = computed(() => this.untested().filter((id) => this.known()[id]));
  protected readonly tags = computed<Tag[]>(() => [
    ...(this.flow.definition()?.inputs ?? []).filter((i) => i.type !== 'TABLE').map((i) => ({ text: `{{ ${i.name} }}`, about: `What was chosen in ${i.label ?? i.name}` })),
    ...Object.entries(this.known()).filter(([id]) => this.step().dependsOn.includes(id)).flatMap(([id, columns]) => [
      { text: `{% for row in ${id} %}`, about: `Repeats for each row of ${id}` },
      ...columns.map(({ name }) => ({ text: `{{ row${/^[A-Za-z_]\w*$/.test(name) ? `.${name}` : `['${name}']`} }}`, about: `${name}, for each row of ${id}` })),
    ]),
  ]);

  protected readonly capital = (text: string): string => text.charAt(0).toUpperCase() + text.slice(1);

  protected rename(name: string): void {
    this.flow.update(this.step().id, (s) => (s.code = name), `code ${this.step().id}`);
  }

  protected design(): void {
    this.flow.setLayout(this.step().id, newLayout(this.step().dependsOn, this.known()));
  }

  protected leaveLayout(): void {
    if (confirm('Remove this layout and use a file instead? Undo brings it back.')) {
      this.flow.setLayout(this.step().id, null);
    }
  }

  protected hover(event: DragEvent): void {
    if (!this.readOnly()) {
      event.preventDefault();
      this.over.set(true);
    }
  }

  protected drop(event: DragEvent): void {
    if (!this.readOnly()) {
      event.preventDefault();
      this.over.set(false);
      void this.upload(event.dataTransfer?.files ?? null);
    }
  }

  protected async upload(files: FileList | null): Promise<void> {
    const file = files?.item(0);
    const id = this.step().id;
    if (file) {
      await this.attempt(async () => {
        const added = await this.api.addTemplate(file);
        this.flow.setTemplate(id, { id: added.id, name: file.name }, added.names);
      });
    }
  }

  protected async fetch(id: string, name: string): Promise<void> {
    await this.attempt(async () => download(name, await this.api.template(id)));
  }

  protected async starter(format: DocumentFormat): Promise<void> {
    const tool = this.tool();
    if (tool) {
      await this.attempt(async () => {
        const data = await this.api.starterTemplate(format, tool);
        const kind = format === 'WORD' ? 'wordprocessingml.document' : 'spreadsheetml.sheet';
        download(`${this.step().id}-template${format === 'WORD' ? '.docx' : '.xlsx'}`, new Blob([data], { type: `${CONTENT}.${kind}` }));
      });
    }
  }

  protected async copy(text: string): Promise<void> {
    try {
      await navigator.clipboard.writeText(text);
      this.copied.set(`Copied ${text}`);
    } catch {
      this.copied.set('The browser did not allow copying. Select the text instead.');
    }
  }

  private async attempt(action: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.problem.set('');
    try {
      await action();
    } catch (e) {
      this.problem.set(errorText(e));
    } finally {
      this.busy.set(false);
    }
  }
}
