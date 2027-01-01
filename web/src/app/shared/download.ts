// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
/** Offers text or data to the user as a file. */
export function download(name: string, content: string | Blob, type = 'application/json'): void {
  const link = document.createElement('a');
  link.href = URL.createObjectURL(typeof content === 'string' ? new Blob([content], { type }) : content);
  link.download = name;
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
}

/** A file name made from a title. */
export const fileName = (title: string, ending: string): string =>
  (title.toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '-').replace(/^-|-$/g, '') || 'export') + ending;
