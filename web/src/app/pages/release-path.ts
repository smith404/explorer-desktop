// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { DatePipe } from '@angular/common';
import { Component, computed, input, output } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { Stage, VersionSummary } from '../core/models';

interface Place {
  stage: Stage;
  name: string;
  about: string;
  version: VersionSummary | undefined;
  none: string;
  /** Where the version here goes next. */
  to: Stage | null;
  action: string;
}

/** The newest version that was not cancelled, or the newest of all if every one was. */
export function newestOf(versions: VersionSummary[]): VersionSummary | undefined {
  return versions.find((v) => v.stage !== 'CANCELLED') ?? versions[0];
}

/** Where each version of a tool is on its way from development, through test, to production. */
@Component({
  selector: 'app-release-path',
  imports: [DatePipe, MatButton],
  template: `
    <ol data-tour-id="release-path">
      @for (place of places(); track place.stage) {
        <li [class.selected]="!!place.version && place.version.version === selected()">
          <div class="head"><strong>{{ place.name }}</strong><span class="muted">{{ place.about }}</span></div>
          @if (place.version; as v) {
            <button type="button" class="open" [attr.aria-current]="v.version === selected()" (click)="opened.emit(v.version)">Version {{ v.version }}</button>
            <span class="muted">{{ v.promotedAt ? 'Moved here by ' + v.promotedBy + ', ' + (v.promotedAt + 'Z' | date) : 'Made by ' + v.author }}</span>
            @if (place.to; as target) {
              <div class="row">
                <button mat-stroked-button type="button" [disabled]="unsaved() && v.stage === 'DRAFT'" [title]="unsaved() && v.stage === 'DRAFT' ? 'Save your changes first' : ''"
                  [attr.data-tour-id]="'promote-' + place.stage.toLowerCase()" (click)="promoted.emit({ version: v, target })">{{ place.action }} <span aria-hidden="true">→</span></button>
                <button mat-button type="button" (click)="cancelled.emit(v)">Cancel this version</button>
              </div>
            }
          } @else {
            <span class="muted">{{ place.none }}</span>
            @if (place.stage === 'DRAFT' && newest(); as from) { <button mat-stroked-button type="button" (click)="copied.emit(from.version)">New version from {{ from.version }}</button> }
          }
        </li>
      }
    </ol>
  `,
  styles: `
    ol { list-style: none; margin: 0 0 16px; padding: 0; display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 24px; }
    li { position: relative; display: flex; flex-direction: column; align-items: flex-start; gap: 4px; padding: 12px 16px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 12px; background: var(--mat-sys-surface-container-lowest); }
    li:not(:last-child)::after { content: '→'; position: absolute; right: -20px; top: calc(50% - 10px); color: var(--mat-sys-outline); }
    .selected { border-color: var(--mat-sys-primary); box-shadow: inset 0 3px var(--mat-sys-primary); }
    .head { display: flex; flex-wrap: wrap; gap: 0 8px; align-items: baseline; }
    .muted { font: var(--mat-sys-body-small); }
    .open { all: unset; cursor: pointer; font: var(--mat-sys-title-medium); color: var(--mat-sys-primary); }
    .open:hover { text-decoration: underline; } .open:focus-visible { outline: 2px solid var(--mat-sys-primary); outline-offset: 2px; border-radius: 4px; }
    li > [mat-stroked-button], .row { margin-top: auto; } .row { gap: 4px; }
    @media (max-width: 800px) { ol { grid-template-columns: minmax(0, 1fr); } li:not(:last-child)::after { content: '↓'; right: 50%; top: auto; bottom: -22px; } }
  `,
})
export class ReleasePath {
  readonly versions = input.required<VersionSummary[]>();
  /** The version that is open. */
  readonly selected = input<number | undefined>(undefined);
  readonly unsaved = input(false);
  /** What moves along the path: a tool or a list. */
  readonly what = input('tool');
  readonly opened = output<number>();
  readonly promoted = output<{ version: VersionSummary; target: Stage }>();
  /** Asks for a new version that starts as a copy of this one. */
  readonly copied = output<number>();
  /** Gives up a version that has not reached production. */
  readonly cancelled = output<VersionSummary>();
  protected readonly newest = computed(() => newestOf(this.versions()));
  protected readonly places = computed<Place[]>(() => {
    const at = (stage: Stage) => this.versions().find((v) => v.stage === stage);
    return [
      { stage: 'DRAFT', name: 'Development', about: 'Can be changed. Test data', version: at('DRAFT'), none: 'Nothing is being changed.', to: 'SANDBOX', action: 'Move to test' },
      { stage: 'SANDBOX', name: 'Test', about: 'Fixed. Test data', version: at('SANDBOX'), none: 'Nothing is being tested.', to: 'LIVE', action: 'Move to production' },
      { stage: 'LIVE', name: 'Production', about: 'What users have. Production data', version: at('LIVE'), none: `Users cannot see this ${this.what()} yet.`, to: null, action: '' },
    ];
  });
}
