// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject, resource, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButton } from '@angular/material/button';
import { MatCheckbox } from '@angular/material/checkbox';
import { MatFormField, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { RouterLink } from '@angular/router';
import { Api, errorText } from '../core/api';
import { ContentKind, ItemKind, Outcome } from '../core/models';
import { Session } from '../core/session';
import { download } from '../shared/download';
import { KINDS } from '../shared/kinds';
import { PageHeader } from '../shared/page-header';
import { Tab, Tabs } from '../shared/tabs';

const ACTIONS: Record<Outcome['action'], string> = {
  CREATE: 'Create', NEW_DRAFT: 'New draft', REPLACE_DRAFT: 'Replace the draft', UNCHANGED: 'No change', FAIL: 'Cannot be imported',
};

interface Item {
  id: string;
  kind: ContentKind | ItemKind;
  name: string;
}

/** Moves tools, lists and pages in and out as files, for other environments and for people or programs that edit them elsewhere. */
@Component({
  selector: 'app-transfer',
  imports: [FormsModule, MatButton, MatCheckbox, MatFormField, MatInput, MatLabel, PageHeader, RouterLink, Tabs],
  template: `
    <app-page-header title="Import and export" [about]="(session.editsContent() ? (session.editsTools() ? 'Tools, shared lists and content' : 'Guides, articles, question and answer guides, links and tours') : 'Tools and shared lists') + ' can be saved as files, changed elsewhere and brought back. An import only makes drafts, so nothing reaches users until you release it.'" />
    @if (error()) { <p class="notice problem" role="alert">{{ error() }}</p> }
    <app-tabs [tabs]="tabs" [(selected)]="tab" />

    <section class="panel" role="tabpanel" aria-labelledby="tab-import" [hidden]="tab() !== 'import'" data-tour-id="import">
      <div class="row">
        <button mat-flat-button type="button" (click)="picker.click()">Choose a file</button>
        <input #picker type="file" hidden accept=".json,application/json" (change)="read(picker.files?.[0]); picker.value = ''" />
        <button mat-button type="button" (click)="pasting.set(!pasting())">Paste text instead</button>
        @if (name()) { <span class="muted">{{ name() }}</span> } @else { <span class="muted">You see what will change before anything is imported.</span> }
      </div>
      @if (pasting()) {
        <mat-form-field class="wide"><mat-label>Text of the package</mat-label><textarea matInput rows="8" spellcheck="false" [ngModel]="text()" (ngModelChange)="typed($event)"></textarea></mat-form-field>
        <button mat-stroked-button type="button" [disabled]="busy() || !text().trim()" (click)="check()">Check</button>
      }
      @if (outcomes(); as outcomes) {
        <h2>{{ done() ? 'Imported' : 'What will happen' }}</h2>
        <div class="table-scroll"><table class="data">
          <thead><tr><th scope="col">Name</th><th scope="col">Kind</th><th scope="col">{{ done() ? 'Done' : 'Action' }}</th><th scope="col">To look at</th></tr></thead>
          <tbody>
            @for (item of outcomes; track $index) {
              <tr><td>@if (done() && item.id) { <a [routerLink]="link(item)">{{ item.name }}</a> } @else { {{ item.name }} }</td><td>{{ item.kind ? kinds[item.kind] : '' }}</td><td>{{ actions[item.action] }}</td>
                <td class="details">
                  @if (item.overwrites && !done()) { <p class="error">The draft here has changes that are not in this file.</p> }
                  @for (text of item.errors; track $index) { <p class="error">{{ text }}</p> }
                  @for (text of item.problems; track $index) { <p>To fix before {{ item.kind === 'TOOL' || item.kind === 'LIST' ? 'testing' : 'publishing' }}: {{ text }}</p> }
                  @for (text of item.notes; track $index) { <p class="muted">{{ text }}</p> }
                </td></tr>
            }
          </tbody></table></div>
        @if (!done()) {
          @if (conflicts()) { <mat-checkbox [(ngModel)]="overwrite">Replace drafts that have other changes. Those changes are lost.</mat-checkbox> }
          <div class="row">
            <button mat-flat-button type="button" [disabled]="busy() || failed() || (conflicts() && !overwrite())" (click)="load()">Import as drafts</button>
            @if (messages()) { <button mat-stroked-button type="button" (click)="copy()">{{ copied() ? 'Copied' : 'Copy the messages' }}</button> <span class="muted">Give these to whoever, or whatever, wrote the file.</span> }
          </div>
        }
      }
    </section>

    <section class="panel" role="tabpanel" aria-labelledby="tab-export" [hidden]="tab() !== 'export'" data-tour-id="export">
      <div class="filters">
        <mat-form-field class="find"><mat-label>Find by name</mat-label><input matInput type="search" name="find" [(ngModel)]="find" /></mat-form-field>
        @if (session.editsTools()) { <mat-checkbox [(ngModel)]="withLists">Include the shared lists that tools use</mat-checkbox> }
        <span class="spacer"></span>
        <button mat-flat-button type="button" [disabled]="busy() || !chosen().size" (click)="export()">Export {{ chosen().size || '' }}</button>
      </div>
      <div class="items">
        @for (item of shown(); track item.id) { <mat-checkbox [checked]="chosen().has(item.id)" (change)="toggle(item.id)">{{ item.name }} <span class="muted">{{ kinds[item.kind] }}</span></mat-checkbox> }
        @empty { <p class="muted">{{ items.isLoading() ? 'Loading…' : 'Nothing to show.' }}</p> }
      </div>
    </section>

    <section class="panel" role="tabpanel" aria-labelledby="tab-agent" [hidden]="tab() !== 'agent'" data-tour-id="agent">
      <ol>
        <li>Export what you want to change. To make something new, skip this.</li>
        <li>Give the agent the file and the instructions below. {{ session.editsTools() ? 'They describe the format, the query and script languages, and the names of the data sources and lists here.' : 'They describe the format.' }} They hold no data, passwords or server addresses.</li>
        <li>{{ session.editsTools() ? 'Say what you want, and give it the table and column names it needs. It cannot see your databases.' : 'Say what you want written, and for whom.' }}</li>
        <li>Import the file it makes. If there are messages, copy them back to the agent.</li>
        <li>{{ session.editsTools() ? 'Move a tool to test, and then to production.' + (session.editsContent() ? ' Preview a page before you publish it.' : '') : 'Preview the page before you publish it.' }}</li>
      </ol>
      <div class="row">
        <button mat-stroked-button type="button" [disabled]="busy()" (click)="help('instructions', 'explorer-desktop-instructions.md', 'text/markdown')">Download the instructions</button>
        <button mat-button type="button" [disabled]="busy()" (click)="help('schema', 'explorer-desktop.schema.json', 'application/json')">Download only the JSON Schema</button>
      </div>
    </section>
  `,
  styles: `
    section.panel { margin: 0; } ol { margin-top: 0; }
    .wide { width: 100%; margin-top: 12px; } textarea { font: 13px/20px ui-monospace, monospace; }
    .details { white-space: normal; } .details p { margin: 2px 0; } td { vertical-align: top; }
    .items { display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); max-height: 60vh; margin-top: 12px; overflow-y: auto; }
  `,
})
export class Transfer {
  private readonly api = inject(Api);
  protected readonly session = inject(Session);
  protected readonly kinds = KINDS;
  protected readonly actions = ACTIONS;
  protected readonly tabs: Tab[] = [{ id: 'import', name: 'Import' }, { id: 'export', name: 'Export' }, { id: 'agent', name: 'Use an AI coding agent' }];
  protected readonly tab = signal('import');
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly pasting = signal(false);
  protected readonly name = signal('');
  protected readonly text = signal('');
  protected readonly outcomes = signal<Outcome[] | undefined>(undefined);
  protected readonly done = signal(false);
  protected readonly overwrite = signal(false);
  protected readonly copied = signal(false);
  protected readonly failed = computed(() => !!this.outcomes()?.some((o) => o.errors.length));
  protected readonly conflicts = computed(() => !!this.outcomes()?.some((o) => o.overwrites));
  protected readonly messages = computed(() =>
    (this.outcomes() ?? []).flatMap((o) => [...o.errors, ...o.problems, ...o.notes].map((text) => `${o.name}: ${text}`)).join('\n'));
  protected readonly find = signal('');
  protected readonly withLists = signal(true);
  protected readonly chosen = signal<ReadonlySet<string>>(new Set());
  protected readonly items = resource({
    loader: async (): Promise<Item[]> => (await Promise.all([
      ...(this.session.editsTools() ? [this.api.tools(), this.api.tools('LIST')] : []), ...(this.session.editsContent() ? [this.api.contents()] : []),
    ])).flat(),
  });
  protected readonly shown = computed(() =>
    (this.items.hasValue() ? this.items.value() : []).filter((i) => i.name.toLowerCase().includes(this.find().trim().toLowerCase())));

  private async act(action: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try {
      await action();
    } catch (e) {
      this.error.set(errorText(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected typed(text: string): void {
    this.text.set(text);
    this.name.set('');
    this.outcomes.set(undefined);
  }

  protected async read(file: File | undefined): Promise<void> {
    if (file) {
      this.typed(await file.text());
      this.name.set(file.name);
      await this.check();
    }
  }

  protected check(): Promise<void> {
    this.outcomes.set(undefined);
    this.done.set(false);
    this.overwrite.set(false);
    this.copied.set(false);
    return this.act(async () => this.outcomes.set(await this.api.checkPackage(this.text())));
  }

  protected load(): Promise<void> {
    return this.act(async () => {
      this.outcomes.set(await this.api.importPackage(this.text(), this.overwrite()));
      this.done.set(true);
      this.items.reload();
    });
  }

  protected copy(): Promise<void> {
    return this.act(async () => {
      await navigator.clipboard.writeText(this.messages());
      this.copied.set(true);
    });
  }

  protected link(item: Outcome): string[] {
    const id = item.id ?? '';
    return item.kind === 'TOOL' ? ['/tools', id, 'design', 'latest'] : item.kind === 'LIST' ? ['/lists', id] : ['/content', id, 'edit'];
  }

  protected toggle(id: string): void {
    this.chosen.update((all) => new Set(all.has(id) ? [...all].filter((i) => i !== id) : [...all, id]));
  }

  protected export(): Promise<void> {
    return this.act(async () => download('explorer-desktop-export.json', await this.api.exportPackage([...this.chosen()], this.withLists())));
  }

  protected help(part: 'instructions' | 'schema', name: string, type: string): Promise<void> {
    return this.act(async () => download(name, await this.api.packageHelp(part), type));
  }
}
