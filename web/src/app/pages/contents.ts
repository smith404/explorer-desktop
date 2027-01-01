// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DatePipe } from '@angular/common';
import { Component, computed, inject, resource, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButton } from '@angular/material/button';
import { MatFormField, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { MatOption, MatSelect } from '@angular/material/select';
import { Router, RouterLink } from '@angular/router';
import { Api, errorText } from '../core/api';
import { ContentKind, ContentSummary } from '../core/models';
import { KINDS } from '../shared/kinds';
import { PageHeader } from '../shared/page-header';
import { Pager, Paging } from '../shared/pager';
import { matches } from '../shared/matches';
import { Status } from '../shared/status';
import { Template, TEMPLATES } from './templates';

const statusOf = (page: ContentSummary): { value: string; text: string } => {
  if (!page.published) {
    return { value: 'DRAFT', text: 'Not published' };
  }
  return page.draft ? { value: 'CHANGED', text: 'Published, with unpublished changes' } : { value: 'PUBLISHED', text: 'Published' };
};

/** Where admins write what people find: guides, articles, question and answer guides, tours and links. */
@Component({
  selector: 'app-contents',
  imports: [DatePipe, FormsModule, MatButton, MatFormField, MatInput, MatLabel, MatOption, MatSelect, PageHeader, Pager, RouterLink, Status],
  template: `
    <app-page-header title="Write content" about="Guides, articles, question and answer guides, tours and links that people find in the search and under Help.">
      <a mat-button routerLink="/help">See what people see</a><a mat-button routerLink="/transfer">Import or export</a>
      <button mat-flat-button type="button" [attr.aria-expanded]="creating()" (click)="creating.set(!creating())" data-tour-id="new-content">New page</button>
    </app-page-header>
    @if (creating()) { <form class="panel" (ngSubmit)="create()">
      <h2>What do you want to write?</h2>
      <div class="templates" role="radiogroup" aria-label="What to write">
        @for (template of templates; track template.name) {
          <button type="button" role="radio" [attr.aria-checked]="template === chosen()" (click)="chosen.set(template)"><strong>{{ template.name }}</strong><span class="muted">{{ template.about }}</span></button>
        }
      </div>
      <div class="row">
        <mat-form-field class="spacer"><mat-label>Title</mat-label><input matInput name="title" maxlength="100" [(ngModel)]="title" /></mat-form-field>
        <button mat-button type="button" (click)="creating.set(false)">Cancel</button>
        <button mat-flat-button type="submit" [disabled]="!title().trim()">Create</button>
      </div>
    </form> }
    @if (error() || pages.error()) { <p class="notice problem" role="alert">{{ error() || describe(pages.error()) }}</p> }
    <div class="panel"><div class="filters">
      <mat-form-field class="find"><mat-label>Find by title</mat-label><input matInput type="search" name="find" [(ngModel)]="text" /></mat-form-field>
      <mat-form-field><mat-label>Kind</mat-label>
        <mat-select name="kind" [(ngModel)]="kind"><mat-option value="">All</mat-option>
          @for (k of contentKinds; track k) { <mat-option [value]="k">{{ kinds[k] }}</mat-option> }</mat-select></mat-form-field>
      <mat-form-field><mat-label>Status</mat-label>
        <mat-select name="status" [(ngModel)]="status"><mat-option value="">All</mat-option><mat-option value="published">Published</mat-option><mat-option value="draft">Has unpublished changes</mat-option></mat-select></mat-form-field>
    </div>
    <div class="table-scroll">
      <table class="data">
        <thead><tr><th scope="col">Title</th><th scope="col">Kind</th><th scope="col">Status</th><th scope="col">Last change</th></tr></thead>
        <tbody>
          @for (page of paging.page(); track page.id) {
            <tr><td><a [routerLink]="['/content', page.id, 'edit']">{{ page.name }}</a></td><td>{{ kinds[page.kind] }}</td><td>@let state = statusOf(page); <app-status [value]="state.value" [text]="state.text" /></td>
              <td>{{ page.changedBy }}, {{ page.changedAt + 'Z' | date }}</td></tr>
          } @empty { <tr><td colspan="4" class="nothing">{{ pages.isLoading() ? 'Loading…' : 'Nothing to show.' }}</td></tr> }
        </tbody>
      </table>
    </div>
    <app-pager [paging]="paging" label="Pages of content" /></div>
  `,
  styles: `
    form { margin-bottom: 16px; }
    .templates { display: grid; grid-template-columns: repeat(auto-fill, minmax(200px, 1fr)); gap: 12px; margin-bottom: 16px; }
    .templates button { display: flex; flex-direction: column; gap: 4px; padding: 12px 16px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 12px; background: none; color: inherit; font: inherit; text-align: left; cursor: pointer; }
    .templates button[aria-checked='true'] { border-color: var(--mat-sys-primary); background: var(--mat-sys-secondary-container); }
  `,
})
export class Contents {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  protected readonly pages = resource({ loader: () => this.api.contents() });
  protected readonly templates = TEMPLATES;
  protected readonly chosen = signal<Template | undefined>(TEMPLATES[0]);
  protected readonly title = signal('');
  protected readonly text = signal('');
  protected readonly kind = signal<ContentKind | ''>('');
  protected readonly status = signal('');
  protected readonly error = signal('');
  protected readonly describe = errorText;
  protected readonly statusOf = statusOf;
  protected readonly kinds = KINDS;
  protected readonly contentKinds: ContentKind[] = ['GUIDE', 'ARTICLE', 'QUESTIONS', 'TOUR', 'LINK'];
  protected readonly creating = signal(false);
  protected readonly paging = new Paging(computed(() => (this.pages.hasValue() ? this.pages.value() : []).filter((p) =>
    matches(this.text(), p.name) && (!this.kind() || p.kind === this.kind())
    && (!this.status() || (this.status() === 'published' ? p.published : p.draft)))));

  protected async create(): Promise<void> {
    const template = this.chosen();
    if (!template) {
      return;
    }
    try {
      const title = this.title().trim();
      const { id } = await this.api.createContent(template.kind, title);
      if (Object.keys(template.content).length) {
        const edition = await this.api.edition(id);
        await this.api.saveContent(id, edition, { ...edition.content, ...template.content });
      }
      await this.router.navigate(['/content', id, 'edit']);
    } catch (e) {
      this.error.set(errorText(e));
    }
  }
}
