// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { ListItem } from '../core/models';

/** Reads lines of value, label and group. Tabs separate them if there are any, so labels can then contain commas. */
export function parseItems(text: string): ListItem[] {
  return text.split('\n').map((line) => line.split(line.includes('\t') ? '\t' : ',').map((part) => part.trim()))
    .filter((parts) => parts[0]).map(([value = '', label, group]) => ({ value, label: label || null, group: group || null }));
}

export function formatItems(items: ListItem[]): string {
  return items.map((i) => {
    const parts = [i.value, i.label ?? '', i.group ?? ''];
    const used = parts.slice(0, i.group ? 3 : i.label ? 2 : 1);
    return used.join(used.some((p) => p.includes(',')) ? '\t' : ', ');
  }).join('\n');
}
