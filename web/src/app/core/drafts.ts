// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { HttpErrorResponse } from '@angular/common/http';
import { inject, Injectable, signal } from '@angular/core';
import { Api } from './api';
import { Content, Definition, Edition, Tool, Version } from './models';

const CONFLICT = 409;

/** True if the server refused a change because someone else was first. */
export const isConflict = (error: unknown): boolean => error instanceof HttpErrorResponse && error.status === CONFLICT;

/** Saves the version of a tool or list that is in development. When someone else changed it, {@link theirs} says what is there now, and nothing is lost here. */
@Injectable()
export class Drafts {
  private readonly api = inject(Api);
  readonly saving = signal(false);
  /** What is stored, if it is no longer what was opened here. */
  readonly theirs = signal<Version | undefined>(undefined);

  /** Returns what was saved, or null if someone else was first. */
  async save(id: string, version: Version, definition: Definition): Promise<{ version: Version; problems: string[] } | null> {
    this.saving.set(true);
    try {
      const { revision, problems } = await this.api.saveDraft(id, version, definition);
      this.theirs.set(undefined);
      return { version: { ...version, revision, definition }, problems };
    } catch (e) {
      if (!isConflict(e)) {
        throw e;
      }
      this.theirs.set(await this.api.version(id, version.version));
      return null;
    } finally {
      this.saving.set(false);
    }
  }

  /** The version to save in so that the changes made here win: the one in development, or a new one if theirs can no longer be changed. */
  async placeForMine(id: string, theirs: Version): Promise<Version> {
    return theirs.stage === 'DRAFT' ? theirs : this.api.newDraft(id, theirs.version);
  }
}

/** A file that Import/export reads. */
function packageWith(item: object): string {
  return JSON.stringify({ format: 'explorer-desktop', formatVersion: 1, items: [item] }, null, 2);
}

/** A page of help that is not saved, as a file. Its pictures are already stored. */
export function packageOfPage(id: string, { kind, version, revision }: Edition, content: Content): string {
  return packageWith({ id, kind, version, revision, content });
}

/** A tool or list with a definition that is not saved, as a file. */
export function packageOf(tool: Tool, version: Version, definition: Definition): string {
  const { id, kind, name, description } = tool;
  return packageWith({ id, kind, version: version.version, revision: version.revision, name, description, definition });
}
