// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { provideHttpClient } from '@angular/common/http';
import { inputBinding, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router, withComponentInputBinding } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { App } from './app';
import { Api } from './core/api';
import { Run, RunDetail, ToolForm } from './core/models';
import { Notices } from './core/notices';
import { Session } from './core/session';
import { DesignState } from './designer/design-state';
import { LimitsEditor } from './designer/limits-editor';
import { RetentionEditor } from './designer/retention-editor';
import { RunPage } from './pages/run';
import { routes } from './routes';
import { CopyLink } from './shared/copy-link';
import { ToolState } from './tool-ui/tool-state';
import { ToolView } from './tool-ui/tool-view';

const run = (id: string, extra: Partial<Run> = {}): Run => ({
  id, toolId: 't', toolName: `Stress ${id}`, version: 1, environment: 'LIVE', status: 'SUCCEEDED', inputs: '{}', requestedBy: 'sam', requestedAt: '2026-01-31T10:00:00', startedAt: null, finishedAt: null, ...extra,
});
const detail = (extra: Partial<RunDetail> = {}, about: Partial<Run> = {}): RunDetail => ({ run: run('r', about), steps: [], documents: [], canCancel: false, mine: true, canBePrivate: true, ...extra });

function provide(api: object, rights: ('seesResults' | 'runs' | 'editsContent')[]): void {
  TestBed.configureTestingModule({ providers: [DesignState, provideRouter(routes, withComponentInputBinding()), provideHttpClient(), { provide: Api, useValue: { waitingRuns: () => Promise.resolve([]), tours: () => Promise.resolve([]), markSeen: () => Promise.resolve(), notes: () => Promise.resolve([]), ...api } }] });
  const session = TestBed.inject(Session);
  rights.forEach((r) => session[r].set(true));
}

function find<T extends HTMLElement>(root: HTMLElement, selector: string, text: string): T | undefined {
  return [...root.querySelectorAll<T>(selector)].find((e) => e.textContent?.trim() === text);
}

beforeEach(() => vi.stubGlobal('ResizeObserver', class { observe = vi.fn(); disconnect = vi.fn(); unobserve = vi.fn(); }));
afterEach(() => vi.unstubAllGlobals());

describe('someone who only reads help', () => {
  it('sees no tools or runs, and asks for none', async () => {
    const waitingRuns = vi.fn();
    provide({ waitingRuns }, ['editsContent']);
    const fixture = TestBed.createComponent(App);
    await fixture.whenStable();
    const links = [...(fixture.nativeElement as HTMLElement).querySelectorAll('nav a')].map((a) => a.textContent);
    expect(links).toEqual(['Help', 'Write content', 'Import/export']);
    await TestBed.inject(Notices).refresh();
    expect(waitingRuns).not.toHaveBeenCalled();
    const harness = await RouterTestingHarness.create();
    for (const path of ['/tools', '/tools/t', '/runs', '/runs/r', '/runs/r/compare']) {
      await harness.navigateByUrl(path);
      expect(TestBed.inject(Router).url).toBe('/');
    }
    expect(harness.routeNativeElement?.querySelector('input')?.placeholder).toBe('Search guides, articles, tours and sites');
  });
});

describe('the list of runs', () => {
  it('starts with a person\'s own, and shows everyone\'s when asked', async () => {
    const runs = vi.fn((_: string | undefined, mine: boolean) => Promise.resolve(mine ? [run('a', { privateRun: true })] : [run('a', { privateRun: true }), run('b', { requestedBy: 'kim' })]));
    provide({ runs }, ['seesResults', 'runs']);
    const harness = await RouterTestingHarness.create('/runs');
    await harness.fixture.whenStable();
    const root = harness.routeNativeElement as HTMLElement;
    const rows = () => [...root.querySelectorAll('tbody tr')].map((r) => r.textContent?.replace(/\s+/g, ' '));
    expect(rows()).toHaveLength(1);
    expect(rows()[0]).toContain('Private');
    find<HTMLButtonElement>(root, 'mat-button-toggle button', 'Everyone’s runs')?.click();
    await vi.waitFor(() => expect(rows()).toHaveLength(2));
    expect(TestBed.inject(Router).url).toBe('/runs?of=everyone');
    expect(runs).toHaveBeenLastCalledWith(undefined, false);
  });

  it('shows everyone\'s to those who cannot run anything', async () => {
    const runs = vi.fn().mockResolvedValue([run('b')]);
    provide({ runs }, ['seesResults']);
    const harness = await RouterTestingHarness.create('/runs');
    await harness.fixture.whenStable();
    expect(runs).toHaveBeenCalledWith(undefined, false);
    expect(harness.routeNativeElement?.querySelector('mat-button-toggle')).toBeNull();
  });
});

describe('private runs', () => {
  it('can be hidden and shown again by their owner', async () => {
    let now = detail();
    const setPrivate = vi.fn((_: string, wanted: boolean) => { now = detail({}, { privateRun: wanted }); return Promise.resolve(); });
    provide({ run: () => Promise.resolve(now), setPrivate }, ['seesResults', 'runs']);
    const fixture = TestBed.createComponent(RunPage, { bindings: [inputBinding('id', () => 'r')] });
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    find(root, 'button', 'Make private')?.click();
    await fixture.whenStable();
    expect(setPrivate).toHaveBeenCalledWith('r', true);
    expect(find(root, 'app-status', 'Private')).toBeTruthy();
    expect(root.textContent).toContain('A private run cannot be signed off');
    setPrivate.mockRejectedValueOnce(new Error('offline'));
    find(root, 'button', 'Show to others')?.click();
    await fixture.whenStable();
    expect(root.textContent).toContain('offline');
    setPrivate.mockImplementationOnce(() => { now = detail({ canBePrivate: false }); return Promise.resolve(); });
    find(root, 'button', 'Show to others')?.click();
    await fixture.whenStable();
    expect(setPrivate).toHaveBeenLastCalledWith('r', false);
    expect(find(root, 'button', 'Make private')).toBeUndefined();
  });

  const FORM: ToolForm = { tool: { id: 't', name: 'Stress', description: '', liveVersion: 1, kind: 'TOOL' }, version: 1, environment: 'LIVE', steps: [], documents: [], values: null, page: null, inputs: [] };

  async function open(now: () => RunDetail, form = FORM) {
    const api = { scenarios: () => Promise.resolve([]), startRun: vi.fn().mockResolvedValue({ id: 'r' }), setPrivate: vi.fn().mockResolvedValue(undefined), run: () => Promise.resolve(now()) };
    provide(api, ['seesResults', 'runs']);
    const fixture = TestBed.createComponent(ToolView, { bindings: [inputBinding('form', () => form), inputBinding('scenarios', () => true)] });
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;
    return { api, fixture, root, state: fixture.debugElement.injector.get(ToolState), box: () => root.querySelector<HTMLInputElement>('[data-tour-id=private-runs]') };
  }

  it('are chosen beside the scenario, for the run on show and the next ones', async () => {
    let now = detail({}, { privateRun: true });
    const { api, fixture, root, state, box } = await open(() => now);
    box()?.click();
    await state.start();
    expect(api.startRun).toHaveBeenCalledWith('t', null, {}, false, null, true);
    expect(api.setPrivate).not.toHaveBeenCalled();
    now = detail();
    box()?.click();
    await vi.waitFor(() => expect(api.setPrivate).toHaveBeenCalledWith('r', false));
    await vi.waitFor(() => expect(state.run()?.run.privateRun).toBeFalsy());
    api.setPrivate.mockRejectedValueOnce(new Error('offline'));
    await state.setPrivate(true);
    await fixture.whenStable();
    expect(box()?.checked).toBe(false);
    expect(root.textContent).toContain('offline');
  });

  it('leave a run that was signed off as it is', async () => {
    const { api, fixture, root, state } = await open(() => detail({ canBePrivate: false }, { decision: 'SIGNED_OFF' }));
    await state.follow('r');
    await state.setPrivate(true);
    await fixture.whenStable();
    expect(api.setPrivate).not.toHaveBeenCalled();
    expect(root.textContent).toContain('From your next run on');
  });

  it('are not offered if the tool does not allow them', async () => {
    const { root, box } = await open(() => detail(), { ...FORM, privateRuns: false, lockedResults: true });
    expect(root.textContent).not.toContain('Reuse recent results');
    expect(box()).toBeNull();
    expect(root.textContent).toContain('Others can see every run of this tool.');
  });

  it('are allowed or not in the workbench', async () => {
    provide({}, ['seesResults', 'runs']);
    const design = TestBed.inject(DesignState);
    design.open({ schemaVersion: 1, inputs: [], steps: [] });
    const fixture = TestBed.createComponent(LimitsEditor);
    await fixture.whenStable();
    const box = (fixture.nativeElement as HTMLElement).querySelector<HTMLInputElement>('input[type=checkbox]');
    expect(box?.checked).toBe(true);
    box?.click();
    expect(design.definition()?.privateRuns).toBe(false);
    box?.click();
    expect(design.definition()?.privateRuns).toBeNull();
  });
});

describe('how long results are kept', () => {
  const shown = async (d: RunDetail): Promise<string> => {
    provide({ run: () => Promise.resolve(d) }, ['seesResults']);
    const fixture = TestBed.createComponent(RunPage, { bindings: [inputBinding('id', () => 'r')] });
    await fixture.whenStable();
    return (fixture.nativeElement as HTMLElement).textContent ?? '';
  };
  const steps = [{ stepId: 'a', status: 'SUCCEEDED', rowCount: 1, byteCount: 1, error: null }];

  it('is shown on a run, and if nobody can change them', async () => {
    const text = await shown(detail({}, { keepUntil: '2037-01-31T10:00:00', resultsLocked: true }));
    expect(text).toContain('Results are kept until Jan 31, 2037, and nobody can change or delete them before then.');
  });

  it('warns if results should be locked but are not', async () => {
    const text = await shown(detail({ lockMissing: true }, { keepUntil: '2037-01-31T10:00:00' }));
    expect(text).toContain('Results are kept until Jan 31, 2037.');
    expect(text).toContain('not set up for that');
  });

  it('leaves the run when they are deleted', async () => {
    const text = await shown(detail({ steps }, { resultsDeletedAt: '2027-01-31T10:00:00' }));
    expect(text).toContain('The results were deleted on Jan 31, 2027');
    expect(text).not.toContain('Result of a');
  });

  it('is chosen in the workbench', async () => {
    provide({}, ['seesResults', 'runs']);
    const design = TestBed.inject(DesignState);
    design.open({ schemaVersion: 1, inputs: [], steps: [] });
    const fixture = TestBed.createComponent(RetentionEditor);
    const root = fixture.nativeElement as HTMLElement;
    const set = (selector: string, value: string, event: string) => {
      const field = root.querySelector<HTMLInputElement | HTMLSelectElement>(selector);
      if (field) {
        field.value = value;
      }
      field?.dispatchEvent(new Event(event));
    };
    const choose = async (value: string) => {
      set('select', value, 'change');
      await fixture.whenStable();
    };
    await fixture.whenStable();
    expect(root.querySelector('select')?.selectedOptions[0]?.textContent).toBe('Choose…');
    await choose('3653');
    expect(design.definition()?.retention).toEqual({ days: 3653, locked: false });
    await choose('other');
    set('input[type=number]', '400', 'input');
    root.querySelector<HTMLInputElement>('input[type=checkbox]')?.click();
    await fixture.whenStable();
    expect(design.definition()?.retention).toEqual({ days: 400, locked: true });
    await choose('30');
    expect(root.querySelector('input[type=number]')).toBeNull();
  });
});

describe('a link to share', () => {
  it('holds the whole address, and says when it is copied', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    vi.stubGlobal('navigator', { clipboard: { writeText } });
    const path = signal('/runs/r');
    const fixture = TestBed.createComponent(CopyLink, { bindings: [inputBinding('path', path)] });
    await fixture.whenStable();
    const button = (fixture.nativeElement as HTMLElement).querySelector('button');
    button?.click();
    await fixture.whenStable();
    expect(writeText).toHaveBeenCalledWith(`${location.origin}/runs/r`);
    expect(button?.textContent).toContain('Link copied');
    path.set('/runs/s');
    await fixture.whenStable();
    expect(button?.textContent).toContain('Copy link');
    writeText.mockRejectedValue(new Error('not allowed'));
    button?.click();
    await fixture.whenStable();
    expect(button?.textContent).toContain('Copy the address');
  });
});
