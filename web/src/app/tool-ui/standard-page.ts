// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { InputSpec, PageSpec, Widget, WidgetType } from '../core/models';

export function widget(id: string, type: WidgetType, box: Pick<Widget, 'x' | 'y' | 'w' | 'h'>, rest: Partial<Widget> = {}): Widget {
  return { id, type, parent: null, tab: 0, title: null, input: null, step: null, options: {}, ...box, ...rest };
}

export const inputHeight = (input: InputSpec) => (input.type === 'TABLE' ? 6 : 2);

/** The page for a tool that nobody has designed yet: its inputs, a Run button, its documents and the last result. */
export function standardPage(inputs: InputSpec[], steps: string[], documents: string[] = []): PageSpec {
  const widgets: Widget[] = [];
  let x = 0;
  let y = 0;
  let rowHeight = 0;
  for (const input of inputs) {
    const w = input.type === 'TABLE' ? 6 : 3;
    if (x + w > 12) {
      x = 0;
      y += rowHeight;
      rowHeight = 0;
    }
    widgets.push(widget(`input_${input.name}`, 'INPUT', { x, y, w, h: inputHeight(input) }, { input: input.name }));
    x += w;
    rowHeight = Math.max(rowHeight, inputHeight(input));
  }
  y += rowHeight;
  widgets.push(widget('run', 'RUN', { x: 0, y, w: 12, h: 2 }));
  y += 2;
  documents.forEach((step, i) => widgets.push(widget(`download_${step}`, 'DOWNLOAD', { x: (i % 3) * 4, y: y + 2 * Math.floor(i / 3), w: 4, h: 2 }, { step, title: 'Download document' })));
  y += 2 * Math.ceil(documents.length / 3);
  const last = steps.findLast((s) => !documents.includes(s));
  if (last) {
    widgets.push(widget('result', 'GRID', { x: 0, y, w: 12, h: 14 }, { step: last, title: 'Result' }));
  }
  return { widgets };
}
