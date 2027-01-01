// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DatePipe } from '@angular/common';
import { Component, computed, effect, HostListener, inject, input, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButton } from '@angular/material/button';
import { MatFormField, MatHint, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { Router, RouterLink } from '@angular/router';
import { Api, errorText } from '../core/api';
import { isConflict, packageOfPage } from '../core/drafts';
import { Content, ContentVersion, Edition } from '../core/models';
import { QuestionEditor } from '../questions/question-editor';
import { EMPTY_QUESTIONS, Given } from '../questions/questions';
import { RichText } from '../rich-text/rich-text';
import { download, fileName } from '../shared/download';
import { KINDS } from '../shared/kinds';
import { PageHeader } from '../shared/page-header';
import { SaveConflict } from '../shared/save-conflict';
import { Status } from '../shared/status';
import { Tabs } from '../shared/tabs';
import { EMPTY_TOUR, TourEditor } from '../tours/tour-editor';
import { Tours } from '../tours/tours';
import { ContentView } from './content-view';

type Part = 'write' | 'preview' | 'history';
const STAGES: Record<ContentVersion['stage'], string> = { DRAFT: 'Draft', LIVE: 'Published', RETIRED: 'Earlier version', SANDBOX: 'Draft', CANCELLED: 'Cancelled' };

/** Edits a page. Readers keep seeing the published version until the changes are published. */
@Component({
  selector: 'app-content-editor',
  imports: [DatePipe, FormsModule, MatButton, MatFormField, MatHint, MatInput, MatLabel, PageHeader, ContentView, QuestionEditor, RichText, RouterLink, SaveConflict, Status, Tabs, TourEditor],
  template: `
    @if (error()) { <p class="notice problem" role="alert">{{ error() }}</p> }
    @if (edition(); as edition) {
      @if (theirs(); as theirs) { <app-save-conflict [theirs]="{ version: theirs.version, stage: theirs.draft ? 'DRAFT' : 'LIVE' }" released="was published" (downloaded)="downloadMine()" (loaded)="use(theirs)" (kept)="keepMine(theirs)" /> }
      <app-page-header [title]="content().title || 'Untitled'" [about]="kinds[edition.kind]" [crumbs]="[{ name: 'Write content', link: '/content' }]">
        <app-status badge role="status" [value]="changed() ? 'CHANGED' : edition.draft ? 'DRAFT' : 'PUBLISHED'" [text]="state()" />
        <button mat-stroked-button type="button" [disabled]="busy() || !changed()" (click)="save()">Save draft</button>
        <button mat-flat-button type="button" [disabled]="busy() || (!changed() && !edition.draft)" (click)="publish()">Publish</button>
      </app-page-header>
      <app-tabs [tabs]="tabs" [selected]="tab()" (selectedChange)="show($any($event))">
        @if (edition.published) {
          <a mat-button [routerLink]="['/content', id()]">Open the published page</a>
          <button mat-button type="button" [disabled]="busy()" (click)="unpublish()">Unpublish</button>
        } @else { <button mat-button type="button" [disabled]="busy()" (click)="remove()">Delete</button> }
        <button mat-button type="button" [disabled]="busy()" (click)="export()">Export</button>
      </app-tabs>
      @if (!changed() && edition.problems.length) {
        <div class="notice problems"><strong>Before you can publish:</strong><ul>@for (problem of edition.problems; track $index) { <li>{{ problem }}</li> }</ul></div>
      }
      <div role="tabpanel" [attr.aria-labelledby]="'tab-' + tab()">
      @switch (tab()) {
        @case ('write') {
          <div class="panel fields">
            <mat-form-field><mat-label>Title</mat-label><input matInput maxlength="100" [ngModel]="content().title" (ngModelChange)="set('title', $event)" /></mat-form-field>
            <mat-form-field><mat-label>Short description</mat-label><input matInput maxlength="500" [ngModel]="content().description" (ngModelChange)="set('description', $event)" />
              <mat-hint>Shown in search results</mat-hint></mat-form-field>
            <mat-form-field><mat-label>Other words to find it by</mat-label><input matInput maxlength="500" [ngModel]="content().keywords" (ngModelChange)="set('keywords', $event)" /></mat-form-field>
            @if (edition.kind === 'LINK') {
              <mat-form-field><mat-label>Web address</mat-label><input matInput type="url" maxlength="2000" placeholder="https://" [ngModel]="content().url" (ngModelChange)="set('url', $event)" /></mat-form-field>
            }
          </div>
          @switch (edition.kind) {
            @case ('TOUR') { <app-tour-editor class="panel block" [tour]="content().tour ?? noStops" (changed)="set('tour', $event)" (tried)="tryOut()" (recorded)="record()" /> }
            @case ('QUESTIONS') { <app-question-editor class="panel block" [questions]="content().questions ?? noQuestions" (changed)="set('questions', $event)" /> }
            @case ('LINK') { }
            @default { <app-rich-text class="text" [value]="content().body" (changed)="set('body', $event)" /> }
          }
        }
        @case ('preview') {
          <div class="row"><p class="muted">This is what readers will see, including changes you have not saved.</p><span class="spacer"></span>
            <button mat-button type="button" [attr.aria-pressed]="narrow()" (click)="narrow.set(!narrow())">{{ narrow() ? 'Show at full width' : 'Show as on a phone' }}</button></div>
          <article [class.narrow]="narrow()"><app-content-view [kind]="edition.kind" [content]="content()" [given]="given()" (answered)="given.set($event)" /></article>
          <h2>In search results</h2>
          <div class="hit"><strong>{{ content().title }}</strong>&ngsp;<span class="muted">{{ kinds[edition.kind] }}</span><p>{{ content().description || 'Add a short description, so that people can tell whether this is what they need.' }}</p></div>
        }
        @case ('history') {
          <div class="panel table-scroll"><table class="data">
            <thead><tr><th scope="col">Version</th><th scope="col">Status</th><th scope="col">Changed</th><th scope="col">Actions</th></tr></thead>
            <tbody>
              @for (v of versions(); track v.version) {
                <tr><td>{{ v.version }}</td><td>{{ stages[v.stage] }}</td><td>{{ v.author }}, {{ v.changedAt + 'Z' | date }}</td>
                  <td><button mat-button type="button" (click)="look(v.version)">Look at it</button>
                    <button mat-button type="button" [disabled]="v.version === edition.version" (click)="bringBack(v.version)">Bring it back</button></td></tr>
              }
            </tbody></table></div>
          @if (old(); as old) { <h2>Version {{ old.version }}</h2><article><app-content-view [kind]="edition.kind" [content]="old.content" [given]="given()" (answered)="given.set($event)" /></article> }
        }
      }
      </div>
    }
  `,
  styles: `
    .fields { display: grid; grid-template-columns: 1fr 1fr; align-items: start; gap: 16px; margin-bottom: 16px; }
    .block { display: block; }
    .text { display: block; max-width: 860px; margin: 0 auto; }
    .problems { display: block; }
    article { box-sizing: border-box; max-width: 760px; margin: 0 auto; padding: 24px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 12px; background: var(--mat-sys-surface-container-lowest); } .narrow { max-width: 390px; }
    .hit { max-width: 640px; } .hit p { margin: 4px 0; }
    @media (max-width: 800px) { .fields { grid-template-columns: 1fr; } }
  `,
})
export class ContentEditor {
  private readonly api = inject(Api);
  private readonly tours = inject(Tours);
  private readonly router = inject(Router);
  protected readonly noStops = EMPTY_TOUR;
  protected readonly noQuestions = EMPTY_QUESTIONS;
  protected readonly kinds = KINDS;
  protected readonly stages = STAGES;
  protected readonly tabs: { id: Part; name: string }[] = [{ id: 'write', name: 'Write' }, { id: 'preview', name: 'Preview' }, { id: 'history', name: 'History' }];
  readonly id = input.required<string>();
  protected readonly edition = signal<Edition | undefined>(undefined);
  protected readonly content = signal<Content>({ title: '', description: '', keywords: '', body: '', url: '' });
  /** What is stored, if someone else saved this page after it was opened here. */
  protected readonly theirs = signal<Edition | undefined>(undefined);
  protected readonly tab = signal<Part>('write');
  protected readonly narrow = signal(false);
  /** Answers given while trying out a question and answer guide. */
  protected readonly given = signal<Given>({});
  protected readonly versions = signal<ContentVersion[]>([]);
  protected readonly old = signal<{ version: number; content: Content } | undefined>(undefined);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly changed = computed(() => !!this.edition() && JSON.stringify(this.content()) !== JSON.stringify(this.edition()?.content));
  protected readonly state = computed(() => {
    if (this.changed()) {
      return 'Not saved';
    }
    return this.edition()?.draft ? (this.edition()?.published ? 'Saved, with unpublished changes' : 'Saved, not published') : this.edition()?.published ? 'Published' : 'Not published';
  });

  constructor() {
    effect(() => {
      const id = this.id();
      untracked(() => void this.act(async () => {
        this.use(await this.api.edition(id));
        const stops = this.tours.takeRecorded(id);
        if (stops) {
          this.content.update((c) => ({ ...c, tour: { ...(c.tour ?? EMPTY_TOUR), stops } }));
        }
      }));
    });
  }

  protected use(edition: Edition): void {
    this.theirs.set(undefined);
    this.edition.set(edition);
    this.content.set(edition.content);
  }

  protected show(tab: Part): void {
    this.tab.set(tab);
    this.given.set({});
    if (tab === 'history') {
      this.old.set(undefined);
      void this.act(async () => this.versions.set(await this.api.contentVersions(this.id())));
    }
  }

  protected look(version: number): Promise<void> {
    return this.act(async () => this.old.set({ version, content: await this.api.contentVersion(this.id(), version) }));
  }

  /** Puts an earlier version in the editor. Nothing changes for readers until it is published. */
  protected bringBack(version: number): Promise<void> {
    return this.act(async () => {
      const content = await this.api.contentVersion(this.id(), version);
      if (this.canLeave()) {
        this.content.set(content);
        this.show('write');
      }
    });
  }

  protected export(): Promise<void> {
    return this.act(async () => {
      if (this.changed()) {
        throw new Error('Save your changes first, so that they are in the export.');
      }
      download(fileName(this.content().title, '.json'), await this.api.exportPackage([this.id()], false));
    });
  }

  protected remove(): Promise<void> {
    return this.act(async () => {
      if (confirm('Delete this page and its history? This cannot be undone.')) {
        await this.api.deleteContent(this.id());
        this.edition.set(undefined);
        await this.router.navigate(['/content']);
      }
    });
  }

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

  protected set<K extends keyof Content>(key: K, value: Content[K]): void {
    this.content.update((c) => ({ ...c, [key]: value }));
  }

  /** Returns nothing if someone else was first. */
  private async store(edition: Edition): Promise<Edition | undefined> {
    const sent = this.content();
    const saved = await this.unlessChanged(() => this.api.saveContent(this.id(), edition, sent));
    if (!saved) {
      return undefined;
    }
    this.theirs.set(undefined);
    this.edition.set(saved);
    // Anything typed while saving is kept.
    if (this.content() === sent) {
      this.content.set(saved.content);
    }
    return saved;
  }

  /** When someone else was first, says what is stored now, and keeps what was written here. */
  private async unlessChanged<T>(action: () => Promise<T>): Promise<T | undefined> {
    try {
      return await action();
    } catch (e) {
      if (!isConflict(e)) {
        throw e;
      }
      this.theirs.set(await this.api.edition(this.id()));
      return undefined;
    }
  }

  protected downloadMine(): void {
    const edition = this.edition();
    if (edition) {
      download(fileName(`${this.content().title} mine`, '.json'), packageOfPage(this.id(), edition, this.content()));
    }
  }

  protected keepMine(theirs: Edition): Promise<void> {
    return this.act(async () => {
      await this.store(theirs);
    });
  }

  protected save(): Promise<void> {
    return this.act(async () => {
      const edition = this.edition();
      if (edition) {
        await this.store(edition);
      }
    });
  }

  /** Leaves this page for the ones the tour is about, so changes are saved first. */
  private async leaveFor(next: (content: Content) => void): Promise<void> {
    if (this.changed()) {
      await this.save();
    }
    if (!this.changed()) {
      next(this.content());
    }
  }

  protected record(): Promise<void> {
    return this.leaveFor((content) => this.tours.record(this.id(), content.tour?.stops ?? []));
  }

  protected tryOut(): Promise<void> {
    return this.leaveFor((content) => this.tours.tryOut(content.title, content.tour?.stops ?? [], `/content/${this.id()}/edit`));
  }

  protected publish(): Promise<void> {
    return this.act(async () => {
      const edition = this.edition();
      if (edition) {
        const saved = this.changed() ? await this.store(edition) : edition;
        if (saved && (await this.unlessChanged(async () => {
          await this.api.publishContent(this.id(), saved);
          return true;
        }))) {
          this.edition.set({ ...saved, draft: false, published: true });
          this.tours.refresh();
        }
      }
    });
  }

  protected unpublish(): Promise<void> {
    return this.act(async () => {
      await this.api.unpublishContent(this.id());
      this.edition.update((e) => e && { ...e, published: false });
      this.tours.refresh();
    });
  }

  @HostListener('window:beforeunload', ['$event'])
  protected warn(event: BeforeUnloadEvent): void {
    if (this.changed()) {
      event.preventDefault();
    }
  }

  canLeave(): boolean {
    return !this.changed() || confirm('Leave without saving your changes?');
  }
}
