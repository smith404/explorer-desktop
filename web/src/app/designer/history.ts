// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { computed, Signal, signal } from '@angular/core';
import { Definition } from '../core/models';

const MAX_UNDO = 100;

/** A definition being edited, with undo. */
export abstract class History {
  private readonly history = signal<Definition[]>([]);
  private readonly position = signal(0);
  private readonly savedAt = signal<Definition | undefined>(undefined);
  /** True for a version that can only be looked at. Nothing changes it then, whatever a control tries. */
  readonly locked = signal(false);
  /** Changes with the same key, such as typing in one box, are undone together. */
  private lastKey: string | null = null;

  readonly definition: Signal<Definition | undefined> = computed(() => this.history()[this.position()]);
  readonly canUndo: Signal<boolean> = computed(() => this.position() > 0);
  readonly canRedo = computed(() => this.position() < this.history().length - 1);
  readonly unsaved = computed(() => this.definition() !== this.savedAt());
  /** True if leaving would lose something. A page that the workbench itself made for an older tool is no loss. */
  readonly wouldLose = computed(() => this.unsaved() && (this.canUndo() || !!this.savedAt()));

  protected begin(definition: Definition, saved: boolean): void {
    this.history.set([definition]);
    this.position.set(0);
    this.lastKey = null;
    this.savedAt.set(saved ? definition : undefined);
  }

  protected record(definition: Definition, key: string | null): void {
    if (this.locked()) {
      return;
    }
    const replace = key !== null && key === this.lastKey && this.position() > 0;
    const kept = this.history().slice(0, this.position() + (replace ? 0 : 1)).slice(-MAX_UNDO);
    this.history.set([...kept, definition]);
    this.position.set(kept.length);
    this.lastKey = key;
  }

  markSaved(definition: Definition | undefined): void {
    this.savedAt.set(definition);
    this.lastKey = null;
  }

  undo(): void {
    this.move(-1);
  }

  redo(): void {
    this.move(1);
  }

  /** Handles Ctrl+Z, except in a text box, which has its own undo. */
  shortcut(event: KeyboardEvent): void {
    const typing = (event.target as HTMLElement | null)?.closest?.('input, textarea, select');
    if ((event.ctrlKey || event.metaKey) && !typing && event.key.toLowerCase() === 'z') {
      event.preventDefault();
      this.move(event.shiftKey ? 1 : -1);
    }
  }

  private move(by: number): void {
    this.position.update((p) => Math.min(this.history().length - 1, Math.max(0, p + by)));
    this.lastKey = null;
  }
}

/** Adds a number to a name until it is not in use. */
export function freeName(base: string, used: string[]): string {
  let name = base;
  for (let i = 2; used.includes(name); i++) {
    name = `${base}${i}`;
  }
  return name;
}
