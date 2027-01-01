// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { ContentKind, ItemKind } from '../core/models';

/** What people see for each kind of thing. */
export const KINDS: Record<ContentKind | ItemKind | 'PAGE', string> = {
  TOOL: 'Tool', LIST: 'Shared list', GUIDE: 'How-to guide', ARTICLE: 'Article', QUESTIONS: 'Question and answer guide', LINK: 'External site', TOUR: 'Guided tour',
  PAGE: 'Page',
};
