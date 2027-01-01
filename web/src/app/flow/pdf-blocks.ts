// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Column, PdfBlock, PdfBlockType, PdfColumn, PdfLayout } from '../core/models';

const isNumber = (c: Column): boolean => ['LONG', 'DOUBLE', 'DECIMAL'].includes(c.type);

/** A column as it is, except that long decimals are made easy to read. */
export const plainColumn = (c: Column): PdfColumn => ({ name: c.name, label: null, format: c.type === 'DECIMAL' || c.type === 'DOUBLE' ? '#,##0.00' : null, total: false });

/** @param columns those of the step, if it was tested */
export function newBlock(type: PdfBlockType, step: string | null, columns: Column[]): PdfBlock {
  const block: PdfBlock = { type, text: null, step: null, columns: [], figures: [], chart: null };
  if (type === 'TABLE' || type === 'CHART') {
    block.step = step;
  }
  if (type === 'TABLE') {
    block.columns = columns.map(plainColumn);
  } else if (type === 'CHART') {
    const value = columns.find((c) => isNumber(c) && c.type !== 'LONG') ?? columns.find(isNumber);
    const name = columns.find((c) => !isNumber(c)) ?? columns.find((c) => c !== value);
    block.chart = { kind: name?.type === 'DATE' || name?.type === 'TIMESTAMP' ? 'LINE' : 'BAR', x: name?.name ?? '', y: value ? [value.name] : [], horizontal: name?.type === 'STRING' };
  } else if (type === 'FIGURES') {
    block.figures = [{ label: 'Rows', text: step ? `{{ ${step}.size }}` : '' }];
  } else if (type !== 'PAGE_BREAK') {
    block.text = { HEADING: 'Report', SUBHEADING: 'Heading', TEXT: 'Text' }[type];
  }
  return block;
}

/** A first layout: a heading, and a table of each result. */
export function newLayout(steps: string[], columns: Record<string, Column[]>): PdfLayout {
  return { paper: 'A4', landscape: false, header: null, footer: null, blocks: [newBlock('HEADING', null, []), ...steps.map((id) => newBlock('TABLE', id, columns[id] ?? []))] };
}
