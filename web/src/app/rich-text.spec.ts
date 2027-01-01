// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { inputBinding, outputBinding, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { Api } from './core/api';
import { RichText } from './rich-text/rich-text';
import { FormattedText } from './shared/formatted-text';

const ID = 'a'.repeat(64);
const PIXEL = new Blob([new Uint8Array([1, 2, 3])], { type: 'image/png' });
const api = {
  image: vi.fn().mockResolvedValue(PIXEL), addImage: vi.fn().mockResolvedValue({ id: ID }),
  search: vi.fn().mockResolvedValue([{ kind: 'TOOL', name: 'Rating stress', description: 'Notch', link: '/tools/t' }]),
};

describe('the text editor', () => {
  // jsdom does not lay out text, which the editor asks about to scroll to the cursor.
  beforeAll(() => Object.assign(Range.prototype, { getClientRects: () => [], getBoundingClientRect: () => new DOMRect() }));
  const value = signal('');
  let fixture: ComponentFixture<RichText>;
  let root: HTMLElement;
  const press = async (text: string) => {
    [...root.querySelectorAll('button')].find((b) => b.textContent?.trim().startsWith(text))?.click();
    await fixture.whenStable();
  };

  const start = async (text: string) => {
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: Api, useValue: api }] });
    value.set(text);
    fixture = TestBed.createComponent(RichText, { bindings: [inputBinding('value', value), outputBinding<string>('changed', (v) => value.set(v))] });
    root = fixture.nativeElement as HTMLElement;
    await fixture.whenStable();
  };

  it('opens a text without changing it', async () => {
    const text = '<h1>Start</h1><p>Pick <b>one</b></p><table><tr><th>a</th><th>b</th></tr><tr><td>1</td><td>2</td></tr></table>';
    await start(text);
    const page = root.querySelector('.ProseMirror') as HTMLElement;
    expect([page.querySelector('h2')?.textContent, page.querySelector('strong')?.textContent, page.querySelectorAll('th').length]).toEqual(['Start', 'one', 2]);
    expect(value()).toBe(text);
    expect([...root.querySelectorAll('button')].find((b) => b.textContent === 'Undo')?.disabled).toBe(true);
  });

  it('keeps everything a page can hold', async () => {
    const text = [
      '<h2>Title</h2>', '<div class="callout tip">', '<p>A <mark>box</mark></p>', '</div>', '<ol>', '<li>', '<p>One</p>', '</li>', '</ol>',
      '<details>', '<summary>More</summary>', '<div data-type="detailsContent">', '<p>Hidden</p>', '</div>', '</details>',
      '<table>', '<tbody>', '<tr>', '<th>', '<p>H</p>', '</th>', '</tr>', '</tbody>', '</table>',
      `<img src="image:${ID}" alt="Map" class="small">`, '<p><a class="button" href="/tools/t"><strong>Open</strong></a></p>',
    ].join('');
    await start(text);
    await press('Line');
    const saved = value().replaceAll('\n', '');
    expect(saved).toContain('<hr>');
    for (const part of ['<div class="callout tip"><p>A <mark>box</mark></p></div>', '<summary>More</summary><div data-type="detailsContent"><p>Hidden</p></div>',
      '<table><tbody><tr><th><p>H</p></th></tr></tbody></table>', '<a class="button" href="/tools/t"><strong>Open</strong></a>', `src="image:${ID}"`, 'class="small"']) {
      expect(saved).toContain(part);
    }
    await press('Undo');
    expect(value()).not.toContain('<hr>');
  });

  it('makes boxes and changes their kind', async () => {
    await start('<p>Careful</p>');
    await press('Box');
    await press('warning');
    expect(value().replaceAll('\n', '')).toContain('<div class="callout warning"><p>Careful</p></div>');
  });

  it('links to something found by name', async () => {
    await start('');
    await press('Link');
    const box = root.querySelector('app-link-picker input') as HTMLInputElement;
    box.value = 'stress';
    box.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    await press('Rating stress');
    expect(value()).toContain('href="/tools/t"');
    expect(root.querySelector('app-link-picker')).toBeNull();
    await press('Link');
    const again = root.querySelector('app-link-picker input') as HTMLInputElement;
    again.value = 'javascript:alert(1)';
    again.dispatchEvent(new Event('input'));
    await fixture.whenStable();
    expect([...root.querySelectorAll('button')].find((b) => b.textContent?.trim() === 'Use this address')?.disabled).toBe(true);
  });

  it('stores pictures that are added', async () => {
    await start('<p>Look</p>');
    const file = root.querySelector('input[type=file]') as HTMLInputElement;
    Object.defineProperty(file, 'files', { value: [new File([PIXEL], 'a.png', { type: 'image/png' })] });
    file.dispatchEvent(new Event('change'));
    await vi.waitFor(() => expect(value()).toContain(`src="image:${ID}"`));
    expect(api.addImage).toHaveBeenCalled();
  });
});

describe('a text that is shown', () => {
  it('loads its pictures, and opens links without leaving the application', async () => {
    TestBed.configureTestingModule({ providers: [provideRouter([]), { provide: Api, useValue: api }] });
    const go = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
    const text = `<h2>One</h2><h2>Two</h2><h2>Three</h2><img src="image:${ID}"><a href="/tools/t">Tool</a><a href="https://example.com">Site</a>`;
    const fixture = TestBed.createComponent(FormattedText, { bindings: [inputBinding('text', () => text), inputBinding('outline', () => true)] });
    const root = fixture.nativeElement as HTMLElement;
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root.querySelector('img')?.src).toBe('data:image/png;base64,AQID');
    });
    expect([...root.querySelectorAll('nav button')].map((b) => b.textContent)).toEqual(['One', 'Two', 'Three']);
    const [tool, site] = root.querySelectorAll('a');
    tool?.click();
    expect(go).toHaveBeenCalledWith('/tools/t');
    expect(site?.target).toBe('_blank');
  });
});
