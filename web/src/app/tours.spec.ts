// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { provideHttpClient } from '@angular/common/http';
import { Component, inputBinding } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { Editor } from '@tiptap/core';
import { App } from './app';
import { Api } from './core/api';
import { Content, Edition, Stop, TourSummary } from './core/models';
import { Session } from './core/session';
import { ContentPage } from './pages/content';
import { ContentEditor } from './pages/content-editor';
import { place } from './tours/place';
import { Tours } from './tours/tours';

@Component({ template: `<p data-tour-id="part">Part</p>` })
class Blank {}

const STOPS: Stop[] = [
  { page: '/', target: 'nav-tools', title: 'Tools', text: '<p>Open <strong>tools</strong> here</p>' }, { page: '/other', target: 'part', title: '', text: '<p>Second</p>' }, { page: '/other', target: 'gone', title: 'Last', text: '<p>Third</p>' },
];
const content = (stops: Stop[] = STOPS): Content => ({ title: 'Welcome', description: '', keywords: '', body: '', url: '', tour: { automatic: true, adminsOnly: false, stops } });
const summary: TourSummary = { id: 'w', name: 'Welcome', page: '/', automatic: true, stop: null, finished: false };

function button(root: HTMLElement, text: string): HTMLButtonElement {
  const found = [...root.querySelectorAll('button')].find((b) => b.textContent?.trim() === text);
  if (!found) {
    throw new Error(`No button "${text}" in ${root.textContent}`);
  }
  return found;
}

async function start(api: object) {
  const tourProgress = vi.fn().mockResolvedValue(undefined);
  TestBed.configureTestingModule({
    providers: [provideHttpClient(), provideRouter([{ path: 'content/:id/edit', component: Blank }, { path: '**', component: Blank }]),
      { provide: Api, useValue: { tourProgress, content: () => Promise.resolve({ kind: 'TOUR', content: content(), publishedAt: '2026-01-31T10:00:00' }), ...api } }],
  });
  TestBed.inject(Session).seesResults.set(true);
  await TestBed.inject(Router).navigateByUrl('/');
  const fixture = TestBed.createComponent(App);
  const root = fixture.nativeElement as HTMLElement;
  document.body.append(root);
  await fixture.whenStable();
  const click = async (text: string) => {
    button(root, text).click();
    await fixture.whenStable();
  };
  const card = () => root.querySelector<HTMLElement>('[role="dialog"]');
  return { fixture, root, click, card, tourProgress, tours: TestBed.inject(Tours), router: TestBed.inject(Router) };
}

describe('guided tours', () => {
  beforeEach(() => {
    vi.spyOn(HTMLElement.prototype, 'getBoundingClientRect').mockReturnValue(new DOMRect(100, 50, 80, 20));
  });
  afterEach(() => {
    vi.restoreAllMocks();
    document.body.replaceChildren();
  });

  it('starts by itself once, moves between pages and remembers the end', async () => {
    const { card, click, tourProgress, tours, router, root, fixture } = await start({ tours: () => Promise.resolve([summary]) });
    await vi.waitFor(() => expect(card()?.textContent).toContain('1 of 3'));
    expect(card()?.querySelector('strong')?.textContent).toBe('tools');
    expect(document.activeElement).toBe(card());
    await vi.waitFor(() => expect((root.querySelector('.spot') as HTMLElement).style.left).toBe('94px'));
    await click('Next');
    await vi.waitFor(() => expect(router.url).toBe('/other'));
    expect(card()?.textContent).toContain('Welcome');
    await click('Back');
    await vi.waitFor(() => expect(router.url).toBe('/'));
    await click('Next');
    await click('Next');
    await vi.waitFor(() => expect(root.querySelector('.shade')).toBeTruthy());
    await click('Finish');
    expect(card()).toBeNull();
    expect(tourProgress.mock.calls.map((c) => c.slice(1))).toEqual([[0, false], [1, false], [0, false], [1, false], [2, false], [2, true]]);
    await router.navigateByUrl('/');
    await fixture.whenStable();
    expect(tours.playing()).toBeUndefined();
    expect(button(root, 'Show me around').title).toBe('Welcome');
  });

  it('carries on where it was closed', async () => {
    const { card, click, tourProgress } = await start({ tours: () => Promise.resolve([{ ...summary, stop: 1 }]) });
    expect(card()).toBeNull();
    await click('Continue the tour');
    await vi.waitFor(() => expect(card()?.textContent).toContain('2 of 3'));
    card()?.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await vi.waitFor(() => expect(card()).toBeNull());
    expect(tourProgress.mock.calls).toEqual([['w', 1, false]]);
  });

  it('works without tours', async () => {
    const { root } = await start({ tours: () => Promise.reject(new Error('offline')) });
    expect(root.textContent).not.toContain('Show me around');
  });

  it('is made by picking parts of the pages', async () => {
    const edition: Edition = { kind: 'TOUR', version: 1, revision: 1, draft: true, published: false, problems: [], content: { ...content(), tour: null } };
    const saveContent = vi.fn((_: string, e: Edition, c: Content) => Promise.resolve({ ...e, content: c }));
    const { root, click, fixture, tours, router } = await start({ tours: () => Promise.resolve([]), edition: () => Promise.resolve(edition), saveContent });
    const open = async () => {
      const editor = TestBed.createComponent(ContentEditor, { bindings: [inputBinding('id', () => 'w')] });
      // The test bed takes earlier components off the page.
      document.body.append(root);
      await editor.whenStable();
      return { editor, page: editor.nativeElement as HTMLElement };
    };
    const first = await open();
    button(first.page, 'Add stops on the screen').click();
    await vi.waitFor(() => expect(tours.recording()).toBeTruthy());
    await vi.waitFor(() => expect(root.querySelector('.shield')).toBeTruthy());
    document.elementsFromPoint = () => [root.querySelector('.shield') as Element, root.querySelector('[data-tour-id="nav-runs"] span') ?? (root.querySelector('[data-tour-id="nav-runs"]') as Element)];
    const shield = root.querySelector('.shield') as HTMLElement;
    shield.dispatchEvent(new MouseEvent('pointermove'));
    await fixture.whenStable();
    expect(root.querySelector('.outline')).toBeTruthy();
    const say = async (text: string) => {
      // The text editor is only loaded when it is needed, and keeps itself on its element.
      const area = await vi.waitFor(() => {
        const found = root.querySelector<HTMLElement & { editor?: Editor }>('.ProseMirror');
        expect(found?.editor).toBeTruthy();
        return found;
      });
      area?.editor?.commands.insertContent(text);
      // The heading is typed before the page has been drawn again.
      const heading = root.querySelector('input[name="title"]') as HTMLInputElement;
      heading.value = `About ${text}`;
      heading.dispatchEvent(new Event('input'));
      await fixture.whenStable();
      await click('Add stop');
    };
    shield.dispatchEvent(new MouseEvent('pointerup'));
    await say('Your runs');
    await click('Use the page');
    expect(root.querySelector('.shield')).toBeNull();
    const list = root.querySelector('select') as HTMLSelectElement;
    list.dispatchEvent(new Event('focus'));
    await fixture.whenStable();
    expect([...list.options].map((o) => o.value)).toContain('part');
    list.value = 'part';
    list.dispatchEvent(new Event('change'));
    await say('A part');
    await click('Message only');
    await say('That is all');
    await click('Done');
    await vi.waitFor(() => expect(router.url).toBe('/content/w/edit'));

    const { editor, page } = await open();
    expect(page.textContent).toContain('Not saved');
    expect(page.querySelectorAll('app-tour-editor li').length).toBe(3);
    (page.querySelector('[aria-label="Move stop 1 down"]') as HTMLElement).click();
    await editor.whenStable();
    (page.querySelector('[aria-label="Remove stop 3"]') as HTMLElement).click();
    await editor.whenStable();
    (page.querySelector('input[type="checkbox"]') as HTMLElement).click();
    await editor.whenStable();
    button(page, 'Try it').click();
    await vi.waitFor(() => expect(tours.playing()).toMatchObject({ back: '/content/w/edit' }));
    expect(saveContent.mock.lastCall?.[2].tour).toMatchObject({ automatic: true, stops: [{ target: 'part', page: '/', title: 'About A part', text: '<p>A part</p>' }, { target: 'nav-runs' }] });
    tours.end(false);
  });

  it('can be started from its own page', async () => {
    const { tours } = await start({ tours: () => Promise.resolve([]) });
    const fixture = TestBed.createComponent(ContentPage, { bindings: [inputBinding('id', () => 'w')] });
    await fixture.whenStable();
    button(fixture.nativeElement as HTMLElement, 'Start the tour').click();
    await vi.waitFor(() => expect(tours.playing()?.id).toBe('w'));
  });

  it('puts the card where there is room', () => {
    const card = { width: 300, height: 200 };
    const view = { width: 1000, height: 800 };
    expect(place(undefined, card, view)).toEqual({ left: 350, top: 300 });
    expect(place({ left: 900, top: 10, width: 50, height: 40 }, card, view)).toEqual({ left: 686, top: 64 });
    expect(place({ left: 100, top: 700, width: 50, height: 40 }, card, view)).toEqual({ left: 100, top: 486 });
    expect(place({ left: 0, top: 100, width: 400, height: 650 }, card, view)).toEqual({ left: 414, top: 100 });
    expect(place({ left: 600, top: 100, width: 400, height: 650 }, card, view)).toEqual({ left: 286, top: 100 });
    expect(place({ left: 0, top: 0, width: 1000, height: 800 }, card, view)).toEqual({ left: 686, top: 586 });
  });
});
