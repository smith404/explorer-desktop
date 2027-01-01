// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { InputSpec, Widget, WidgetType } from '../core/models';

export interface PaletteItem {
  label: string;
  hint: string;
  /** A small picture of what it looks like. */
  icon: string;
  type: WidgetType;
  w: number;
  h: number;
  title?: string;
  options?: Widget['options'];
  /** New input that comes with the widget. */
  input?: Partial<InputSpec> & { name: string };
  /** A second field beside it, such as the end of a range. */
  also?: Partial<InputSpec> & { name: string };
}

export interface PaletteGroup {
  name: string;
  items: PaletteItem[];
}

/** Fields for shared lists, set up as most tools need them. */
export function fromLists(names: string[]): PaletteGroup {
  return {
    name: 'Input from your lists',
    items: names.map((list) => {
      const date = /date/i.test(list);
      const name = list.toLowerCase().split(/[^a-z0-9]+/).filter(Boolean).join('_').replace(/^[^a-z]+/, '').slice(0, 30) || 'choice';
      return {
        label: list, icon: date ? '▦' : '▾', hint: date ? `Pick a date from ${list}. It starts with the latest` : `Pick one or several values from ${list}`, type: 'INPUT' as const, w: 3, h: 2, options: date ? {} : { display: 'dropdown' as const },
        input: { name, label: list, list, type: date ? 'DATE' as const : 'TEXT' as const, multiple: !date, required: date, initial: date ? 'LATEST' as const : null, help: date ? null : 'None means all' },
      };
    }),
  };
}

export const FIELDS = 'Input: what people choose';
export const RESULTS = 'Output: what they get back';

export const PALETTE: PaletteGroup[] = [
  {
    name: FIELDS, items: [
      { label: 'Dropdown', icon: '▾', hint: 'Pick one value from a list', type: 'INPUT', w: 3, h: 2, options: { display: 'dropdown' }, input: { name: 'choice', type: 'TEXT' } },
      { label: 'Dropdown, several choices', icon: '▾', hint: 'Pick any number of values from a list', type: 'INPUT', w: 3, h: 2, options: { display: 'dropdown' }, input: { name: 'choices', type: 'TEXT', multiple: true, required: false, help: 'None means all' } },
      { label: 'Radio buttons', icon: '◉', hint: 'Pick one value from a short list that is always in view', type: 'INPUT', w: 3, h: 4, options: { display: 'buttons' }, input: { name: 'choice', type: 'TEXT' } },
      { label: 'Checkbox list', icon: '☑', hint: 'Tick any number of values in a short list that is always in view', type: 'INPUT', w: 3, h: 4, options: { display: 'buttons' }, input: { name: 'choices', type: 'TEXT', multiple: true, required: false, help: 'None means all' } },
      { label: 'Button group', icon: '⊟', hint: 'A row of buttons for a few choices, such as Day, Month and Year', type: 'INPUT', w: 4, h: 2, options: { display: 'segments' }, input: { name: 'choice', type: 'TEXT' } },
      { label: 'Checkbox', icon: '☑', hint: 'One thing to switch on or off', type: 'INPUT', w: 3, h: 1, options: { display: 'checkbox' }, input: { name: 'option', type: 'BOOLEAN', defaultValue: 'false' } },
      { label: 'Switch', icon: '◐', hint: 'One thing to switch on or off', type: 'INPUT', w: 3, h: 1, options: { display: 'switch' }, input: { name: 'option', type: 'BOOLEAN', defaultValue: 'false' } },
      { label: 'Slider', icon: '─●', hint: 'Pick a number between two limits', type: 'INPUT', w: 3, h: 2, options: { display: 'slider' }, input: { name: 'level', type: 'INTEGER', min: 0, max: 100, defaultValue: '0' } },
      { label: 'Number box', icon: '12', hint: 'Type a whole or decimal number', type: 'INPUT', w: 3, h: 2, input: { name: 'number', type: 'DECIMAL' } },
      { label: 'Number with − and +', icon: '±', hint: 'A number that is changed one at a time', type: 'INPUT', w: 3, h: 2, options: { display: 'stepper' }, input: { name: 'number', type: 'INTEGER', defaultValue: '1' } },
      { label: 'Number range', icon: '↔', hint: 'Two number boxes: from and to', type: 'INPUT', w: 3, h: 2, input: { name: 'from_value', label: 'From value', type: 'DECIMAL', required: false }, also: { name: 'to_value', label: 'To value', type: 'DECIMAL', required: false } },
      { label: 'Text box', icon: 'Ab', hint: 'Type any text', type: 'INPUT', w: 3, h: 2, input: { name: 'text', type: 'TEXT' } },
      { label: 'Long text', icon: '≡', hint: 'Type several lines of text', type: 'INPUT', w: 4, h: 4, options: { display: 'area' }, input: { name: 'text', type: 'TEXT', required: false } },
      { label: 'Paste a list', icon: '≣', hint: 'Paste many values, such as customer numbers from a spreadsheet', type: 'INPUT', w: 3, h: 5, options: { display: 'area' }, input: { name: 'values', type: 'TEXT', multiple: true, required: false, help: 'None means all' } },
      { label: 'Date', icon: '▦', hint: 'Pick a date, such as close of business', type: 'INPUT', w: 3, h: 2, input: { name: 'date', type: 'DATE' } },
      { label: 'Several dates', icon: '▦', hint: 'Pick dates one by one or as a range', type: 'INPUT', w: 3, h: 2, input: { name: 'dates', type: 'DATE', multiple: true } },
      { label: 'Date range', icon: '↔', hint: 'Two dates: from and to', type: 'INPUT', w: 3, h: 2, input: { name: 'from_date', label: 'From date', type: 'DATE' }, also: { name: 'to_date', label: 'To date', type: 'DATE' } },
      {
        label: 'Notch table', icon: '⇅', hint: 'Raise or lower a number for each value chosen in another field', type: 'INPUT', w: 5, h: 6,
        input: { name: 'notches', type: 'TABLE', required: false, columns: [{ name: 'notch', label: 'Notches', type: 'INTEGER', defaultValue: '0', min: -10, max: 10 }] },
      },
      {
        label: 'Weight table', icon: '%', hint: 'Type a percentage for each value chosen in another field', type: 'INPUT', w: 5, h: 6,
        input: { name: 'weights', type: 'TABLE', required: false, columns: [{ name: 'weight', label: 'Weight (%)', type: 'DECIMAL', defaultValue: '100', min: 0, max: 100 }] },
      },
      { label: 'Reset button', icon: '↺', hint: 'Puts every field back to how it started', type: 'RESET', w: 2, h: 1, title: 'Reset' },
      { label: 'Run button', icon: '▶', hint: 'Starts the tool and shows its progress', type: 'RUN', w: 6, h: 2, title: 'Run' },
    ],
  },
  {
    name: RESULTS, items: [
      { label: 'Bar chart', icon: '▟', hint: 'Compares values. Bars can be side by side, stacked or horizontal', type: 'CHART', w: 6, h: 8, title: 'Chart', options: { kind: 'bar', calculation: 'SUM', click: 'filter' } },
      { label: 'Line chart', icon: '∿', hint: 'Shows how values change, such as over time', type: 'CHART', w: 6, h: 8, title: 'Chart', options: { kind: 'line', calculation: 'SUM', click: 'filter' } },
      { label: 'Area chart', icon: '◢', hint: 'A line chart with the space below it filled in', type: 'CHART', w: 6, h: 8, title: 'Chart', options: { kind: 'area', calculation: 'SUM', click: 'filter' } },
      { label: 'Ring chart', icon: '◔', hint: 'Shows shares of a whole, for a few values', type: 'CHART', w: 6, h: 8, title: 'Chart', options: { kind: 'pie', calculation: 'SUM', click: 'filter' } },
      { label: 'Scatter chart', icon: '∴', hint: 'Shows how two numbers go together', type: 'CHART', w: 6, h: 8, title: 'Chart', options: { kind: 'scatter', calculation: 'SUM', click: 'filter' } },
      { label: 'Waterfall chart', icon: '▚', hint: 'Shows how changes add up to a total', type: 'CHART', w: 6, h: 8, title: 'Chart', options: { kind: 'waterfall', calculation: 'SUM', click: 'filter' } },
      { label: 'Treemap', icon: '▣', hint: 'Shows shares of a whole, for many values', type: 'CHART', w: 6, h: 8, title: 'Chart', options: { kind: 'treemap', calculation: 'SUM', click: 'filter' } },
      { label: 'Heatmap', icon: '▩', hint: 'A table in which larger values have stronger colours', type: 'CHART', w: 6, h: 8, title: 'Table', options: { kind: 'heatmap', calculation: 'SUM', click: 'filter' } },
      { label: 'Pivot table', icon: '⊞', hint: 'Adds up values by two columns, with totals', type: 'CHART', w: 6, h: 8, title: 'Table', options: { kind: 'pivot', calculation: 'SUM', click: 'filter' } },
      { label: 'Grid', icon: '▤', hint: 'Rows that can be sorted and searched', type: 'GRID', w: 12, h: 10, title: 'Rows' },
      { label: 'Headline figure', icon: '42', hint: 'One number, such as a total', type: 'FIGURE', w: 3, h: 3, title: 'Total', options: { calculation: 'SUM' } },
      { label: 'Figure with a limit', icon: '▰', hint: 'One number as a bar that warns when it nears its limit', type: 'FIGURE', w: 4, h: 4, title: 'Total', options: { calculation: 'SUM', low: 0, high: 100, alert: 80 } },
      { label: 'Limits', icon: '≤', hint: 'Which limits the run met or breached. Set them under Rules for runs below', type: 'LIMITS', w: 6, h: 4, title: 'Limits' },
      { label: 'Download', icon: '⤓', hint: 'A button that saves the file of a Document step', type: 'DOWNLOAD', w: 4, h: 2, title: 'Download document' },
    ],
  },
  {
    name: 'Layout', items: [
      { label: 'Section', icon: '▢', hint: 'A box with a title that holds other items. It can fold away', type: 'PANEL', w: 12, h: 5, title: 'Section' },
      { label: 'Tabs', icon: '⊓', hint: 'Splits the page, so that people see one part at a time', type: 'TABS', w: 12, h: 8, options: { tabs: ['First', 'Second'] } },
      { label: 'Heading', icon: 'H', hint: 'A title for a part of the page', type: 'TEXT', w: 6, h: 1, options: { text: 'Heading', heading: true } },
      { label: 'Text', icon: 'T', hint: 'An explanation', type: 'TEXT', w: 6, h: 1, options: { text: 'Text' } },
      { label: 'Note', icon: 'i', hint: 'Something worth knowing, in a coloured box', type: 'TEXT', w: 6, h: 1, options: { text: 'Note', look: 'note' } },
      { label: 'Warning', icon: '!', hint: 'Something to be careful about, in a coloured box', type: 'TEXT', w: 6, h: 1, options: { text: 'Warning', look: 'warning' } },
      { label: 'Dividing line', icon: '―', hint: 'Separates parts of the page', type: 'TEXT', w: 12, h: 1, options: { look: 'line' } },
    ],
  },
];

export function newInput(values: Partial<InputSpec> & { name: string }): InputSpec {
  return {
    label: null, help: null, type: 'TEXT', required: true, multiple: false, defaultValue: null, initial: null, min: null, max: null,
    list: null, parent: null, columns: [], ...structuredClone(values),
  };
}
