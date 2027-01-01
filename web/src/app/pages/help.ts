// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject, resource, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButton } from '@angular/material/button';
import { MatFormField, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { RouterLink } from '@angular/router';
import { Api, errorText } from '../core/api';
import { ContentKind } from '../core/models';
import { Session } from '../core/session';
import { PageHeader } from '../shared/page-header';
import { matches } from '../shared/matches';

const SECTIONS: { kind: ContentKind; title: string; about: string }[] = [
  { kind: 'QUESTIONS', title: 'Find out what you need', about: 'Answer a few questions and get advice.' },
  { kind: 'GUIDE', title: 'How-to guides', about: 'Steps to get something done.' },
  { kind: 'ARTICLE', title: 'Articles', about: 'Background and explanations.' },
  { kind: 'TOUR', title: 'Guided tours', about: 'Be shown around on the screen.' },
  { kind: 'LINK', title: 'Other sites', about: 'These open in a new tab.' },
];

/** Everything there is to read. */
@Component({
  selector: 'app-help',
  imports: [FormsModule, MatButton, MatFormField, MatInput, MatLabel, PageHeader, RouterLink],
  template: `
    <app-page-header title="Help and guides" about="Guides, explanations and tours of the application.">
      @if (session.editsContent()) { <a mat-stroked-button routerLink="/content" data-tour-id="write-content">Write or edit</a> }
    </app-page-header>
    @if (entries.error()) { <p class="notice problem" role="alert">{{ describe(entries.error()) }}</p> }
    <div class="filters"><mat-form-field class="find"><mat-label>Find by title or description</mat-label><input matInput type="search" name="find" [(ngModel)]="text" /></mat-form-field></div>
    @for (section of sections(); track section.kind) {
      <h2>{{ section.title }} <span class="muted">{{ section.about }}</span></h2>
      <ul class="tiles">
        @for (entry of section.entries; track entry.id) {
          <li class="tile">@if (entry.url) { <a [href]="entry.url" target="_blank" rel="noopener noreferrer">{{ entry.name }} <span aria-hidden="true">↗</span></a> } @else { <a [routerLink]="['/content', entry.id]">{{ entry.name }}</a> }
            <p>{{ entry.description }}</p></li>
        }
      </ul>
    } @empty { @if (entries.hasValue()) { <p class="panel nothing">{{ text() ? 'Nothing matches.' : 'Nothing has been published yet.' }}</p> } }
  `,
  styles: `
    h2 .muted { margin-left: 8px; font: var(--mat-sys-body-medium); }
  `,
})
export class Help {
  private readonly api = inject(Api);
  protected readonly session = inject(Session);
  protected readonly entries = resource({ loader: () => this.api.library() });
  protected readonly text = signal('');
  protected readonly describe = errorText;
  protected readonly sections = computed(() => {
    const all = (this.entries.hasValue() ? this.entries.value() : []).filter((e) => matches(this.text(), e.name, e.description));
    return SECTIONS.map((s) => ({ ...s, entries: all.filter((e) => e.kind === s.kind) })).filter((s) => s.entries.length);
  });
}
