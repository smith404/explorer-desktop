// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { computed, effect, inject, Injectable, linkedSignal, resource, signal, untracked } from '@angular/core';
import { NavigationEnd, Router } from '@angular/router';
import { Api } from '../core/api';
import { Stop, TourSummary } from '../core/models';
import { Session } from '../core/session';

interface Playing {
  /** Missing when an admin tries out a tour, which is not remembered. */
  id?: string;
  title: string;
  stops: Stop[];
  index: number;
  /** Page to open when it ends. */
  back?: string;
}

interface Recording {
  id: string;
  stops: Stop[];
}

/** The parts of the page that a tour can point at. */
export function parts(): HTMLElement[] {
  return [...document.querySelectorAll<HTMLElement>('[data-tour-id]')].filter((e) => e.getBoundingClientRect().width > 0);
}

/** Opens the tab or view that holds a part which is not on show. */
export function reveal(target: string): void {
  const part = [...document.querySelectorAll<HTMLElement>('[data-tour-id]')].find((e) => e.dataset['tourId'] === target);
  if (part) {
    document.getElementById(part.closest('[role=tabpanel][hidden]')?.getAttribute('aria-labelledby') ?? '')?.click();
  } else {
    [...document.querySelectorAll<HTMLElement>('[data-shows]')].find((e) => e.dataset['shows'] === target)?.querySelector('button')?.click();
  }
}

/** Plays guided tours, and collects the stops of a tour that an admin is making. */
@Injectable({ providedIn: 'root' })
export class Tours {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly session = inject(Session);
  /** The application works without tours, so a failure to load them is not shown. */
  private readonly published = resource({ params: () => (this.session.problem() ? undefined : true), loader: () => this.api.tours() });
  private readonly all = linkedSignal<TourSummary[] | undefined, TourSummary[]>({
    source: () => (this.published.hasValue() ? this.published.value() : undefined), computation: (found, before) => found ?? before?.value ?? [],
  });
  readonly path = signal(this.address());
  readonly playing = signal<Playing | undefined>(undefined);
  readonly recording = signal<Recording | undefined>(undefined);
  private recorded?: Recording;
  readonly stop = computed(() => this.playing()?.stops[this.playing()?.index ?? 0]);
  /** The tour to offer on this page. One that has not been finished comes first. */
  readonly here = computed(() => {
    const found = this.all().filter((t) => t.page === this.path());
    return found.find((t) => !t.finished) ?? found[0];
  });

  constructor() {
    this.router.events.subscribe((event) => {
      if (event instanceof NavigationEnd) {
        this.path.set(this.address());
      }
    });
    effect(() => {
      const first = this.all().find((t) => t.automatic && t.page === this.path() && !t.finished && t.stop === null);
      if (first && !this.playing() && !this.recording()) {
        untracked(() => void this.start(first, true));
      }
    });
  }

  private address(): string {
    return this.router.url.split(/[?#]/)[0] || '/';
  }

  /** Finds out again which tours there are. */
  refresh(): void {
    this.published.reload();
  }

  /**
   * Starts a tour, or carries on where this person left it.
   *
   * @param unasked true if it starts by itself, which it does not do once the person has gone on to another page
   */
  async start({ id }: { id: string }, unasked = false): Promise<void> {
    const from = this.path();
    const before = this.all().find((t) => t.id === id);
    this.note(id, before?.stop ?? 0, before?.finished ?? false);
    const page = await this.api.content(id).catch(() => undefined);
    const stops = page?.content.tour?.stops ?? [];
    if (page && stops.length && !(unasked && this.path() !== from)) {
      this.playing.set({ id, title: page.content.title, stops, index: before && !before.finished ? Math.min(before.stop ?? 0, stops.length - 1) : 0 });
      this.arrive();
    }
  }

  /** Lets an admin see a tour that may not be published. */
  tryOut(title: string, stops: Stop[], back: string): void {
    this.playing.set({ title, stops, index: 0, back });
    this.arrive();
  }

  move(by: number): void {
    const tour = this.playing();
    if (!tour) {
      return;
    }
    if (tour.index + by >= tour.stops.length) {
      this.end(true);
      return;
    }
    this.playing.set({ ...tour, index: Math.max(0, tour.index + by) });
    this.arrive();
  }

  end(finished: boolean): void {
    const tour = this.playing();
    this.playing.set(undefined);
    if (tour?.id && finished) {
      this.save(tour.id, tour.index, true);
    }
    if (tour?.back) {
      void this.router.navigateByUrl(tour.back);
    }
  }

  /** Opens the page of the current stop and remembers it. */
  private arrive(): void {
    const tour = this.playing();
    const stop = this.stop();
    if (tour?.id) {
      this.save(tour.id, tour.index, false);
    }
    if (stop && stop.page !== this.path()) {
      void this.router.navigateByUrl(stop.page);
    }
  }

  private save(id: string, stop: number, finished: boolean): void {
    this.note(id, stop, finished);
    void this.api.tourProgress(id, stop, finished).catch(() => undefined);
  }

  private note(id: string, stop: number, finished: boolean): void {
    this.all.update((all) => all.map((t) => (t.id === id ? { ...t, stop, finished: finished || t.finished } : t)));
  }

  /** Lets an admin pick the next stops on the pages themselves. */
  record(id: string, stops: Stop[]): void {
    this.recording.set({ id, stops });
    void this.router.navigateByUrl(stops.at(-1)?.page ?? '/');
  }

  add(stop: Stop): void {
    this.recording.update((r) => r && { ...r, stops: [...r.stops, stop] });
  }

  /** Returns to the tour's own page with the stops that were picked. */
  finishRecording(): void {
    this.recorded = this.recording();
    this.recording.set(undefined);
    if (this.recorded) {
      void this.router.navigate(['/content', this.recorded.id, 'edit']);
    }
  }

  /** The stops that were just picked for a tour, once. */
  takeRecorded(id: string): Stop[] | undefined {
    const stops = this.recorded?.id === id ? this.recorded.stops : undefined;
    this.recorded = undefined;
    return stops;
  }
}
