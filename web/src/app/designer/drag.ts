// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Injectable, signal } from '@angular/core';
import { COLUMNS, GAP, ROW_HEIGHT } from '../tool-ui/layout';
import { Space } from './design-state';

export interface Drop extends Space {
  x: number;
  y: number;
  w: number;
  h: number;
}

/** Follows a pointer over the canvas and works out which cells it is over. */
@Injectable()
export class DragState {
  /** Where the dragged item would land. */
  readonly drop = signal<Drop | null>(null);

  /**
   * Tracks a drag from a pointer press until release.
   *
   * @param size cells the item covers
   * @param grab how far into the item the pointer is, in pixels
   * @param skip an item that cannot be dropped inside itself
   */
  track(event: PointerEvent, size: { w: number; h: number }, grab: { x: number; y: number }, done: (drop: Drop) => void, skip?: string): void {
    this.follow(event, (e) => this.drop.set(findDrop(e, size, grab, skip)), () => {
      const drop = this.drop();
      this.drop.set(null);
      if (drop) {
        done(drop);
      }
    });
  }

  /** Reports pointer movement, in pixels from the start, until release or cancellation. Small movements are treated as a click. */
  follow(start: PointerEvent, move: (event: PointerEvent) => void, end: (finished: boolean) => void): void {
    let moved = false;
    const onMove = (e: PointerEvent) => {
      moved ||= Math.hypot(e.clientX - start.clientX, e.clientY - start.clientY) > 4;
      if (moved) {
        e.preventDefault();
        move(e);
      }
    };
    const stop = (finished: boolean) => {
      document.removeEventListener('pointermove', onMove);
      document.removeEventListener('pointerup', onUp);
      document.removeEventListener('pointercancel', onCancel);
      document.removeEventListener('keydown', onKey);
      if (!finished) {
        this.drop.set(null);
      }
      if (moved) {
        end(finished);
      }
    };
    const onUp = () => stop(true);
    const onCancel = () => stop(false);
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        stop(false);
      }
    };
    document.addEventListener('pointermove', onMove);
    document.addEventListener('pointerup', onUp);
    document.addEventListener('pointercancel', onCancel);
    document.addEventListener('keydown', onKey);
  }
}

export function cellSize(space: HTMLElement): { width: number; height: number } {
  return { width: (space.clientWidth + GAP) / COLUMNS, height: ROW_HEIGHT + GAP };
}

function findDrop(event: PointerEvent, size: { w: number; h: number }, grab: { x: number; y: number }, skip?: string): Drop | null {
  const under = document.elementsFromPoint(event.clientX, event.clientY);
  const space = under.map((e) => e.closest<HTMLElement>('[data-space]')).find((e) => e && !(skip && e.closest(`[data-widget="${skip}"]`)));
  if (!space) {
    return null;
  }
  const cell = cellSize(space);
  const area = space.getBoundingClientRect();
  const w = Math.min(size.w, COLUMNS);
  return {
    parent: space.dataset['space'] || null, tab: Number(space.dataset['tab'] ?? 0), w, h: size.h,
    x: Math.min(COLUMNS - w, Math.max(0, Math.round((event.clientX - area.left - grab.x) / cell.width))),
    y: Math.max(0, Math.round((event.clientY - area.top - grab.y) / cell.height)),
  };
}
