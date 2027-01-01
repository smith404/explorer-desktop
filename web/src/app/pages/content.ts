// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DatePipe } from '@angular/common';
import { Component, computed, effect, inject, input, resource } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { Title } from '@angular/platform-browser';
import { Router, RouterLink } from '@angular/router';
import { Api, errorText } from '../core/api';
import { Session } from '../core/session';
import { fromText, Given, toText } from '../questions/questions';
import { PageHeader } from '../shared/page-header';
import { ContentView } from './content-view';

/** A published page. The answers to a question and answer guide are in the address, so that Back works and a result can be shared. */
@Component({
  selector: 'app-content',
  imports: [DatePipe, MatButton, PageHeader, ContentView, RouterLink],
  template: `
    @if (data.error()) { <p class="notice problem" role="alert">{{ describe(data.error()) }}</p> }
    @if (page(); as page) {
      <article>
        <app-page-header class="no-print" [crumbs]="[{ name: 'Help and guides', link: '/help' }]">
          @if (session.editsContent()) { <a mat-stroked-button [routerLink]="['/content', id(), 'edit']">Edit</a> }
        </app-page-header>
        <div class="panel"><app-content-view [kind]="page.kind" [content]="page.content" [id]="id()" [given]="given()" (answered)="answer($event)" />
        <p class="muted">Updated {{ page.publishedAt + 'Z' | date: 'd MMM y' }}</p></div>
      </article>
    }
  `,
  styles: `article { max-width: 860px; margin: 0 auto; } .panel { padding: 24px 32px; }`,
})
export class ContentPage {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  protected readonly session = inject(Session);
  readonly id = input.required<string>();
  readonly a = input<string>();
  protected readonly given = computed(() => fromText(this.a()));
  protected readonly data = resource({ params: () => this.id(), loader: ({ params }) => this.api.content(params) });
  protected readonly page = computed(() => (this.data.hasValue() ? this.data.value() : undefined));
  protected readonly describe = errorText;

  constructor() {
    const title = inject(Title);
    effect(() => title.setTitle(this.page()?.content.title ?? 'Explorer Desktop'));
  }

  protected answer(given: Given): void {
    void this.router.navigate([], { queryParams: { a: toText(given) || null } });
  }
}
