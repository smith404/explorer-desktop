// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject, input, resource, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButton } from '@angular/material/button';
import { MatFormField, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';
import { MatOption, MatSelect } from '@angular/material/select';
import { Router, RouterLink } from '@angular/router';
import { Api, errorText } from '../core/api';
import { ItemKind, Tool } from '../core/models';
import { Session } from '../core/session';
import { PageHeader } from '../shared/page-header';
import { Pager, Paging } from '../shared/pager';
import { matches } from '../shared/matches';
import { Status } from '../shared/status';

/** The catalogue of tools or, for admins, of shared lists. */
@Component({
  selector: 'app-tools',
  imports: [FormsModule, MatButton, MatFormField, MatInput, MatLabel, MatOption, MatSelect, PageHeader, Pager, RouterLink, Status],
  template: `
    <app-page-header [title]="list() ? 'Shared lists' : 'Tools'" [about]="list() ? 'Choices that any tool can offer, such as countries or business dates.' : session.runs() ? 'Open a tool, make your choices and run it.' : 'Open a tool to see its latest results.'">
      @if (session.editsTools()) {
        <a mat-button routerLink="/transfer">Import or export</a>
        <button mat-flat-button type="button" [attr.aria-expanded]="creating()" (click)="creating.set(!creating())" data-tour-id="new-tool">{{ list() ? 'New list' : 'New tool' }}</button>
      }
    </app-page-header>
    @if (creating()) {
      <form class="panel filters" (ngSubmit)="create()">
        <mat-form-field><mat-label>Name</mat-label><input matInput name="name" maxlength="100" [(ngModel)]="name" /></mat-form-field>
        <mat-form-field class="spacer"><mat-label>Description</mat-label><input matInput name="description" maxlength="500" [(ngModel)]="description" /></mat-form-field>
        <button mat-button type="button" (click)="creating.set(false)">Cancel</button>
        <button mat-flat-button type="submit" [disabled]="!name().trim()">Create</button>
      </form>
    }
    @if (error() || tools.error()) { <p class="notice problem" role="alert">{{ error() || describe(tools.error()) }}</p> }
    <div class="filters">
      <mat-form-field class="find"><mat-label>Find by name or description</mat-label><input matInput type="search" name="find" [(ngModel)]="text" /></mat-form-field>
      @if (session.editsTools()) {
        <mat-form-field><mat-label>Stage</mat-label>
          <mat-select name="stage" [(ngModel)]="stage"><mat-option value="">All</mat-option><mat-option value="live">In production</mat-option><mat-option value="new">Not in production yet</mat-option></mat-select></mat-form-field>
      }
    </div>
    <ul class="tiles" data-tour-id="tool-list">
      @for (tool of paging.page(); track tool.id) {
        <li class="tile">
          <a [routerLink]="link(tool)">{{ tool.name }}</a>
          <p>{{ tool.description }}</p>
          @if (session.editsTools()) {
            <footer>
              @if (tool.liveVersion) { <app-status value="LIVE" /><span class="muted" [title]="'Version ' + tool.liveVersion">v{{ tool.liveVersion }}</span> } @else { <app-status value="DRAFT" text="Not in production yet" /> }
              @if (!list()) { <a [routerLink]="['/tools', tool.id, 'design', 'latest']" [attr.aria-label]="'Workbench for ' + tool.name">Workbench</a> }
              @if (!list()) { <a [routerLink]="['/tools', tool.id, 'manage']" [attr.aria-label]="'Versions and release of ' + tool.name">Versions</a> }
            </footer>
          }
        </li>
      }
    </ul>
    @if (tools.hasValue() && !paging.total()) { <p class="panel nothing">{{ tools.value().length ? 'Nothing matches.' : 'There is nothing here yet.' }}</p> }
    <app-pager [paging]="paging" [label]="list() ? 'Pages of lists' : 'Pages of tools'" />
  `,
})
export class Tools {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  protected readonly session = inject(Session);
  /** From the route. The router clears inputs that a route does not set, so a default here would be lost. */
  readonly kind = input.required<ItemKind>();
  protected readonly tools = resource({ params: () => this.kind(), loader: ({ params }) => this.api.tools(params) });
  protected readonly list = computed(() => this.kind() === 'LIST');
  protected readonly text = signal('');
  protected readonly stage = signal<'' | 'live' | 'new'>('');
  protected readonly paging = new Paging(computed(() => (this.tools.hasValue() ? this.tools.value() : []).filter((t) =>
    matches(this.text(), t.name, t.description) && (!this.stage() || (this.stage() === 'live') === !!t.liveVersion))), [24, 48, 96]);
  protected readonly creating = signal(false);
  protected readonly name = signal('');
  protected readonly description = signal('');
  protected readonly error = signal('');
  protected readonly describe = errorText;

  /** Tools that are not live yet have nothing for users to open. */
  protected link(tool: Tool): string[] {
    return tool.kind === 'LIST' ? ['/lists', tool.id] : tool.liveVersion ? ['/tools', tool.id] : ['/tools', tool.id, 'design', 'latest'];
  }

  protected async create(): Promise<void> {
    try {
      const { id } = await this.api.createTool(this.name(), this.description(), this.kind());
      await this.router.navigate(this.kind() === 'LIST' ? ['/lists', id] : ['/tools', id, 'design', 1]);
    } catch (e) {
      this.error.set(errorText(e));
    }
  }
}
