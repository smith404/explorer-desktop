// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { Component, inputBinding, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { Api } from './core/api';
import { Content, Edition, InputSpec, ResultPage, TourSummary } from './core/models';
import { Session } from './core/session';
import { ContentEditor } from './pages/content-editor';
import { Home } from './pages/home';
import { RunPage } from './pages/run';
import { ToolPage } from './pages/tool';
import { Images } from './shared/images';
import { ResultGrid } from './shared/result-grid';
import { ChoicePicker } from './tool-ui/choice-picker';
import { DatePicker } from './tool-ui/date-picker';
import { TableInput } from './tool-ui/table-input';
import { Tours } from './tours/tours';

@Component({ template: '' })
class Blank {}

function provide(api: object): void {
  TestBed.configureTestingModule({ providers: [provideHttpClient(), provideRouter([{ path: '**', component: Blank }]), { provide: Api, useValue: api }] });
  TestBed.inject(Session).seesResults.set(true);
  TestBed.inject(Session).runs.set(true);
}

function press(root: ParentNode, text: string): void {
  const button = [...root.querySelectorAll('button')].find((b) => b.textContent?.trim().startsWith(text));
  expect(button, text).toBeTruthy();
  button?.focus();
  button?.click();
}

afterEach(() => {
  vi.restoreAllMocks();
  document.body.replaceChildren();
});

describe('searching', () => {
  it('leaves alone what is being typed while the address catches up', async () => {
    provide({ waitingRuns: () => Promise.resolve([]), search: () => Promise.resolve([]) });
    const q = signal<string | undefined>(undefined);
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const fixture = TestBed.createComponent(Home, { bindings: [inputBinding('q', q)] });
    await fixture.whenStable();
    const box = (fixture.nativeElement as HTMLElement).querySelector('input') as HTMLInputElement;
    const type = (text: string) => {
      box.value = text;
      box.dispatchEvent(new Event('input'));
    };
    type('risk ');
    await vi.waitFor(() => expect(navigate).toHaveBeenCalledWith([], { queryParams: { q: 'risk' }, replaceUrl: false }));
    type('risk r');
    q.set('risk');
    await fixture.whenStable();
    expect(box.value).toBe('risk r');
    // Back, or a link to another search, still fills in the box.
    q.set('loss');
    await fixture.whenStable();
    expect(box.value).toBe('loss');
  });
});

describe('a run that is started from a shared link', () => {
  it('does not load the page again, but another link does', async () => {
    const run = (id: string) => ({ id, toolId: 't', toolName: 'Exposure', version: 1, environment: 'LIVE', status: 'SUCCEEDED', inputs: '{}', requestedBy: 'kim', requestedAt: '2026-01-31T10:00:00', startedAt: null, finishedAt: null });
    const runForm = vi.fn().mockResolvedValue({ tool: { id: 't', kind: 'TOOL', name: 'Exposure', description: '', liveVersion: 1 }, version: 1, environment: 'LIVE', inputs: [], steps: [], documents: [], page: null, values: {} });
    provide({ runForm, run: (id: string) => Promise.resolve({ run: run(id), steps: [], documents: [], canCancel: false }), startRun: () => Promise.resolve({ id: 'mine' }), scenarios: () => Promise.resolve([]) });
    const address = signal<string | undefined>('theirs');
    vi.spyOn(TestBed.inject(Router), 'navigate').mockImplementation((_, extras) => { address.set(extras?.queryParams?.['run'] as string); return Promise.resolve(true); });
    const fixture = TestBed.createComponent(ToolPage, { bindings: [inputBinding('id', () => 't'), inputBinding('run', address)] });
    await fixture.whenStable();
    const view = (fixture.nativeElement as HTMLElement).querySelector('app-tool-view');
    press(fixture.nativeElement, 'Run');
    await vi.waitFor(() => expect(address()).toBe('mine'));
    await fixture.whenStable();
    expect(runForm.mock.calls).toEqual([['theirs']]);
    expect((fixture.nativeElement as HTMLElement).querySelector('app-tool-view')).toBe(view);
    address.set('theirs');
    await fixture.whenStable();
    expect(runForm.mock.calls).toEqual([['theirs'], ['theirs']]);
  });
});

describe('using the keyboard', () => {
  it('goes into a list and a calendar, and back to the field', async () => {
    provide({});
    const choices = TestBed.createComponent(ChoicePicker, { bindings: [inputBinding('items', () => [{ value: 'IT', label: 'Italy', group: null }]), inputBinding('value', () => []), inputBinding('label', () => 'Country')] });
    const dates = TestBed.createComponent(DatePicker, { bindings: [inputBinding('value', () => ['2026-01-31']), inputBinding('label', () => 'Day')] });
    for (const [fixture, inside] of [[choices, 'input[type=search]'], [dates, '.mat-calendar-body-active']] as const) {
      const root = fixture.nativeElement as HTMLElement;
      document.body.append(root);
      await fixture.whenStable();
      const field = root.querySelector('button') as HTMLButtonElement;
      field.focus();
      field.click();
      await vi.waitFor(() => expect(document.activeElement?.matches(inside), inside).toBe(true));
      document.activeElement?.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
      await vi.waitFor(() => expect(document.activeElement).toBe(field));
    }
  });

  it('stays on the heading of a table that is sorted', async () => {
    const page: ResultPage = { columns: [{ name: 'total', type: 'LONG' }], rows: [[1]], total: 1 };
    const waiting: (() => void)[] = [];
    provide({ rows: () => new Promise<ResultPage>((done) => waiting.push(() => done(page))) });
    const run = signal('r');
    const fixture = TestBed.createComponent(ResultGrid, { bindings: [inputBinding('runId', run), inputBinding('stepId', () => 's')] });
    const root = fixture.nativeElement as HTMLElement;
    document.body.append(root);
    await vi.waitFor(() => expect(waiting.length).toBe(1));
    waiting.shift()?.();
    await fixture.whenStable();
    press(root, 'total');
    await vi.waitFor(() => expect(waiting.length).toBe(1));
    fixture.detectChanges();
    expect(document.activeElement?.textContent).toContain('total');
    // The rows of one run must never be shown as those of another.
    run.set('other');
    fixture.detectChanges();
    expect(root.querySelector('table')).toBeNull();
  });
});

describe('small faults', () => {
  it('asks again for a picture that could not be loaded', async () => {
    const image = vi.fn().mockRejectedValueOnce(new Error('away')).mockResolvedValue(new Blob(['x'], { type: 'image/png' }));
    provide({ image });
    const images = TestBed.inject(Images);
    expect(await images.load('a')).toBe('');
    expect(await images.load('a')).toContain('data:image/png');
    await images.load('a');
    expect(image).toHaveBeenCalledTimes(2);
  });

  it('does not show the error of one run on the next', async () => {
    const detail = (id: string) => ({ run: { id, toolId: 't', toolName: 'Exposure', version: 1, environment: 'LIVE', status: 'RUNNING', inputs: '{}', requestedBy: 'kim', requestedAt: '2026-01-31T10:00:00' }, steps: [], documents: [], canCancel: true });
    provide({ run: (id: string) => Promise.resolve(detail(id)), cancelRun: () => Promise.reject(new Error('It has ended')), notes: () => Promise.resolve([]) });
    const id = signal('a');
    const fixture = TestBed.createComponent(RunPage, { bindings: [inputBinding('id', id)] });
    const root = fixture.nativeElement as HTMLElement;
    await fixture.whenStable();
    press(root, 'Cancel');
    await fixture.whenStable();
    expect(root.textContent).toContain('It has ended');
    id.set('b');
    await fixture.whenStable();
    expect(root.textContent).not.toContain('It has ended');
  });

  it('brings back what each row held if one setting for all was only tried', async () => {
    provide({});
    const rows = signal([{ key: 'IT', n: -3 }, { key: 'ES', n: -1 }]);
    const column = { name: 'n', label: 'Notches', type: 'INTEGER', min: null, max: null, defaultValue: null };
    const fixture = TestBed.createComponent(TableInput, { bindings: [inputBinding('spec', () => ({ name: 't', columns: [column] }) as unknown as InputSpec), inputBinding('rows', rows)] });
    fixture.componentInstance.changed.subscribe((changed) => rows.set(changed as never));
    await fixture.whenStable();
    press(fixture.nativeElement, 'Same for all');
    await fixture.whenStable();
    expect(rows().map((r) => r.n)).toEqual([-3, -3]);
    rows.update((all) => [...all, { key: 'FR', n: 0 }]);
    await fixture.whenStable();
    press(fixture.nativeElement, 'One each');
    await fixture.whenStable();
    expect(rows().map((r) => r.n)).toEqual([-3, -1, -3]);
  });

  it('does not pull someone back to a tour that was still loading', async () => {
    const tour: TourSummary = { id: 'w', name: 'Welcome', page: '/', automatic: true, stop: null, finished: false };
    let arrive: (page: object) => void = () => undefined;
    provide({ tours: () => Promise.resolve([tour]), content: () => new Promise((done) => (arrive = done)), tourProgress: () => Promise.resolve() });
    const router = TestBed.inject(Router);
    await router.navigateByUrl('/');
    const tours = TestBed.inject(Tours);
    TestBed.tick();
    const loading = vi.spyOn(tours, 'start');
    await vi.waitFor(() => {
      TestBed.tick();
      expect(loading).toHaveBeenCalled();
    });
    await router.navigateByUrl('/runs');
    arrive({ content: { title: 'Welcome', tour: { stops: [{ page: '/', target: 'x', title: 'X', text: '' }] } } });
    await loading.mock.results[0]?.value;
    expect([router.url, tours.playing()]).toEqual(['/runs', undefined]);
  });
});

describe('two people who write the same page', () => {
  const content = (body: string): Content => ({ title: 'Help', description: '', keywords: '', body: '', url: body });
  async function editor() {
    const stored: Edition = { kind: 'LINK', version: 1, revision: 1, draft: true, published: false, content: content('https://first'), problems: [] };
    const saveContent = vi.fn((_: string, based: Edition, mine: Content) => {
      if (based.revision !== stored.revision || based.version !== stored.version) {
        return Promise.reject(new HttpErrorResponse({ status: 409 }));
      }
      Object.assign(stored, stored.draft ? { revision: stored.revision + 1 } : { version: stored.version + 1, revision: 1, draft: true }, { content: mine });
      return Promise.resolve({ ...stored });
    });
    provide({ edition: () => Promise.resolve({ ...stored }), saveContent, tours: () => Promise.resolve([]), publishContent: () => Promise.resolve() });
    const fixture = TestBed.createComponent(ContentEditor, { bindings: [inputBinding('id', () => 'p')] });
    const root = fixture.nativeElement as HTMLElement;
    await fixture.whenStable();
    const box = () => root.querySelector<HTMLInputElement>('input[type=url]');
    const write = async (text: string) => {
      const input = box();
      if (input) {
        input.value = text;
        input.dispatchEvent(new Event('input'));
      }
      await fixture.whenStable();
    };
    const click = async (text: string) => {
      press(root, text);
      await fixture.whenStable();
    };
    return { stored, root, box, write, click, notice: () => root.querySelector('app-save-conflict')?.textContent ?? '' };
  }

  it('lose nothing when one of them was first', async () => {
    vi.spyOn(globalThis, 'confirm').mockReturnValue(true);
    const { stored, box, write, click, notice } = await editor();
    await write('https://mine');
    Object.assign(stored, { revision: 2, content: content('https://theirs') });
    await click('Save draft');
    expect(notice()).toContain('Version 1 was changed by someone else');
    expect(box()?.value).toBe('https://mine');
    await click('Replace theirs with mine');
    expect([stored.content.url, notice(), box()?.value]).toEqual(['https://mine', '', 'https://mine']);

    await write('https://again');
    Object.assign(stored, { revision: 9, content: content('https://theirs') });
    await click('Publish');
    expect(stored.content.url).toBe('https://theirs');
    await click('Load theirs');
    expect([notice(), box()?.value]).toEqual(['', 'https://theirs']);
  });

  it('can go on after the other person has published', async () => {
    const { stored, write, click, notice } = await editor();
    await write('https://mine');
    Object.assign(stored, { revision: 2, draft: false, published: true });
    await click('Save draft');
    expect(notice()).toContain('Version 1 was published');
    await click('Save mine as a new version');
    expect([stored.version, stored.draft, stored.content.url, notice()]).toEqual([2, true, 'https://mine', '']);
  });
});
