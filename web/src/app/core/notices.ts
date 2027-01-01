// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { computed, DestroyRef, inject, Injectable, signal } from '@angular/core';
import { MatSnackBar } from '@angular/material/snack-bar';
import { Router } from '@angular/router';
import { Api } from './api';
import { Run } from './models';
import { Session } from './session';

const BUSY_MS = 10_000;
const IDLE_MS = 60_000;
const SHOWN_MS = 12_000;
const hasEnded = (run: Run): boolean => ['SUCCEEDED', 'FAILED'].includes(run.status);
const endOf = (run: Run): number => Date.parse(run.finishedAt ?? '') || 0;
const alerts = (): NotificationPermission => ('Notification' in globalThis ? Notification.permission : 'denied');

/** Keeps up with this person's own runs on every page, and tells them when one finishes. */
@Injectable({ providedIn: 'root' })
export class Notices {
  private readonly api = inject(Api);
  private readonly session = inject(Session);
  private readonly router = inject(Router);
  private readonly bar = inject(MatSnackBar);
  /** Runs that are in progress, or that ended without this person having seen the result. */
  readonly runs = signal<Run[]>([]);
  readonly error = signal<unknown>(undefined);
  readonly finished = computed(() => this.runs().filter(hasEnded));
  readonly active = computed(() => this.runs().filter((r) => !hasEnded(r)));
  /** True if the browser has not yet been asked about alerts outside the page. */
  readonly canAsk = signal(alerts() === 'default');
  /** Runs that are on screen, which need no message while the window is in view. */
  readonly watching = new Set<string>();
  /** When the latest run that this person has been told about ended. */
  private latest?: number;
  private timer?: ReturnType<typeof setTimeout>;
  private readonly waiting = new Set<string>();

  constructor() {
    const looked = () => {
      if (!document.hidden) {
        this.waiting.forEach((id) => void this.markSeen(id));
        this.waiting.clear();
      }
    };
    document.addEventListener('visibilitychange', looked);
    inject(DestroyRef).onDestroy(() => {
      clearTimeout(this.timer);
      document.removeEventListener('visibilitychange', looked);
    });
  }

  /** Checks from now on, more often while something is running. */
  async start(): Promise<void> {
    clearTimeout(this.timer);
    if (!this.session.seesResults()) {
      return;
    }
    await this.refresh();
    this.timer = setTimeout(() => void this.start(), this.active().length ? BUSY_MS : IDLE_MS);
  }

  async refresh(): Promise<void> {
    if (!this.session.seesResults()) {
      return;
    }
    try {
      const runs = await this.api.waitingRuns();
      this.error.set(undefined);
      this.runs.set(runs);
      const ended = this.finished();
      // The list holds a limited number, so an older run can appear in it later. That is not news.
      const { latest } = this;
      this.latest = Math.max(latest ?? 0, ...ended.map(endOf));
      this.tell(latest === undefined ? [] : ended.filter((r) => endOf(r) > latest));
    } catch (e) {
      this.error.set(e);
    }
  }

  /** Notes that a result was seen. If the window is hidden, that waits until the person returns to it. */
  seen(id: string): void {
    if (document.hidden) {
      this.waiting.add(id);
    } else {
      void this.markSeen(id);
    }
  }

  async clear(): Promise<void> {
    await this.api.markSeen().catch(() => undefined);
    await this.refresh();
  }

  /** Asks the browser to allow alerts outside the page. Browsers only allow this after a click. */
  async ask(): Promise<void> {
    await Notification.requestPermission();
    this.canAsk.set(alerts() === 'default');
  }

  private async markSeen(id: string): Promise<void> {
    await this.api.markSeen(id).catch(() => undefined);
    await this.refresh();
  }

  private tell(runs: Run[]): void {
    if (document.hidden && alerts() === 'granted') {
      runs.forEach((run) => {
        const alert = new Notification(describe(run), { tag: run.id });
        alert.onclick = () => {
          window.focus();
          alert.close();
          void this.open([run]);
        };
      });
    }
    const unseen = runs.filter((r) => !this.watching.has(r.id));
    const [first] = unseen;
    if (first) {
      this.bar.open(unseen.length === 1 ? describe(first) : `${unseen.length} runs have finished`, unseen.length === 1 && first.status === 'FAILED' ? 'See why' : 'View results', { duration: SHOWN_MS, verticalPosition: 'top', panelClass: 'below-toolbar' })
        .onAction().subscribe(() => void this.open(unseen));
    }
  }

  private open(runs: Run[]): Promise<boolean> {
    const [run] = runs;
    if (!run || runs.length > 1) {
      return this.router.navigateByUrl('/');
    }
    return run.status === 'SUCCEEDED' ? this.router.navigate(['/tools', run.toolId], { queryParams: { run: run.id } }) : this.router.navigate(['/runs', run.id]);
  }
}

const LIMITS: Record<string, string> = { BREACHED: ', and a limit was breached', UNKNOWN: ', but not every limit could be checked', WARNING: ', and is close to a limit' };
const describe = (run: Run): string => `${run.scenario ? `${run.scenario} of ` : ''}${run.toolName} ${run.status === 'SUCCEEDED' ? `has finished${LIMITS[run.outcome ?? ''] ?? ''}` : 'failed'}`;
