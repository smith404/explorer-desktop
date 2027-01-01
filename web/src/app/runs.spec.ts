// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { inputBinding, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { describe, expect, it, vi } from 'vitest';
import { Api, errorText } from './core/api';
import { Run, RunDetail, Widget } from './core/models';
import { Compare } from './pages/compare';
import { RunPage } from './pages/run';
import { ResultGrid } from './shared/result-grid';
import { changedInputs } from './shared/run-inputs';
import { standardPage } from './tool-ui/standard-page';
import { ToolState } from './tool-ui/tool-state';
import { WidgetView } from './tool-ui/widget-view';

const run = (id: string, day: number, inputs = {}, extra: Partial<Run> = {}): Run => ({
  id, toolId: 't', toolName: 'Stress', version: 1, environment: 'LIVE', status: 'SUCCEEDED', requestedBy: 'ann', requestedAt: `2026-01-0${day}T10:00:00`, inputs: JSON.stringify(inputs), ...extra,
} as Run);
const detail = (r: Run): RunDetail => ({ run: r, documents: [], canCancel: false, steps: [{ stepId: 'loss', status: 'SUCCEEDED', rowCount: 1, byteCount: 1, error: null }] });
const button = (root: HTMLElement, text: string) => [...root.querySelectorAll('button')].find((b) => b.textContent?.trim() === text) as HTMLButtonElement;
const COLUMNS = [{ name: 'country', type: 'STRING' as const }, { name: 'year', type: 'LONG' as const }, { name: 'loss', type: 'DECIMAL' as const }];

describe('Compare', () => {
  async function open(others: Run[], total = 2) {
    const now = run('r3', 3, { country: ['IT'], day: 'x' });
    const all = [now, ...others];
    const changes = vi.fn().mockResolvedValue({ total, columns: [{ name: 'country', type: 'STRING' }, { name: 'loss before', type: 'DECIMAL' }, { name: 'loss after', type: 'DECIMAL' }, { name: 'loss change', type: 'DECIMAL' }],
      rows: [['IT', '10.50', '1200.75', '1190.25'], [null, '3.00', null, '-3.00']].slice(0, total) });
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: Api, useValue: { changes, runs: () => Promise.resolve(all),
      run: (id: string) => Promise.resolve(detail(all.find((r) => r.id === id) ?? now)), rows: () => Promise.resolve({ columns: COLUMNS, rows: [], total: 0 }) } }] });
    const other = signal<string | undefined>(undefined);
    const fixture = TestBed.createComponent(Compare, { bindings: [inputBinding('id', () => 'r3'), inputBinding('with', other)] });
    await fixture.whenStable();
    return { fixture, root: fixture.nativeElement as HTMLElement, changes, other };
  }

  it('compares with the run before, by the columns that are not amounts', async () => {
    const { fixture, root, changes, other } = await open([run('r4', 4), run('r2', 2, { country: ['IT', 'ES'], day: 'x' }), run('bad', 2, {}, { status: 'FAILED' }), run('r1', 1)]);
    expect(changes).toHaveBeenLastCalledWith('r3', 'loss', 'r2', ['country'], ['loss'], false);
    const text = root.textContent ?? '';
    expect(text).toContain('2 differences, largest change first.');
    expect([...root.querySelectorAll('tbody')].map((t) => [...t.querySelectorAll('td')].map((c) => c.textContent?.trim()))).toEqual([
      ['country', 'IT; ES', 'IT'], ['IT', '10.5', '1,200.75', '+1,190.25', '(blank)', '3', 'none', '-3']]);
    other.set('r1');
    await fixture.whenStable();
    expect(changes).toHaveBeenLastCalledWith('r3', 'loss', 'r1', ['country'], ['loss'], false);
  });

  it('says so when nothing changed or there is nothing to compare', async () => {
    expect((await open([run('r2', 2, { country: ['IT'], day: 'x' })], 0)).root.textContent).toMatch(/same choices[\s\S]*Nothing changed/);
    TestBed.resetTestingModule();
    const { root, changes } = await open([]);
    expect(root.textContent).toContain('no other finished run');
    expect(changes).not.toHaveBeenCalled();
  });

  it('finds choices that were added, removed or changed', () => {
    expect(changedInputs('{"a":1,"b":[1],"c":null}', '{"b":[1],"d":"x"}')).toEqual([{ name: 'a', before: '1', after: '' }, { name: 'd', before: '', after: 'x' }]);
  });
});

describe('saving a result', () => {
  it('asks for the rows on screen as a file, and explains a refusal', async () => {
    const exportResult = vi.fn().mockResolvedValue(new Blob(['x']));
    TestBed.configureTestingModule({ providers: [{ provide: Api, useValue: { exportResult, rows: () => Promise.resolve({ columns: COLUMNS, rows: [['IT', 1, '1.00']], total: 1 }) } }] });
    URL.createObjectURL = vi.fn().mockReturnValue('blob:x');
    URL.revokeObjectURL = vi.fn();
    const names: string[] = [];
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) { names.push(this.download); });
    const filters = [{ column: 'country', values: ['IT'] }];
    const fixture = TestBed.createComponent(ResultGrid, { bindings: [inputBinding('runId', () => '12345678-9'), inputBinding('stepId', () => 'loss'), inputBinding('filters', () => filters)] });
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    button(root, 'Save as Excel').click();
    await fixture.whenStable();
    expect(exportResult).toHaveBeenCalledWith('12345678-9', 'loss', 'XLSX', expect.objectContaining({ filters }));
    expect(names).toEqual(['loss-12345678.xlsx']);
    exportResult.mockRejectedValue(new Error('Too many rows'));
    button(root, 'Save as CSV').click();
    await fixture.whenStable();
    expect(root.querySelector('[role=alert]')?.textContent).toBe('Too many rows');
  });

  it('reads the reason from an error that arrives as a file', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const http = TestBed.inject(HttpTestingController);
    for (const [body, message] of [['{"detail":"Too large"}', 'Too large'], ['<html>', 'Something went wrong. Please try again.']] as const) {
      const failed = TestBed.inject(Api).exportResult('r', 's', 'CSV', { offset: 0, limit: 1, sort: null, descending: false, search: '' }).catch(errorText);
      http.expectOne('/api/runs/r/steps/s/export?format=CSV').flush(new Blob([body]), { status: 400, statusText: 'Bad' });
      expect(await failed).toBe(message);
    }
  });
});

describe('reusing results', () => {
  it('is off until asked for, and shows how old the data is', async () => {
    const startRun = vi.fn().mockResolvedValue({ id: 'r1' });
    const reused = detail(run('r1', 5));
    reused.steps = ['2026-01-05T09:00:00', '2026-01-04T09:00:00'].flatMap((reusedFrom, i) => reused.steps.map((s) => ({ ...s, stepId: `s${i}`, reusedFrom })));
    TestBed.configureTestingModule({ providers: [ToolState, { provide: Api, useValue: { startRun, run: () => Promise.resolve(reused), waitingRuns: () => Promise.resolve([]) } }] });
    const state = TestBed.inject(ToolState);
    state.open({ toolId: 't', version: null, environment: 'LIVE', inputs: [], closed: false });
    const widget = { id: 'w', type: 'RUN', title: null, options: {} } as unknown as Widget;
    const fixture = TestBed.createComponent(WidgetView, { bindings: [inputBinding('widget', () => widget)] });
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    button(root, 'Run').click();
    await fixture.whenStable();
    expect(startRun).toHaveBeenLastCalledWith('t', null, {}, false, null, false);
    root.querySelector<HTMLInputElement>('input[type=checkbox]')?.click();
    await fixture.whenStable();
    button(root, 'Run').click();
    await fixture.whenStable();
    expect(startRun).toHaveBeenLastCalledWith('t', null, {}, true, null, false);
    expect(root.textContent).toMatch(/Includes data read Jan 4, 2026/);
  });
});

describe('documents', () => {
  it('are downloaded from a run and from the page of a tool', async () => {
    const run = { id: 'r1', toolId: 't', toolName: 'Report', version: 1, environment: 'LIVE', status: 'SUCCEEDED', inputs: '{}', requestedBy: 'a', requestedAt: '2026-01-31T10:00:00', startedAt: null, finishedAt: null } as Run;
    const steps = [{ stepId: 'rows', status: 'SUCCEEDED', rowCount: 1, byteCount: 1, error: null }, { stepId: 'doc', status: 'SUCCEEDED', rowCount: 0, byteCount: 1, error: null }];
    const document_ = vi.fn().mockRejectedValueOnce(new Error('It is gone')).mockResolvedValue({ name: 'Report 1.docx', data: new Blob() });
    const saved: string[] = [];
    vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:x');
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) { saved.push(this.download); });
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: Api, useValue: {
      run: () => Promise.resolve({ run, steps, documents: ['doc'], canCancel: false, unseen: false }), document: document_, waitingRuns: () => Promise.resolve([]),
      rows: () => Promise.resolve({ columns: [{ name: 'n', type: 'LONG' }], rows: [[1]], total: 1 }),
    } }] });
    const fixture = TestBed.createComponent(RunPage, { bindings: [inputBinding('id', () => 'r1')] });
    const root = fixture.nativeElement as HTMLElement;
    await vi.waitFor(() => expect(root.textContent).toContain('Result of rows'));
    const button = root.querySelector<HTMLButtonElement>('app-document-button button');
    for (const text of ['It is gone', '']) {
      button?.click();
      await fixture.whenStable();
      expect(root.querySelector('app-document-button [role=alert]')?.textContent ?? '').toBe(text);
    }
    expect(saved).toEqual(['Report 1.docx']);
    expect(standardPage([], ['rows', 'doc'], ['doc']).widgets.map((w) => [w.type, w.step, w.y])).toEqual([['RUN', null, 0], ['DOWNLOAD', 'doc', 2], ['GRID', 'rows', 4]]);
    vi.restoreAllMocks();
  });
});
