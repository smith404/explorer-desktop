// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { MatToolbar } from '@angular/material/toolbar';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Notices } from './core/notices';
import { ROLES, Session } from './core/session';
import { TourPlayer } from './tours/tour-player';
import { TourRecorder } from './tours/tour-recorder';
import { Tours } from './tours/tours';

@Component({
  selector: 'app-root',
  imports: [MatButton, MatToolbar, RouterLink, RouterLinkActive, RouterOutlet, TourPlayer, TourRecorder],
  template: `
    <mat-toolbar>
      <a class="brand" routerLink="/" data-tour-id="nav-home"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 13h4v7H4zM10 4h4v16h-4zM16 9h4v11h-4z" /></svg>Explorer Desktop</a>
      <nav aria-label="Main">
        @if (session.seesResults()) {
          <a mat-button routerLink="/tools" routerLinkActive="active" data-tour-id="nav-tools">Tools</a>
          <a mat-button routerLink="/runs" routerLinkActive="active" data-tour-id="nav-runs">Runs</a>
        }
        <a mat-button routerLink="/help" [class.active]="part() === 'help'" data-tour-id="nav-help">Help</a>
        @if (session.editsTools()) {
          <a mat-button routerLink="/lists" routerLinkActive="active" data-tour-id="nav-lists">Shared lists</a>
          <a mat-button routerLink="/data-sources" routerLinkActive="active" data-tour-id="nav-data-sources">Data sources</a>
          <a mat-button routerLink="/activity" routerLinkActive="active" data-tour-id="nav-activity">Activity</a>
        }
        @if (session.editsContent()) {
          <a mat-button routerLink="/content" [class.active]="part() === 'content'" data-tour-id="nav-content">Write content</a>
        }
        @if (session.editsTools() || session.editsContent()) {
          <a mat-button routerLink="/transfer" routerLinkActive="active" data-tour-id="nav-transfer">Import/export</a>
        }
      </nav>
      <span class="spacer"></span>
      @if (notices.finished().length; as count) {
        <a mat-button routerLink="/" data-tour-id="finished-runs">{{ count === 1 ? '1 run finished' : count + ' runs finished' }}</a>
      }
      @if (tours.here(); as tour) {
        <button mat-button type="button" [title]="tour.name" [disabled]="!!tours.playing()" (click)="tours.start(tour)" data-tour-id="show-me-around">{{ tour.stop && !tour.finished && !tours.playing() ? 'Continue the tour' : 'Show me around' }}</button>
      }
      @if (!session.development()) { <span class="who">{{ session.name() }}</span> }
      @else {
        <details class="roles">
          <summary aria-label="Roles to try">{{ roleNames() }}</summary>
          <fieldset><legend>Roles to try</legend>
            @for (r of roles; track r.id) { <label><input type="checkbox" [checked]="chosenRoles().includes(r.id)" (change)="toggle(r.id)" />{{ r.name }}</label> }
            <button mat-flat-button type="button" [disabled]="!chosenRoles().length" (click)="session.useDevelopmentRoles(chosenRoles())">Use these roles</button>
          </fieldset>
        </details>
      }
    </mat-toolbar>
    <main>
      @if (session.expired()) {
        <div class="expired" role="alertdialog" aria-label="Sign in again">
          <p><strong>Your sign-in has expired.</strong> Sign in again to go on. Nothing on this page is lost.</p>
          @if (session.expiredProblem()) { <p class="error">{{ session.expiredProblem() }}</p> }
          <button mat-flat-button type="button" (click)="session.signInAgain()">Sign in again</button>
        </div>
      }
      @if (session.problem()) {
        <p class="error" role="alert">{{ session.problem() }}</p>
        @if (session.canRetry()) { <button mat-flat-button type="button" (click)="session.retry()">Try again</button> }
      } @else {
        <router-outlet />
      }
    </main>
    <app-tour-player />
    <!-- It brings the text editor, which only people who make tours need. -->
    @if (tours.recording()) { @defer { <app-tour-recorder /> } }
  `,
  styles: `
    mat-toolbar { --mat-toolbar-container-background-color: var(--mat-sys-surface-container-lowest); border-bottom: 1px solid var(--mat-sys-outline-variant); gap: 16px; }
    .brand { display: flex; align-items: center; gap: 8px; font: var(--mat-sys-title-medium); font-weight: 600; color: inherit; text-decoration: none; }
    .brand svg { width: 22px; height: 22px; fill: var(--mat-sys-primary); }
    .who { font: var(--mat-sys-body-small); }
    .roles { position: relative; font: var(--mat-sys-body-medium); }
    .roles summary { padding: 6px 12px; border: 1px solid var(--mat-sys-outline); border-radius: 8px; cursor: pointer; white-space: nowrap; }
    .roles fieldset { position: absolute; right: 0; top: calc(100% + 4px); z-index: 10; display: flex; flex-direction: column; gap: 8px; margin: 0; padding: 12px 16px; border: 1px solid var(--mat-sys-outline-variant); border-radius: 8px; background: var(--mat-sys-surface-container-lowest); box-shadow: var(--mat-sys-level2); }
    .roles legend { position: absolute; clip-path: inset(50%); } .roles label { display: flex; align-items: center; gap: 8px; white-space: nowrap; }
    @media (max-width: 1200px) {
      mat-toolbar { flex-wrap: wrap; height: auto; padding: 8px 16px; gap: 4px 8px; } nav { order: 1; display: flex; flex-wrap: wrap; width: 100%; }
      main { padding: 16px 16px 32px; }
    }
    .expired { position: sticky; top: 8px; z-index: 20; display: flex; flex-wrap: wrap; align-items: center; gap: 8px 16px; margin-bottom: 16px; padding: 12px 16px; border-radius: 8px; background: var(--mat-sys-surface-container-lowest); border: 1px solid var(--mat-sys-primary); box-shadow: var(--mat-sys-level3); } .expired p { margin: 0; }
    .active { background: var(--mat-sys-secondary-container); }
    main { max-width: 1440px; margin: 0 auto; padding: 20px 24px 40px; }
    main:has(app-designer) { max-width: none; padding: 12px 24px 12px; }
  `,
})
export class App implements OnInit {
  protected readonly session = inject(Session);
  protected readonly roles = ROLES;
  protected readonly chosenRoles = signal(this.session.developmentRoles());
  protected readonly roleNames = computed(() => ROLES.filter((r) => this.session.developmentRoles().includes(r.id)).map((r) => r.name).join(' + '));
  protected readonly tours = inject(Tours);
  /** Reading a page belongs to Help, although its address starts like the ones for writing. */
  protected readonly part = computed(() => {
    const path = this.tours.path();
    return path === '/content' || (path.startsWith('/content/') && path.endsWith('/edit')) ? 'content' : path === '/help' || path.startsWith('/content/') ? 'help' : '';
  });
  protected readonly notices = inject(Notices);

  ngOnInit(): void {
    if (!this.session.problem()) {
      void this.notices.start();
    }
  }

  protected toggle(role: string): void {
    this.chosenRoles.update((all) => (all.includes(role) ? all.filter((r) => r !== role) : [...all, role]));
  }
}
