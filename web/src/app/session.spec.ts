// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { HttpClient, HttpErrorResponse, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { inputBinding } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App } from './app';
import { Api } from './core/api';
import { RunDetail } from './core/models';
import { Notices } from './core/notices';
import { nextLook } from './core/pace';
import { Session } from './core/session';
import { signInInterceptor } from './core/sign-in.interceptor';
import { RunPage } from './pages/run';
import { ToolState } from './tool-ui/tool-state';

const ACCOUNT = { homeAccountId: 'sam', username: 'sam@example.com' };
const client = vi.hoisted(() => ({
  handleRedirectPromise: vi.fn(), getAllAccounts: vi.fn(), setActiveAccount: vi.fn(), getActiveAccount: vi.fn(), loginRedirect: vi.fn(), acquireTokenSilent: vi.fn(), acquireTokenPopup: vi.fn(),
}));
vi.mock('@azure/msal-browser', () => ({ createStandardPublicClientApplication: () => Promise.resolve(client) }));

const config = { development: false, tenantId: 'tenant', clientId: 'app' };
const expired = (): Error => Object.assign(new Error('expired'), { name: 'InteractionRequiredAuthError' });

describe('a sign-in with Entra ID', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    client.handleRedirectPromise.mockResolvedValue({ account: ACCOUNT });
    client.getActiveAccount.mockReturnValue(ACCOUNT);
    client.acquireTokenSilent.mockResolvedValue({ accessToken: 'first' });
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideHttpClient(withInterceptors([signInInterceptor])), provideHttpClientTesting()] });
  });

  async function start(me: (http: HttpTestingController) => void) {
    const http = TestBed.inject(HttpTestingController);
    const session = TestBed.inject(Session);
    const started = session.start();
    http.expectOne('/api/config').flush(config);
    await vi.waitFor(() => me(http));
    await started;
    return { http, session };
  }

  const signedIn = () => start((http) => http.expectOne('/api/me').flush({ name: 'sam', seesResults: false, editsTools: false, editsContent: false, runs: false }));

  it('lets requests wait until the person has signed in again', async () => {
    const { http, session } = await signedIn();
    const fixture = TestBed.createComponent(App);
    const root = fixture.nativeElement as HTMLElement;
    client.acquireTokenSilent.mockRejectedValue(expired());
    const saved = vi.fn();
    TestBed.inject(HttpClient).put('/api/a', 'work').subscribe(saved);
    TestBed.inject(HttpClient).get('/api/b').subscribe(saved);
    await vi.waitFor(() => expect(session.expired()).toBe(true));
    // The page is never at rest while requests wait, so this looks for what should appear.
    const shows = (text: string) => vi.waitFor(() => expect(root.textContent).toContain(text));
    await shows('Nothing on this page is lost');
    const click = () => [...root.querySelectorAll('button')].find((b) => b.textContent?.trim() === 'Sign in again')?.click();

    client.acquireTokenPopup.mockRejectedValueOnce(new Error('popup_window_error'));
    click();
    await shows('Allow this page to open a window');
    client.acquireTokenPopup.mockResolvedValueOnce({ account: { homeAccountId: 'ann', username: 'ann@example.com' } });
    click();
    await shows('This page was opened by sam@example.com');
    http.expectNone('/api/a');

    client.acquireTokenPopup.mockResolvedValueOnce({ account: ACCOUNT });
    client.acquireTokenSilent.mockResolvedValue({ accessToken: 'second' });
    click();
    await vi.waitFor(() => {
      const request = http.expectOne('/api/a');
      expect(request.request.headers.get('Authorization')).toBe('Bearer second');
      request.flush('ok');
    });
    http.expectOne('/api/b').flush('ok');
    expect(saved).toHaveBeenCalledTimes(2);
    await vi.waitFor(() => expect(root.textContent).not.toContain('Nothing on this page is lost'));
  });

  it('renews a sign-in once if the server does not accept it', async () => {
    const { http } = await signedIn();
    const failed = vi.fn();
    TestBed.inject(HttpClient).get('/api/a').subscribe({ error: failed });
    await vi.waitFor(() => http.expectOne('/api/a').flush(null, { status: 401, statusText: 'x' }));
    await vi.waitFor(() => http.expectOne('/api/a').flush(null, { status: 401, statusText: 'x' }));
    expect(client.acquireTokenSilent).toHaveBeenLastCalledWith(expect.objectContaining({ forceRefresh: true }));
    expect(failed).toHaveBeenCalledOnce();
  });

  it('does not ask for a sign-in when only the network is away', async () => {
    const { session } = await signedIn();
    client.acquireTokenSilent.mockRejectedValue(Object.assign(new Error('offline'), { errorCode: 'no_network_connectivity' }));
    await expect(session.headers()).rejects.toMatchObject({ status: 0 });
    expect(session.expired()).toBe(false);
  });

  it('tells no access and no server apart', async () => {
    const refused = await start((http) => http.expectOne('/api/me').flush(null, { status: 403, statusText: 'x' }));
    expect(refused.session.problem()).toContain('nobody has given you access');
    expect(refused.session.canRetry()).toBe(false);
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({ providers: [provideRouter([]), provideHttpClient(withInterceptors([signInInterceptor])), provideHttpClientTesting()] });
    const away = await start((http) => http.expectOne('/api/me').flush(null, { status: 503, statusText: 'x' }));
    expect(away.session.problem()).toContain('not available');
    const retry = vi.spyOn(away.session, 'retry').mockReturnValue(undefined);
    const fixture = TestBed.createComponent(App);
    await fixture.whenStable();
    (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('main button')?.click();
    expect(retry).toHaveBeenCalledOnce();
    client.handleRedirectPromise.mockRejectedValue(new Error('denied'));
    const session = TestBed.inject(Session);
    const started = session.start();
    TestBed.inject(HttpTestingController).expectOne('/api/config').flush(config);
    await started;
    expect(session.problem()).toBe('You could not be signed in.');
  });
});

describe('keeping up with a run', () => {
  const at = (status: string, id = 'r'): RunDetail => ({ run: { id, toolId: 't', toolName: 'Stress', version: 1, environment: 'LIVE', status, inputs: '{}', requestedBy: 'sam', requestedAt: '2026-01-31T10:00:00', startedAt: null, finishedAt: null },
    steps: [{ stepId: 'a', status: 'PENDING', rowCount: null, byteCount: null, error: null, waiting: true }], documents: [], canCancel: false });
  const fault = (status: number) => new HttpErrorResponse({ status });
  const notices = { seen: vi.fn(), start: vi.fn().mockResolvedValue(undefined), watching: new Set<string>() };

  beforeEach(() => { vi.useFakeTimers(); notices.watching.clear(); });
  afterEach(() => vi.useRealTimers());

  function provide(api: object): void {
    TestBed.configureTestingModule({ providers: [provideRouter([]), ToolState, { provide: Api, useValue: api }, { provide: Notices, useValue: notices }] });
  }

  function tool(run: ReturnType<typeof vi.fn>, startRun = vi.fn().mockResolvedValue({ id: 'r' })): ToolState {
    provide({ run, startRun });
    const state = TestBed.inject(ToolState);
    state.open({ toolId: 't', version: null, environment: 'LIVE', inputs: [] });
    return state;
  }

  it('asks less often as time passes, and after faults', () => {
    expect([nextLook(Date.now(), 0), nextLook(Date.now() - 60_000, 0), nextLook(Date.now() - 3_600_000, 0)]).toEqual([2_000, 6_000, 15_000]);
    expect([1, 2, 3, 4, 99].map((n) => nextLook(0, n))).toEqual([4_000, 8_000, 16_000, 30_000, 30_000]);
  });

  it('goes on after faults, without letting anyone start a second run', async () => {
    const run = vi.fn().mockRejectedValueOnce(fault(0)).mockResolvedValueOnce(at('RUNNING')).mockRejectedValueOnce(fault(503)).mockResolvedValue(at('SUCCEEDED'));
    const state = tool(run);
    await state.start();
    expect([state.running(), state.trouble() !== '', state.error()]).toEqual([true, true, '']);
    await vi.advanceTimersByTimeAsync(4_000);
    expect([state.running(), state.trouble()]).toEqual([true, '']);
    await vi.advanceTimersByTimeAsync(2_000);
    expect([state.run()?.run.status, state.trouble() !== '']).toEqual(['RUNNING', true]);
    await vi.advanceTimersByTimeAsync(4_000);
    expect([state.running(), state.trouble(), run.mock.calls.length]).toEqual([false, '', 4]);
  });

  it('gives up on a run that is gone', async () => {
    const run = vi.fn().mockResolvedValueOnce(at('RUNNING')).mockRejectedValue(fault(404));
    const state = tool(run);
    await state.start();
    await vi.advanceTimersByTimeAsync(60_000);
    expect([state.running(), state.run(), state.error() !== '', run.mock.calls.length]).toEqual([false, undefined, true, 2]);
  });

  it('leaves the message to others when the page closes while a run starts', async () => {
    let answer: (run: { id: string }) => void = () => undefined;
    const run = vi.fn();
    const state = tool(run, vi.fn().mockReturnValue(new Promise((resolve) => { answer = resolve; })));
    const started = state.start();
    TestBed.resetTestingModule();
    answer({ id: 'r' });
    await started;
    await vi.advanceTimersByTimeAsync(60_000);
    expect(run).not.toHaveBeenCalled();
    expect(notices.watching.size).toBe(0);
    expect(notices.start).toHaveBeenCalled();
  });

  it('keeps a run on screen while the server is away', async () => {
    const run = vi.fn().mockResolvedValueOnce(at('RUNNING')).mockRejectedValueOnce(fault(502)).mockResolvedValue(at('CANCELLED'));
    provide({ run, runNotes: () => Promise.resolve([]), notes: () => Promise.resolve([]) });
    const fixture = TestBed.createComponent(RunPage, { bindings: [inputBinding('id', () => 'r')] });
    const text = () => (fixture.nativeElement as HTMLElement).textContent ?? '';
    await vi.advanceTimersByTimeAsync(100);
    expect(text()).toContain('its data source is busy');
    await vi.advanceTimersByTimeAsync(2_100);
    expect(text()).toContain('Stress');
    expect(text()).toContain('This page keeps trying');
    await vi.advanceTimersByTimeAsync(4_100);
    expect(text()).toContain('Cancelled');
    expect(text()).not.toContain('This page keeps trying');
    await vi.advanceTimersByTimeAsync(60_000);
    expect(run).toHaveBeenCalledTimes(3);
  });
});
