// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { Column } from '../core/models';

export type Cell = string | number | boolean | null;

export const numeric = (column: Column | undefined): boolean => ['LONG', 'DOUBLE', 'DECIMAL'].includes(column?.type ?? '');

/** Shows decimals, which arrive as text, without trailing zeros beyond two places. */
export function display(value: Cell | undefined, column?: Column): string {
  const text = String(value ?? '');
  const point = text.indexOf('.');
  if (column?.type !== 'DECIMAL' || point < 0) {
    return text;
  }
  let end = text.length;
  while (end > point + 3 && text[end - 1] === '0') {
    end--;
  }
  return text.slice(0, end);
}

/** Shows a number as people write it, or a dash if there is none. */
export const formatNumber = (value: unknown, decimals?: number) => {
  const number = Number(value);
  return value === null || value === undefined || value === '-' || Number.isNaN(number) ? '–'
    : number.toLocaleString(undefined, { maximumFractionDigits: decimals ?? 2, minimumFractionDigits: decimals ?? 0 });
};
