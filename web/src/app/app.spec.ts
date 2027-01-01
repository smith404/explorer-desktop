// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { HttpErrorResponse, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { inputBinding, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router, withComponentInputBinding } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { Api, errorText } from './core/api';
import { Definition, Edition, ResultPage, ResultQuery, RunDetail } from './core/models';
import { Session } from './core/session';
import { signInInterceptor } from './core/sign-in.interceptor';
import { App } from './app';
import { DefinitionEditor } from './pages/definition-editor';
import { RunPage } from './pages/run';
import { DataSources } from './pages/data-sources';
import { Runs } from './pages/runs';
import { ToolPage } from './pages/tool';
import { ToolAdmin } from './pages/tool-admin';
import { Tools } from './pages/tools';
import { reveal } from './tours/tours';
import { routes } from './routes';
import { ResultGrid } from './shared/result-grid';

const page: ResultPage = {
  columns: [{ name: 'region', type: 'STRING' }, { name: 'total', type: 'DECIMAL' }], rows: [['North 1.5000', '1.5000'], [null, '2']], total: 120,
};

function provideApi(api: Partial<Record<keyof Api, unknown>>): void {
  TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: Api, useValue: api }] });
}

function button(root: HTMLElement, text: string): HTMLButtonElement {
  const found = [...root.querySelectorAll('button')].find((b) => b.textContent?.trim().startsWith(text));
  if (!found) {
    throw new Error(`No button "${text}"`);
  }
  return found;
}

describe('ResultGrid', () => {
  it('shows a page and asks the server to sort', async () => {
    const queries: ResultQuery[] = [];
    provideApi({ rows: (_r: string, _s: string, q: ResultQuery) => { queries.push(q); return Promise.resolve(page); } });
    const fixture = TestBed.createComponent(ResultGrid, { bindings: [inputBinding('runId', () => 'r'), inputBinding('stepId', () => 's')] });
    await fixture.whenStable();
    expect([...(fixture.nativeElement as HTMLElement).querySelectorAll('td')].slice(0, 2).map((c) => c.textContent?.trim())).toEqual(['North 1.5000', '1.50']);
    const root = fixture.nativeElement as HTMLElement;
    expect(root.querySelectorAll('tbody tr').length).toBe(2);
    expect(root.textContent).toContain('120');
    for (const expected of [{ sort: 'total', descending: false }, { sort: 'total', descending: true }, { sort: null, descending: false }]) {
      button(root, 'total').click();
      await fixture.whenStable();
      expect(queries.at(-1)).toMatchObject({ ...expected, offset: 0 });
    }
  });
});

describe('RunPage', () => {
  const detail = (status: string): RunDetail => ({
    run: { id: 'r', toolId: 't', toolName: 'Exposure', version: 3, environment: 'LIVE', status, inputs: '{"day":"2026-01-31","x":""}',
      requestedBy: 'sam', requestedAt: '2026-01-31T10:00:00', startedAt: null, finishedAt: null },
    steps: [{ stepId: 'load', status, rowCount: 1200, byteCount: 1, error: null }], documents: [], canCancel: status === 'RUNNING',
  });

  it('polls until the run ends and then shows the last result', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const run = vi.fn().mockResolvedValueOnce(detail('RUNNING')).mockResolvedValue(detail('SUCCEEDED'));
    provideApi({ run, rows: () => Promise.resolve(page) });
    const fixture = TestBed.createComponent(RunPage, { bindings: [inputBinding('id', () => 'r')] });
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    expect(button(root, 'Cancel run')).toBeTruthy();
    await vi.advanceTimersByTimeAsync(3100);
    await fixture.whenStable();
    expect(root.textContent).toContain('Result of load');
    await vi.advanceTimersByTimeAsync(10000);
    expect(run).toHaveBeenCalledTimes(2);
    vi.useRealTimers();
  });
});

describe('ToolAdmin', () => {
  it('offers the next stage for each version', async () => {
    const promote = vi.fn().mockResolvedValue(undefined);
    const definition: Definition = { schemaVersion: 1, inputs: [], steps: [] };
    const summary = { author: 'a', createdAt: '', promotedBy: null, promotedAt: null };
    provideApi({
      tool: () => Promise.resolve({ id: 't', name: 'Exposure', description: '', liveVersion: 1, kind: 'TOOL' }), dataSources: () => Promise.resolve([]), tools: () => Promise.resolve([]), promote,
      versions: () => Promise.resolve([{ ...summary, version: 3, stage: 'DRAFT' }, { ...summary, version: 2, stage: 'LIVE' }, { ...summary, version: 1, stage: 'RETIRED' }]),
      version: (_: string, version: number) => Promise.resolve({ version, stage: 'DRAFT', revision: 1, definition }),
    });
    const fixture = TestBed.createComponent(ToolAdmin, { bindings: [inputBinding('id', () => 't')] });
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    expect(root.textContent).toContain('Restore to production');
    expect([...root.querySelectorAll('app-release-path strong')].map((n) => n.textContent)).toEqual(['Development', 'Test', 'Production']);
    expect(root.querySelector('app-release-path')?.textContent).toContain('Nothing is being tested.');
    button(root, 'Move to test').click();
    await fixture.whenStable();
    expect(promote).toHaveBeenCalledWith('t', 3, 'SANDBOX');
  });

  it('cancels a version before production, and shows the one that is left', async () => {
    const definition: Definition = { schemaVersion: 1, inputs: [], steps: [{ id: 'a', name: null, type: 'SQL', connection: 's', code: '', format: null, dependsOn: [] }] };
    const versions = [{ version: 2, stage: 'DRAFT' }, { version: 1, stage: 'LIVE' }].map((v) => ({ ...v, author: 'a', createdAt: '', promotedBy: null, promotedAt: null }));
    const cancelVersion = vi.fn().mockImplementation(() => { versions.splice(0, 1, { ...versions[0], stage: 'CANCELLED' } as (typeof versions)[0]); return Promise.resolve(); });
    provideApi({
      tool: () => Promise.resolve({ id: 't', name: 'Exposure', description: '', liveVersion: 1, kind: 'TOOL' }), dataSources: () => Promise.resolve([]), tools: () => Promise.resolve([]), cancelVersion,
      versions: () => Promise.resolve([...versions]), version: (_: string, version: number) => Promise.resolve({ version, stage: versions.find((v) => v.version === version)?.stage, revision: 1, definition }),
    });
    const fixture = TestBed.createComponent(ToolAdmin, { bindings: [inputBinding('id', () => 't')] });
    const root = fixture.nativeElement as HTMLElement;
    await fixture.whenStable();
    const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValue(true);
    button(root, 'Cancel this version').click();
    expect(cancelVersion).not.toHaveBeenCalled();
    button(root, 'Cancel this version').click();
    await vi.waitFor(() => expect(root.querySelector('app-release-path')?.textContent).toContain('New version from 1'));
    await fixture.whenStable();
    expect([cancelVersion.mock.lastCall, root.querySelector('.version')?.textContent]).toEqual([['t', 2], 'Version 1 Production']);
    const cancelled = root.querySelector('.data tbody tr');
    expect([cancelled?.textContent?.includes('Cancelled'), cancelled?.textContent?.includes('Restore')]).toEqual([true, false]);
    expect(cancelled?.textContent).not.toContain('Test');
    confirm.mockRestore();
  });

  it('keeps each part on its own tab, and asks before moving to production', async () => {
    const promote = vi.fn().mockResolvedValue(undefined);
    const definition: Definition = { schemaVersion: 1, inputs: [], steps: [] };
    provideApi({
      tool: () => Promise.resolve({ id: 't', name: 'Exposure', description: '', liveVersion: null, kind: 'TOOL' }), dataSources: () => Promise.resolve([]), tools: () => Promise.resolve([]), promote,
      versions: () => Promise.resolve([{ version: 1, stage: 'SANDBOX', author: 'a', createdAt: '', promotedBy: null, promotedAt: null }]),
      version: () => Promise.resolve({ version: 1, stage: 'SANDBOX', revision: 1, definition }),
    });
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const fixture = TestBed.createComponent(ToolAdmin, { bindings: [inputBinding('id', () => 't'), inputBinding('part', () => 'test')] });
    const root = fixture.nativeElement as HTMLElement;
    document.body.append(root);
    await fixture.whenStable();
    const shown = () => [...root.querySelectorAll<HTMLElement>('[role=tabpanel]')].filter((p) => !p.closest('[hidden]')).map((p) => p.getAttribute('aria-labelledby'));
    expect(shown()).toEqual(['tab-test']);
    reveal('tool-versions');
    await fixture.whenStable();
    expect(shown()).toEqual(['tab-versions']);
    expect(navigate).toHaveBeenLastCalledWith([], { queryParams: { part: null }, replaceUrl: true });
    root.querySelector('#tab-versions')?.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight' }));
    await fixture.whenStable();
    expect([shown(), document.activeElement?.id]).toEqual([['tab-test'], 'tab-test']);
    // A tool is built in the workbench, so nothing here changes it.
    expect([root.querySelector('app-definition-editor'), root.querySelector('[data-tour-id=open-designer]')?.getAttribute('href')]).toEqual([null, '/tools/t/design/1']);
    const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValue(true);
    button(root, 'Move to production').click();
    expect(promote).not.toHaveBeenCalled();
    button(root, 'Move to production').click();
    await fixture.whenStable();
    expect([confirm.mock.calls.length, promote.mock.calls[0]]).toEqual([2, ['t', 1, 'LIVE']]);
    root.remove();
  });
});

describe('saving a draft', () => {
  it('shows problems, tracks revisions and creates new drafts', async () => {
    const definition: Definition = {
      schemaVersion: 1, inputs: [], list: { items: [], valueColumn: 'a', labelColumn: null, groupColumn: null, refreshHours: null },
      steps: [{ id: 'a', name: null, type: 'SQL', connection: 'sales', code: 'SELECT 1 a', format: null, dependsOn: [] }],
    };
    const saveDraft = vi.fn().mockResolvedValueOnce({ revision: 2, problems: ['Connection missing'] })
      .mockRejectedValue(new HttpErrorResponse({ status: 409, error: { detail: 'Someone else changed this version' } }));
    const newDraft = vi.fn().mockResolvedValue({ version: 2, stage: 'DRAFT', revision: 1, definition });
    const versions = [{ version: 1, stage: 'DRAFT', author: 'a', createdAt: '', promotedBy: null, promotedAt: null }];
    provideApi({
      tool: () => Promise.resolve({ id: 't', name: 'T', description: '', liveVersion: null, kind: 'LIST' }), dataSources: () => Promise.resolve([]), tools: () => Promise.resolve([]),
      versions: () => Promise.resolve(versions), version: () => Promise.resolve({ version: 1, stage: versions[0]?.stage, revision: 1, definition }),
      saveDraft, newDraft,
    });
    const fixture = TestBed.createComponent(ToolAdmin, { bindings: [inputBinding('id', () => 't')] });
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    button(root, 'SQL query').click();
    await fixture.whenStable();
    expect(root.textContent).toContain('as it was last saved');
    button(root, 'Save').click();
    await fixture.whenStable();
    expect(root.textContent).toContain('Connection missing');
    button(root, 'Save').click();
    await fixture.whenStable();
    expect(saveDraft.mock.calls[1]?.[1]).toMatchObject({ revision: 2 });
    expect(root.textContent).toContain('changed by someone else');
  });

  it('starts a new version from the one in production', async () => {
    const definition: Definition = { schemaVersion: 1, inputs: [], steps: [] };
    const newDraft = vi.fn().mockResolvedValue({ version: 2, stage: 'DRAFT', revision: 1, definition });
    provideApi({
      tool: () => Promise.resolve({ id: 't', name: 'T', description: '', liveVersion: 1, kind: 'TOOL' }), dataSources: () => Promise.resolve([]), tools: () => Promise.resolve([]), newDraft,
      versions: () => Promise.resolve([{ version: 1, stage: 'LIVE', author: 'a', createdAt: '', promotedBy: 'b', promotedAt: '2026-01-01T00:00:00' }]),
      version: () => Promise.resolve({ version: 1, stage: 'LIVE', revision: 1, definition }),
    });
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const fixture = TestBed.createComponent(ToolAdmin, { bindings: [inputBinding('id', () => 't')] });
    await fixture.whenStable();
    button(fixture.nativeElement as HTMLElement, 'New version from this').click();
    await fixture.whenStable();
    expect(newDraft).toHaveBeenCalledWith('t', 1);
    expect(navigate).toHaveBeenLastCalledWith(['/tools', 't', 'design', 2]);
  });

  it('replaces what is in development with an earlier version, once that is confirmed', async () => {
    const steps = (code: string): Definition => ({ schemaVersion: 1, inputs: [], steps: [{ id: 'a', name: null, type: 'SQL', connection: 'sales', code, format: null, dependsOn: [] }] });
    const saveDraft = vi.fn().mockResolvedValue({ revision: 5, problems: [] });
    const summary = { author: 'a', createdAt: '', promotedBy: null, promotedAt: null };
    provideApi({
      tool: () => Promise.resolve({ id: 't', name: 'T', description: '', liveVersion: 1, kind: 'TOOL' }), dataSources: () => Promise.resolve([]), tools: () => Promise.resolve([]), saveDraft,
      versions: () => Promise.resolve([{ ...summary, version: 2, stage: 'DRAFT' }, { ...summary, version: 1, stage: 'LIVE' }]),
      version: (_: string, version: number) => Promise.resolve(version === 2 ? { version, stage: 'DRAFT', revision: 4, definition: steps('SELECT 2') } : { version, stage: 'LIVE', revision: 1, definition: steps('SELECT 1') }),
    });
    const fixture = TestBed.createComponent(ToolAdmin, { bindings: [inputBinding('id', () => 't')] });
    await fixture.whenStable();
    const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false).mockReturnValue(true);
    button(fixture.nativeElement as HTMLElement, 'New version from this').click();
    expect(saveDraft).not.toHaveBeenCalled();
    button(fixture.nativeElement as HTMLElement, 'New version from this').click();
    await fixture.whenStable();
    expect(confirm.mock.calls[0]?.[0]).toContain('Version 2 is already in development');
    expect(saveDraft).toHaveBeenCalledWith('t', expect.objectContaining({ version: 2, revision: 4 }), steps('SELECT 1'));
  });
});

describe('pages', () => {
  const tool = { id: 't', name: 'Exposure', description: 'By region', liveVersion: null, kind: 'TOOL' };

  async function show(type: Parameters<typeof TestBed.createComponent>[0], admin: boolean, bindings: ReturnType<typeof inputBinding>[] = []) {
    TestBed.inject(Session).editsTools.set(admin);
    const fixture = TestBed.createComponent(type, { bindings });
    await fixture.whenStable();
    return { fixture, root: fixture.nativeElement as HTMLElement };
  }

  it('lets only admins create tools', async () => {
    const createTool = vi.fn().mockResolvedValue({ id: 'new' });
    TestBed.configureTestingModule({ providers: [provideHttpClient()] });
    provideApi({ tools: () => Promise.resolve([tool]), createTool });
    vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    expect((await show(Tools, false, [inputBinding('kind', () => 'TOOL')])).root.textContent).not.toContain('New tool');
    const { fixture, root } = await show(Tools, true, [inputBinding('kind', () => 'TOOL')]);
    expect(root.textContent).toContain('Not in production yet');
    button(root, 'New tool').click();
    await fixture.whenStable();
    const name = root.querySelector<HTMLInputElement>('form input');
    if (name) {
      name.value = 'New one';
      name.dispatchEvent(new Event('input'));
    }
    await fixture.whenStable();
    button(root, 'Create').click();
    expect(createTool).toHaveBeenCalledWith('New one', '', 'TOOL');
  });

  it('lists tools and shared lists at their own addresses', async () => {
    const tools = vi.fn((kind: string) => (kind === 'LIST' ? Promise.reject(new Error('offline')) : Promise.resolve([tool])));
    TestBed.configureTestingModule({ providers: [provideRouter(routes, withComponentInputBinding()), provideHttpClient(), { provide: Api, useValue: { tools } }] });
    TestBed.inject(Session).editsTools.set(true);
    TestBed.inject(Session).seesResults.set(true);
    const harness = await RouterTestingHarness.create('/tools');
    await harness.fixture.whenStable();
    expect(tools).toHaveBeenLastCalledWith('TOOL');
    expect(harness.routeNativeElement?.textContent).toContain('Exposure');
    await harness.navigateByUrl('/lists');
    await harness.fixture.whenStable();
    expect(tools).toHaveBeenLastCalledWith('LIST');
    expect(harness.routeNativeElement?.textContent).toContain('offline');
    expect(harness.routeNativeElement?.textContent).not.toContain('nothing here');
  });

  it('shows tools to users and management to admins', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient()] });
    provideApi({
      form: () => Promise.resolve({ tool, version: 1, environment: 'LIVE', inputs: [], steps: [], documents: [], page: null, values: null }),
      tool: () => Promise.resolve(tool), versions: () => Promise.resolve([]), dataSources: () => Promise.resolve([]), tools: () => Promise.resolve([]),
    });
    TestBed.inject(Session).runs.set(true);
    const user = (await show(ToolPage, false, [inputBinding('id', () => 't')])).root;
    expect(button(user, 'Run')).toBeTruthy();
    expect(user.textContent).not.toContain('Versions');
    expect((await show(ToolPage, true, [inputBinding('id', () => 't')])).root.textContent).toContain('Versions and release');
    expect((await show(ToolAdmin, true, [inputBinding('id', () => 't')])).root.textContent).toContain('Actions');
  });

  it('shows the latest result to those who cannot run tools', async () => {
    const run = { id: 'r', toolId: 't', toolName: 'Exposure', version: 1, environment: 'LIVE', status: 'SUCCEEDED', inputs: '{"day":"Monday"}', requestedBy: 'kim', requestedAt: '2026-01-31T10:00:00', startedAt: null, finishedAt: null };
    const day = { name: 'day', label: 'Day', help: null, type: 'TEXT', required: true, multiple: false, defaultValue: null, initial: null, min: null, max: null, list: null, parent: null, columns: [] };
    const runForm = vi.fn().mockResolvedValue({ tool: { ...tool, liveVersion: 1 }, version: 1, environment: 'LIVE', inputs: [day], steps: [], documents: [], page: null, values: { day: 'Monday' } });
    TestBed.configureTestingModule({ providers: [provideHttpClient()] });
    provideApi({ runs: () => Promise.resolve([{ ...run, id: 'bad', status: 'FAILED' }, run]), runForm, run: () => Promise.resolve({ run, steps: [], documents: [], canCancel: false }) });
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const { root } = await show(ToolPage, false, [inputBinding('id', () => 't')]);
    expect(runForm).toHaveBeenCalledWith('r');
    expect(navigate.mock.calls[0]?.[1]).toMatchObject({ queryParams: { run: 'r' } });
    expect(root.textContent).toContain('needs the Tool User role');
    expect([...root.querySelectorAll('button')].some((b) => b.textContent?.trim() === 'Run')).toBe(false);
    const input = root.querySelector<HTMLInputElement>('app-input-field input');
    expect([input?.value, input?.matches(':disabled')]).toEqual(['Monday', true]);
  });

  it('brings back a person\'s own last results with their choices', async () => {
    const run = { id: 'r', toolId: 't', toolName: 'Exposure', version: 1, environment: 'LIVE', status: 'SUCCEEDED', inputs: '{"day":"Monday"}', requestedBy: 'kim', requestedAt: '2026-01-31T10:00:00', startedAt: null, finishedAt: null };
    const day = { name: 'day', label: 'Day', help: null, type: 'TEXT', required: true, multiple: false, defaultValue: null, initial: null, min: null, max: null, list: null, parent: null, columns: [] };
    const form = { tool: { ...tool, liveVersion: 1 }, version: 1, environment: 'LIVE', inputs: [day], steps: [], documents: [], page: null, values: null };
    const latestRun = vi.fn().mockResolvedValue(run);
    TestBed.configureTestingModule({ providers: [provideHttpClient()] });
    provideApi({ form: () => Promise.resolve(form), runForm: () => Promise.resolve({ ...form, values: { day: 'Monday' } }), latestRun, run: () => Promise.resolve({ run, steps: [], documents: [], canCancel: false }) });
    TestBed.inject(Session).runs.set(true);
    const address = signal<string | undefined>(undefined);
    vi.spyOn(TestBed.inject(Router), 'navigate').mockImplementation((_, extras) => { address.set(extras?.queryParams?.['run'] as string); return Promise.resolve(true); });
    const { root, fixture } = await show(ToolPage, false, [inputBinding('id', () => 't'), inputBinding('run', address)]);
    expect(latestRun).toHaveBeenCalledWith('t');
    expect(root.querySelector<HTMLInputElement>('app-input-field input')?.value).toBe('');
    expect(button(root, 'Show my last results').title).toMatch(/^From .*2026/);
    button(root, 'Show my last results').click();
    await fixture.whenStable();
    expect(root.querySelector<HTMLInputElement>('app-input-field input')?.value).toBe('Monday');
    expect(root.textContent).not.toContain('Show my last results');
    expect(root.textContent).toContain('Run details');
    expect(root.textContent).not.toContain('different choices');
    latestRun.mockResolvedValue({ ...run, status: 'RUNNING' });
    expect((await show(ToolPage, false, [inputBinding('id', () => 't')])).root.textContent).toContain('Show my run in progress');
    latestRun.mockResolvedValue(null);
    expect((await show(ToolPage, false, [inputBinding('id', () => 't')])).root.textContent).not.toContain('Show my');
  });

  it('lists runs and reports errors', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient()] });
    provideApi({ runs: () => Promise.reject(new Error('offline')) });
    expect((await show(Runs, false)).root.textContent).toContain('offline');
  });

  it('finds runs, a page at a time', async () => {
    const runs = Array.from({ length: 30 }, (_, i) => ({ id: `${i}`, toolName: i ? 'Exposure' : 'Rating stress', version: 1, environment: 'LIVE', status: i === 1 ? 'RUNNING' : 'SUCCEEDED', requestedBy: 'sam', requestedAt: '2026-01-31T10:00:00' }));
    TestBed.configureTestingModule({ providers: [provideHttpClient()] });
    provideApi({ runs: () => Promise.resolve(runs) });
    const { fixture, root } = await show(Runs, false);
    const count = () => root.querySelectorAll('tbody a').length;
    expect(count()).toBe(25);
    root.querySelector<HTMLButtonElement>('.mat-mdc-paginator-navigation-next')?.click();
    await fixture.whenStable();
    expect(count()).toBe(5);
    const find = root.querySelector('input') as HTMLInputElement;
    const enter = async (text: string) => { find.value = text; find.dispatchEvent(new Event('input')); await fixture.whenStable(); };
    await enter('stress SAM');
    expect(count()).toBe(1);
    await enter('nothing like it');
    expect(root.textContent).toContain('Nothing matches.');
  });

  it('lists data sources', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient()] });
    provideApi({ dataSources: () => Promise.resolve([{ name: 'sales', type: 'SQLSERVER', description: 'Trades', sandbox: true, live: false, publishedAt: '2026-01-31T10:00:00' }]) });
    const { root } = await show(DataSources, true);
    expect([...root.querySelectorAll('tbody td')].slice(0, 4).map((c) => c.textContent?.trim())).toEqual(['sales', 'SQL Server', 'Trades', 'Test']);
  });

  it('shows navigation for the role and any sign-in problem', async () => {
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideHttpClient()] });
    const session = TestBed.inject(Session);
    session.seesResults.set(true);
    const links = async (admin: boolean, writer: boolean) => {
      session.editsContent.set(writer);
      return [...(await show(App, admin)).root.querySelectorAll('nav a')].map((a) => a.textContent?.trim());
    };
    expect(await links(true, true)).toEqual(['Tools', 'Runs', 'Help', 'Shared lists', 'Data sources', 'Activity', 'Write content', 'Import/export']);
    expect(await links(true, false)).toEqual(['Tools', 'Runs', 'Help', 'Shared lists', 'Data sources', 'Activity', 'Import/export']);
    expect(await links(false, true)).toEqual(['Tools', 'Runs', 'Help', 'Write content', 'Import/export']);
    expect(await links(false, false)).toEqual(['Tools', 'Runs', 'Help']);
    const { fixture, root } = await show(App, false);
    session.development.set(true);
    const use = vi.spyOn(session, 'useDevelopmentRoles').mockReturnValue(undefined);
    await fixture.whenStable();
    expect(root.querySelector('summary')?.textContent).toBe('Admin');
    const boxes = root.querySelectorAll<HTMLInputElement>('.roles input');
    [boxes[0], boxes[2], boxes[3]].forEach((box) => box?.click());
    await fixture.whenStable();
    button(root, 'Use these roles').click();
    expect(use).toHaveBeenCalledWith(['ContentAdmin', 'ToolUser']);
    session.development.set(false);
    TestBed.inject(Session).problem.set('No access');
    expect((await show(App, false)).root.textContent).toContain('No access');
  });
});

describe('Api', () => {
  it('uses the expected addresses', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const api = TestBed.inject(Api);
    const http = TestBed.inject(HttpTestingController);
    const definition: Definition = { schemaVersion: 1, inputs: [], steps: [] };
    const edition: Edition = { kind: 'GUIDE', version: 1, revision: 1, draft: true, published: false, problems: [], content: { title: '', description: '', keywords: '', body: '', url: '' } };
    const calls: [Promise<unknown>, string, string][] = [
      [api.tools(), 'GET', '/api/tools?kind=TOOL'], [api.runForm('r'), 'GET', '/api/runs/r/form'],
      [api.choices('A+B', 'LIVE'), 'GET', '/api/lists/choices?name=A%2BB&environment=LIVE'],
      [api.summary('r', 's', ['x'], ['SUM:y']), 'GET', '/api/runs/r/steps/s/summary?by=x&measure=SUM%3Ay'], [api.tool('t'), 'GET', '/api/tools/t'], [api.form('t'), 'GET', '/api/tools/t/form'],
      [api.createTool('n', ''), 'POST', '/api/tools'], [api.versions('t'), 'GET', '/api/tools/t/versions'],
      [api.version('t', 2), 'GET', '/api/tools/t/versions/2'], [api.newDraft('t', 1), 'POST', '/api/tools/t/versions'],
      [api.saveDraft('t', { version: 2, stage: 'DRAFT', revision: 1, definition }, definition), 'PUT', '/api/tools/t/versions/2'],
      [api.promote('t', 2, 'LIVE'), 'POST', '/api/tools/t/versions/2/promotion'], [api.dataSources(), 'GET', '/api/data-sources'],
      [api.startRun('t', null, {}), 'POST', '/api/runs'], [api.runs(), 'GET', '/api/runs'], [api.run('r'), 'GET', '/api/runs/r'],
      [api.ranQuery('r', 's'), 'GET', '/api/runs/r/steps/s/query'], [api.previewQuery(definition, 's', {}, null), 'POST', '/api/runs/query-preview'],
      [api.cancelRun('r'), 'POST', '/api/runs/r/cancellation'],
      [api.waitingRuns(), 'GET', '/api/runs/waiting'], [api.markSeen(), 'POST', '/api/runs/seen'], [api.markSeen('r'), 'POST', '/api/runs/r/seen'],
      [api.search('a+b &c'), 'GET', '/api/search?q=a%2Bb%20%26c'], [api.contents(), 'GET', '/api/content'], [api.content('c'), 'GET', '/api/content/c'],
      [api.tours(), 'GET', '/api/tours'], [api.tourProgress('c', 1, true), 'PUT', '/api/tours/c/progress'], [api.createContent('GUIDE', 'x'), 'POST', '/api/content'], [api.edition('c'), 'GET', '/api/content/c/draft'],
      [api.saveContent('c', edition, edition.content), 'PUT', '/api/content/c/draft'],
      [api.publishContent('c', edition), 'POST', '/api/content/c/publication'], [api.unpublishContent('c'), 'DELETE', '/api/content/c/publication'],
      [api.changes('r', 's', 'q', ['a b'], ['x'], true), 'GET', '/api/runs/r/steps/s/changes?since=q&unchanged=true&by=a%20b&measure=x'],
      [api.rows('r', 's', { offset: 5, limit: 10, sort: 'x', descending: true, search: 'q', filters: [{ column: 'a:b', values: ['1', null] }] }), 'GET',
        '/api/runs/r/steps/s/rows?sort=x&descending=true&search=q&filter=%7B%22column%22%3A%22a%3Ab%22%2C%22values%22%3A%5B%221%22%2Cnull%5D%7D&offset=5&limit=10'],
    ];
    for (const [promise, method, url] of calls) {
      const sent = http.expectOne((r) => r.urlWithParams === url && r.method === method);
      expect(sent.request.method).toBe(method);
      sent.flush({});
      await promise;
    }
    http.verify();
  });
});

describe('DefinitionEditor', () => {
  it('edits a copy and cleans up references to removed steps', async () => {
    provideApi({ dataSources: () => Promise.resolve([]), tools: () => Promise.resolve([]) });
    const step = { name: null, type: 'SCRIPT' as const, connection: null, code: 'x', format: null };
    const original: Definition = { schemaVersion: 1, inputs: [], steps: [{ ...step, id: 'a', dependsOn: [] }, { ...step, id: 'b', dependsOn: ['a'] }] };
    const fixture = TestBed.createComponent(DefinitionEditor, { bindings: [inputBinding('definition', () => original)] });
    const saved: Definition[] = [];
    fixture.componentInstance.saved.subscribe((d) => saved.push(d));
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    button(root, 'Remove this step').click();
    await fixture.whenStable();
    fixture.componentInstance.save();
    expect(saved[0]?.steps).toEqual([{ ...step, id: 'b', dependsOn: [] }]);
    expect(original.steps.length).toBe(2);
  });
});

describe('sign-in', () => {
  it('identifies the user to our server only', async () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(withInterceptors([signInInterceptor])), provideHttpClientTesting()] });
    const http = TestBed.inject(HttpTestingController);
    sessionStorage.setItem('dev-role', 'ToolUser,ContentAdmin,Nobody');
    const session = TestBed.inject(Session);
    const started = session.start();
    http.expectOne('/api/config').flush({ development: true, tenantId: '', clientId: '' });
    await vi.waitFor(() => {
      const me = http.expectOne('/api/me');
      expect(me.request.headers.get('X-Dev-Role')).toBe('ToolUser,ContentAdmin');
      me.flush({ name: 'sam', seesResults: true, editsTools: false, editsContent: true, runs: true });
    });
    await started;
    expect([session.seesResults(), session.editsTools(), session.editsContent(), session.runs()]).toEqual([true, false, true, true]);
    sessionStorage.removeItem('dev-role');
    expect(session.developmentRoles()).toEqual(['Admin']);
  });

  it('explains errors', () => {
    expect(errorText(new HttpErrorResponse({ status: 409, error: { detail: 'Only drafts can be changed' } }))).toBe('Only drafts can be changed');
    expect(errorText(new HttpErrorResponse({ status: 500, error: null }))).toContain('Something went wrong');
  });
});
