// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { AnyExtension, Node } from '@tiptap/core';
import { Details, DetailsContent, DetailsSummary } from '@tiptap/extension-details';
import { Highlight } from '@tiptap/extension-highlight';
import { Table, TableCell, TableHeader, TableRow } from '@tiptap/extension-table';
import { StarterKit } from '@tiptap/starter-kit';

export const CALLOUTS = ['note', 'tip', 'warning'] as const;
export const SIZES = ['small', 'medium'] as const;
const PICTURE = 'image:';

/** Finds which of the names an element has as a class. */
const classOf = (names: readonly string[], otherwise: string) => (element: HTMLElement): string =>
  names.find((name) => element.classList.contains(name)) ?? otherwise;

/** A coloured box. */
const Callout = Node.create({
  name: 'callout',
  group: 'block',
  content: 'block+',
  defining: true,
  addAttributes: () => ({ kind: { default: 'note', parseHTML: classOf(CALLOUTS, 'note'), renderHTML: ({ kind }) => ({ class: `callout ${kind}` }) } }),
  parseHTML: () => [{ tag: 'div.callout' }],
  renderHTML: ({ HTMLAttributes }) => ['div', HTMLAttributes, 0],
});

/** A picture that is stored by the server. Others cannot be shown, so they are left out. */
const picture = (load: (id: string) => Promise<string>): Node => Node.create({
  name: 'picture',
  group: 'block',
  atom: true,
  draggable: true,
  addAttributes: () => ({
    src: { default: '' },
    alt: { default: '' },
    size: { default: '', parseHTML: classOf(SIZES, ''), renderHTML: ({ size }) => (size ? { class: size } : {}) },
  }),
  parseHTML: () => [{ tag: `img[src^="${PICTURE}"]` }],
  renderHTML: ({ HTMLAttributes }) => ['img', HTMLAttributes],
  addNodeView: () => ({ node }) => {
    const dom = document.createElement('img');
    dom.alt = node.attrs['alt'];
    dom.className = node.attrs['size'];
    void load(String(node.attrs['src']).slice(PICTURE.length)).then((url) => (dom.src = url));
    return { dom };
  },
});

/** Everything that a guide or article can hold. */
export const extensions = (load: (id: string) => Promise<string>): AnyExtension[] => [
  StarterKit.configure({
    heading: { levels: [2, 3] },
    link: { openOnClick: false, defaultProtocol: 'https', HTMLAttributes: { target: null, rel: null } },
  }),
  Highlight,
  // The usual output has widths in style attributes, which readers never get.
  Table.extend({ renderHTML: () => ['table', ['tbody', 0]] }),
  TableRow, TableHeader, TableCell,
  Details, DetailsSummary, DetailsContent,
  Callout, picture(load),
];
