// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
export interface Box {
  left: number;
  top: number;
  width: number;
  height: number;
}

const GAP = 14;
const clamp = (value: number, size: number, space: number): number => Math.max(GAP, Math.min(value, space - size - GAP));

/** Puts a card beside the part of the page it is about: below it, or else above, to the right or to the left. */
export function place(part: Box | undefined, card: { width: number; height: number }, view: { width: number; height: number }): { left: number; top: number } {
  if (!part) {
    return { left: clamp((view.width - card.width) / 2, card.width, view.width), top: clamp((view.height - card.height) / 2, card.height, view.height) };
  }
  const left = clamp(part.left, card.width, view.width);
  const below = part.top + part.height + GAP;
  if (below + card.height <= view.height) {
    return { left, top: Math.max(GAP, below) };
  }
  if (part.top - GAP - card.height >= 0) {
    return { left, top: Math.min(part.top - GAP - card.height, view.height - card.height - GAP) };
  }
  const top = clamp(part.top, card.height, view.height);
  const right = part.left + part.width + GAP;
  if (right + card.width <= view.width) {
    return { left: right, top };
  }
  const before = part.left - GAP - card.width;
  // A part that fills the window is covered in its bottom corner.
  return before >= 0 ? { left: before, top } : { left: clamp(view.width, card.width, view.width), top: clamp(view.height, card.height, view.height) };
}
