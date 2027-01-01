// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { afterNextRender, Component, computed, DestroyRef, effect, ElementRef, inject, input, linkedSignal, OnInit, resource, signal, viewChild } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { Router, RouterLink } from '@angular/router';
import { Api, errorText } from '../core/api';
import { Hit } from '../core/models';
import { Notices } from '../core/notices';
import { Session } from '../core/session';
import { Status } from '../shared/status';
import { KINDS } from '../shared/kinds';

const TYPING_MS = 250;
const CLOCK_MS = 10_000;
const SHOWN = 5;

/** Where everyone starts: a search box, and news of their own runs. */
@Component({
  selector: 'app-home',
  imports: [MatButton, RouterLink, Status],
  template: `
    <div class="home" [class.searching]="query()">
      <h1>What are you looking for?</h1>
      <search>
        <input #box type="search" class="search" aria-label="Search" [placeholder]="session.seesResults() ? 'Search tools, guides, tours and sites' : 'Search guides, articles, tours and sites'" maxlength="200" autocomplete="off"
          [value]="text()" (input)="text.set(box.value)" (keydown.enter)="submit()" (keydown.arrowdown)="move($event, 0)" data-tour-id="home-search" />
      </search>
      @if (query()) {
        <section aria-label="Search results" aria-live="polite">
          @if (results.error()) { <p class="error" role="alert">{{ describe(results.error()) }}</p> }
          @for (hit of hits(); track hit.link; let i = $index) {
            @if (hit.kind === 'LINK') {
              <a class="hit" [href]="hit.link" target="_blank" rel="noopener noreferrer" (keydown.arrowdown)="move($event, i + 1)" (keydown.arrowup)="move($event, i - 1)">
                <span class="name">{{ hit.name }} <span aria-hidden="true">↗</span></span><span class="kind">{{ kinds[hit.kind] }}<span class="hidden">, opens in a new tab</span></span>
                <span class="about">{{ hit.description }}</span><span class="about">{{ host(hit.link) }}</span>
              </a>
            } @else {
              <a class="hit" [routerLink]="hit.link" (keydown.arrowdown)="move($event, i + 1)" (keydown.arrowup)="move($event, i - 1)">
                <span class="name">{{ hit.name }}</span><span class="kind">{{ kinds[hit.kind] }}</span><span class="about">{{ hit.description }}</span>
              </a>
            }
          } @empty {
            @if (results.hasValue() && !results.isLoading()) { <p class="muted">Nothing matches “{{ query() }}”. Try fewer or different words.</p> }
          }
        </section>
      } @else {
        @if (notices.error()) { <p class="error" role="alert">{{ describe(notices.error()) }}</p> }
        @if (finished().length) {
          <section aria-labelledby="finished" data-tour-id="home-finished">
            <div class="row"><h2 id="finished">Finished since you last looked</h2><span class="spacer"></span>
              <button mat-button type="button" (click)="notices.clear()">Clear</button></div>
            @for (run of finished().slice(0, shown); track run.id) {
              <a class="hit" [routerLink]="run.status === 'SUCCEEDED' ? ['/tools', run.toolId] : ['/runs', run.id]" [queryParams]="run.status === 'SUCCEEDED' ? { run: run.id } : {}">
                <span class="name">{{ run.toolName }}</span><app-status [value]="run.status" />
                <span class="about">{{ run.status === 'SUCCEEDED' ? 'View results' : 'See what went wrong' }} · {{ ago(run.finishedAt) }}</span>
              </a>
            }
            @if (finished().length > shown) { <a mat-button routerLink="/runs">See all runs</a> }
          </section>
        }
        @if (active().length) {
          <section aria-labelledby="active" data-tour-id="home-active">
            <h2 id="active">In progress</h2>
            @for (run of active().slice(0, shown); track run.id) {
              <a class="hit" [routerLink]="['/tools', run.toolId]" [queryParams]="{ run: run.id }">
                <span class="name">{{ run.toolName }}</span><app-status [value]="run.status" /><span class="about">Requested {{ ago(run.requestedAt) }}</span>
              </a>
            }
          </section>
        }
      }
    </div>
  `,
  styles: `
    .home { max-width: 680px; margin: 0 auto; padding-top: 16vh; }
    .searching { padding-top: 24px; }
    h1 { text-align: center; }
    .searching h1 { display: none; }
    .search {
      width: 100%; height: 52px; padding: 0 24px; box-sizing: border-box; font: var(--mat-sys-body-large); color: inherit;
      background: var(--mat-sys-surface-container-lowest); border: 1px solid var(--mat-sys-outline); border-radius: 26px;
    }
    .search:focus { outline: 2px solid var(--mat-sys-primary); outline-offset: -1px; }
    section { margin-top: 32px; }
    h2 { margin: 0 12px 4px; }
    .hit { display: grid; grid-template-columns: 1fr auto; gap: 2px 12px; padding: 10px 12px; border-radius: 8px; color: inherit; text-decoration: none; }
    .hit:hover { background: var(--mat-sys-surface-container-high); }
    .hit:focus-visible { outline: 2px solid var(--mat-sys-primary); }
    .name { font: var(--mat-sys-title-medium); color: var(--mat-sys-primary); }
    .kind { font: var(--mat-sys-label-medium); color: var(--mat-sys-on-surface-variant); }
    .about { grid-column: 1 / -1; color: var(--mat-sys-on-surface-variant); }
    .hidden { position: absolute; clip-path: inset(50%); width: 1px; height: 1px; overflow: hidden; }
  `,
})
export class Home implements OnInit {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  protected readonly notices = inject(Notices);
  protected readonly session = inject(Session);
  private readonly element = inject<ElementRef<HTMLElement>>(ElementRef);
  /** What was searched for, from the address, so that Back returns to the results. */
  readonly q = input<string>();
  private readonly box = viewChild.required<ElementRef<HTMLInputElement>>('box');
  protected readonly shown = SHOWN;
  protected readonly kinds = KINDS;
  protected readonly describe = errorText;

  protected readonly text = signal('');
  /** The search that this page put in the address itself. */
  private sent?: string;
  protected readonly query = computed(() => (this.q() ?? '').trim());
  protected readonly results = resource({ params: () => this.query() || undefined, loader: ({ params }) => this.api.search(params) });
  /** Keeps the last results on screen while the next ones load, so the page does not flicker. */
  protected readonly hits = linkedSignal<Hit[] | undefined, Hit[]>({
    source: () => (this.results.hasValue() ? this.results.value() : undefined), computation: (found, before) => found ?? before?.value ?? [],
  });
  protected readonly finished = this.notices.finished;
  protected readonly active = this.notices.active;
  private readonly now = signal(Date.now());

  constructor() {
    let typing: ReturnType<typeof setTimeout> | undefined;
    effect(() => {
      const q = this.q() ?? '';
      // What is typed goes on while the address catches up, so only a search from elsewhere is written into the box.
      if (q !== this.sent) {
        this.text.set(q);
      }
      this.sent = undefined;
    });
    effect(() => {
      const text = this.text();
      clearTimeout(typing);
      if (text.trim() !== this.query()) {
        typing = setTimeout(() => this.submit(), TYPING_MS);
      }
    });
    afterNextRender(() => this.box().nativeElement.focus());
    const clock = setInterval(() => this.now.set(Date.now()), CLOCK_MS);
    inject(DestroyRef).onDestroy(() => {
      clearTimeout(typing);
      clearInterval(clock);
    });
  }

  ngOnInit(): void {
    void this.notices.refresh();
  }

  /** Puts the search in the address. Changing a search replaces the last one, so Back leaves it in one step. */
  protected submit(): void {
    const q = this.text().trim();
    if (q !== this.query()) {
      this.sent = q;
      void this.router.navigate([], { queryParams: q ? { q } : {}, replaceUrl: !!this.query() && !!q });
    }
  }

  /** Moves between results with the arrow keys, and back up to the search box. */
  protected move(event: Event, index: number): void {
    const results = this.element.nativeElement.querySelectorAll<HTMLElement>('.hit');
    const target = index < 0 ? this.box().nativeElement : results[index];
    if (target) {
      event.preventDefault();
      target.focus();
    }
  }

  protected host(link: string): string {
    return URL.parse(link)?.hostname ?? '';
  }

  protected ago(time: string | null): string {
    const minutes = Math.max(0, Math.round((this.now() - Date.parse(`${time ?? ''}Z`)) / 60_000));
    const format = new Intl.RelativeTimeFormat(undefined, { numeric: 'auto' });
    if (minutes < 1) {
      return 'just now';
    }
    return minutes < 60 ? format.format(-minutes, 'minute')
      : minutes < 1440 ? format.format(-Math.round(minutes / 60), 'hour') : format.format(-Math.round(minutes / 1440), 'day');
  }
}
