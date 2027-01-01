// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { inject } from '@angular/core';
import { CanActivateFn, Router, Routes } from '@angular/router';
import { Session } from './core/session';
import type { ContentEditor } from './pages/content-editor';
import type { Designer } from './pages/designer';
import type { ToolAdmin } from './pages/tool-admin';

/** Hides tools and results from those who only read or write help. */
const resultReaders: CanActivateFn = () => inject(Session).seesResults() || inject(Router).parseUrl('/');
/** Hides pages for building tools. The server enforces the same rule. */
const toolEditors: CanActivateFn = () => inject(Session).editsTools() || inject(Router).parseUrl('/');
/** Hides pages for writing content. */
const contentEditors: CanActivateFn = () => inject(Session).editsContent() || inject(Router).parseUrl('/');
/** Hides pages for those who edit either. */
const editors: CanActivateFn = () => inject(Session).editsTools() || inject(Session).editsContent() || inject(Router).parseUrl('/');

export const routes: Routes = [
  { path: '', pathMatch: 'full', title: 'Explorer Desktop', loadComponent: () => import('./pages/home').then((m) => m.Home) },
  { path: 'tools', title: 'Tools', canActivate: [resultReaders], data: { kind: 'TOOL' }, loadComponent: () => import('./pages/tools').then((m) => m.Tools) },
  { path: 'tools/:id', title: 'Tool', canActivate: [resultReaders], loadComponent: () => import('./pages/tool').then((m) => m.ToolPage) },
  { path: 'tools/:id/manage', title: 'Versions and release', canActivate: [toolEditors], canDeactivate: [(page: ToolAdmin) => page.canLeave()], loadComponent: () => import('./pages/tool-admin').then((m) => m.ToolAdmin) },
  {
    path: 'tools/:id/design/:version', title: 'Workbench', canActivate: [toolEditors], canDeactivate: [(page: Designer) => page.canLeave()],
    loadComponent: () => import('./pages/designer').then((m) => m.Designer),
  },
  { path: 'lists', title: 'Shared lists', canActivate: [toolEditors], data: { kind: 'LIST' }, loadComponent: () => import('./pages/tools').then((m) => m.Tools) },
  { path: 'lists/:id', title: 'Shared list', canActivate: [toolEditors], canDeactivate: [(page: ToolAdmin) => page.canLeave()], loadComponent: () => import('./pages/tool-admin').then((m) => m.ToolAdmin) },
  { path: 'runs', title: 'Runs', canActivate: [resultReaders], loadComponent: () => import('./pages/runs').then((m) => m.Runs) },
  { path: 'runs/:id/compare', title: 'Compare runs', canActivate: [resultReaders], loadComponent: () => import('./pages/compare').then((m) => m.Compare) },
  { path: 'runs/:id', title: 'Run', canActivate: [resultReaders], loadComponent: () => import('./pages/run').then((m) => m.RunPage) },
  {
    path: 'data-sources', title: 'Data sources', canActivate: [toolEditors],
    loadComponent: () => import('./pages/data-sources').then((m) => m.DataSources),
  },
  { path: 'activity', title: 'Activity', canActivate: [toolEditors], loadComponent: () => import('./pages/activity').then((m) => m.Activity) },
  { path: 'help', title: 'Help and guides', loadComponent: () => import('./pages/help').then((m) => m.Help) },
  { path: 'transfer', title: 'Import and export', canActivate: [editors], loadComponent: () => import('./pages/transfer').then((m) => m.Transfer) },
  { path: 'content', title: 'Write content', canActivate: [contentEditors], loadComponent: () => import('./pages/contents').then((m) => m.Contents) },
  { path: 'content/:id', title: 'Explorer Desktop', loadComponent: () => import('./pages/content').then((m) => m.ContentPage) },
  {
    path: 'content/:id/edit', title: 'Edit content', canActivate: [contentEditors], canDeactivate: [(page: ContentEditor) => page.canLeave()],
    loadComponent: () => import('./pages/content-editor').then((m) => m.ContentEditor),
  },
  { path: '**', redirectTo: '' },
];
