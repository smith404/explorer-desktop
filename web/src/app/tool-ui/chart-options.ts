// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import type { EChartsCoreOption } from 'echarts/core';
import { Filter, ResultPage, WidgetOptions } from '../core/models';
import { formatNumber } from '../shared/cells';

/** Colours in a fixed order, checked for colour-blind readers against each background. */
const SERIES = {
  light: ['#257de0', '#f47230', '#00b894', '#f2a600', '#ee7fac', '#008a17', '#6a4ce2', '#ec4647'],
  dark: ['#338ced', '#e76624', '#00a888', '#d28e05', '#e24d8b', '#0aac23', '#9887ef', '#eb6263'],
};
const INK = {
  light: { text: '#191919', soft: '#666666', line: '#e4e4e4', surface: '#ffffff' },
  dark: { text: '#efefef', soft: '#9c9c9c', line: '#333333', surface: '#191919' },
};
const OTHER = 'Other';
export const BLANK = '(blank)';
const FADED = 0.3;
/** Dots of any two series can touch, and only the first three colours stay distinct in every pairing. */
const MAX_SCATTER_SERIES = 3;

export interface ChartData {
  categories: string[];
  series: { name: string; values: (number | null)[] }[];
}

/** Columns and calculations to ask the server for. Null if the chart is not fully set up. */
export function chartQuery(options: WidgetOptions): { by: string[]; measures: string[] } | null {
  const y = options.y ?? [];
  if (!options.x || !y.length) {
    return null;
  }
  const by = [options.x, ...(options.split ? [options.split] : [])];
  // Scatter needs both numbers for each dot, so each pair of values is its own group.
  return { by: options.kind === 'scatter' ? [...new Set([...by, y[0] ?? ''])] : by, measures: (options.split ? y.slice(0, 1) : y).map((c) => `${options.calculation ?? 'SUM'}:${c}`) };
}

const total = (values: (number | null)[]) => values.reduce((sum: number, v) => sum + Math.abs(v ?? 0), 0);

export const text = (v: unknown): string => (v === null || v === undefined ? BLANK : String(v));

/**
 * Turns grouped rows into one list of values for each series. Series past the last colour are added together.
 *
 * @param whole the same groups without filters, which decide the series, so that filtering never changes a colour
 */
export function chartData(page: ResultPage, options: WidgetOptions, whole = page): ChartData {
  const number = (v: unknown) => (v === null || v === undefined ? null : Number(v));
  let categories = [...new Set(page.rows.map((r) => text(r[0])))];
  const position = new Map(categories.map((c, i) => [c, i]));
  let series: ChartData['series'];
  if (options.split) {
    const names = [...new Set(whole.rows.map((r) => text(r[1])))];
    const values = new Map(names.map((n) => [n, new Array<number | null>(categories.length).fill(null)]));
    page.rows.forEach((r) => (values.get(text(r[1])) ?? [])[position.get(text(r[0])) ?? 0] = number(r[2]));
    const sizes = new Map(names.map((n) => [n, 0]));
    whole.rows.forEach((r) => sizes.set(text(r[1]), (sizes.get(text(r[1])) ?? 0) + Math.abs(number(r[2]) ?? 0)));
    series = fold(names.map((name) => ({ name, values: values.get(name) ?? [] })), SERIES.light.length, options, sizes);
  } else {
    series = (options.y ?? []).slice(0, SERIES.light.length).map((name, i) => ({ name, values: page.rows.map((r) => number(r[i + 1])) }));
  }
  if (options.order === 'largest') {
    const order = categories.map((_, i) => i).sort((a, b) => total(series.map((s) => s.values[b] ?? 0)) - total(series.map((s) => s.values[a] ?? 0)));
    categories = order.map((i) => categories[i] ?? '');
    series = series.map((s) => ({ ...s, values: order.map((i) => s.values[i] ?? null) }));
  }
  return { categories, series };
}

function fold(series: ChartData['series'], most: number, options: WidgetOptions, sizes: Map<string, number>): ChartData['series'] {
  // Averages, lowest and highest values cannot be added together, so extra series are left out instead.
  const canAdd = ['SUM', 'COUNT', undefined].includes(options.calculation);
  if (series.length <= most) {
    return series;
  }
  const largest = new Set([...series].sort((a, b) => (sizes.get(b.name) ?? 0) - (sizes.get(a.name) ?? 0)).slice(0, canAdd ? most - 1 : most).map((s) => s.name));
  const kept = series.filter((s) => largest.has(s.name));
  const rest = series.filter((s) => !largest.has(s.name));
  return canAdd ? [...kept, { name: OTHER, values: (kept[0]?.values ?? []).map((_, i) => rest.reduce((sum, s) => sum + (s.values[i] ?? 0), 0)) }] : kept;
}

export function chartOption(page: ResultPage, options: WidgetOptions, dark: boolean, whole = page, selected: Filter[] = []): EChartsCoreOption {
  const ink = INK[dark ? 'dark' : 'light'];
  const color = SERIES[dark ? 'dark' : 'light'];
  /** Dims what was not clicked, once something was. */
  const opacity = (column: string | undefined, name: string) => {
    const values = selected.find((s) => s.column === column)?.values;
    return !values || values.some((v) => text(v) === name) ? 1 : FADED;
  };
  const base = {
    color, animationDuration: 200, textStyle: { fontFamily: 'Segoe UI, system-ui, sans-serif', color: ink.text },
    tooltip: {
      confine: true, renderMode: 'richText', valueFormatter: (v: unknown) => formatNumber(v), backgroundColor: ink.surface,
      borderColor: ink.line, textStyle: { color: ink.text },
    },
  };
  const legend = { type: 'scroll', top: 0, left: 0, textStyle: { color: ink.text }, icon: 'roundRect', itemWidth: 12, itemHeight: 12 };
  const valueAxis = {
    type: 'value', axisLabel: { color: ink.soft, formatter: (v: number) => compact(v) }, splitLine: { lineStyle: { color: ink.line } },
  };
  if (options.kind === 'scatter') {
    const [x = '', y = ''] = [options.x, options.y?.[0]];
    const yIndex = options.split ? 2 : 1;
    const names = options.split ? [...new Set(whole.rows.map((r) => text(r[1])))] : [y];
    const kept = names.length > MAX_SCATTER_SERIES ? names.slice(0, MAX_SCATTER_SERIES - 1) : names;
    const groups = Map.groupBy(page.rows, (r) => (!options.split ? y : kept.includes(text(r[1])) ? text(r[1]) : OTHER));
    const slots = names.length > kept.length ? [...kept, OTHER] : kept;
    return {
      ...base, legend: groups.size > 1 ? legend : undefined, tooltip: { ...base.tooltip, trigger: 'item' },
      grid: { left: 8, right: 16, top: groups.size > 1 ? 36 : 12, bottom: 24, containLabel: true },
      xAxis: { ...valueAxis, name: x, nameLocation: 'middle', nameGap: 28, nameTextStyle: { color: ink.soft }, scale: true },
      yAxis: { ...valueAxis, name: y, nameTextStyle: { color: ink.soft, align: 'left' }, scale: true },
      series: slots.map((name) => ({
        type: 'scatter', name, symbolSize: 9, itemStyle: { borderColor: ink.surface, borderWidth: 1 }, data: (groups.get(name) ?? []).map((r) => ({
          value: [Number(r[0]), Number(r[yIndex])], itemStyle: { opacity: Math.min(opacity(x, text(r[0])), options.split ? opacity(options.split, text(r[1])) : 1) },
        })),
      })),
    };
  }
  const data = chartData(page, options, whole);
  if (options.kind === 'pie') {
    const all = chartData(whole, options);
    const sizes = new Map(all.categories.map((name, i) => [name, Math.abs(all.series[0]?.values[i] ?? 0)]));
    const slices = all.categories.map((name) => ({ name, values: [data.series[0]?.values[data.categories.indexOf(name)] ?? null] }));
    return {
      ...base, tooltip: { ...base.tooltip, trigger: 'item' },
      series: [{
        type: 'pie', radius: ['50%', '75%'], itemStyle: { borderColor: ink.surface, borderWidth: 2 }, label: { color: ink.text },
        data: fold(slices, SERIES.light.length, options, sizes).map((s, i) => ({ name: s.name, value: s.values[0], itemStyle: { color: color[i], opacity: opacity(options.x, s.name) } }))
          .filter((s) => s.value !== null),
      }],
    };
  }
  if (options.kind === 'treemap') {
    return { ...base, tooltip: { ...base.tooltip, trigger: 'item' }, series: [treemap(page, options, whole, { ink, color, opacity })] };
  }
  if (options.kind === 'waterfall') {
    return waterfall(data, options, { base, ink, color, valueAxis, opacity });
  }
  const bar = !options.kind || options.kind === 'bar';
  const categoryAxis = {
    type: 'category', data: data.categories, boundaryGap: bar, axisLine: { lineStyle: { color: ink.line } }, axisTick: { show: false },
    axisLabel: { color: ink.soft, hideOverlap: true }, inverse: bar && !!options.horizontal,
  };
  const several = data.series.length > 1;
  const few = data.categories.length <= 40;
  const items = (s: ChartData['series'][number]) => (!selected.length ? s.values : s.values.map((value, i) => {
    const name = data.categories[i] ?? '';
    const seen = Math.min(opacity(options.x, name), options.split ? opacity(options.split, s.name) : 1);
    return bar ? { value, itemStyle: { opacity: seen } } : { value, symbolSize: seen === 1 ? 12 : few ? 6 : 0 };
  }));
  return {
    ...base, legend: several ? legend : undefined,
    tooltip: { ...base.tooltip, trigger: 'axis', axisPointer: { type: bar ? 'shadow' : 'line' } },
    grid: { left: 8, right: 16, top: several ? 36 : 12, bottom: 8, containLabel: true },
    xAxis: bar && options.horizontal ? valueAxis : categoryAxis, yAxis: bar && options.horizontal ? categoryAxis : valueAxis,
    series: data.series.map((s, i) => ({
      name: s.name, data: items(s), type: bar ? 'bar' : 'line', stack: options.stacked ? 'all' : undefined, barMaxWidth: 24, barGap: '10%',
      lineStyle: { width: 2 }, symbolSize: 8, showSymbol: few || !!selected.length, areaStyle: options.kind === 'area' ? { opacity: 0.2 } : undefined,
      itemStyle: bar ? {
        borderColor: options.stacked ? ink.surface : undefined, borderWidth: options.stacked ? 1 : 0,
        borderRadius: options.stacked && i < data.series.length - 1 ? 0 : options.horizontal ? [0, 4, 4, 0] : [4, 4, 0, 0],
      } : undefined,
    })),
  };
}

const compact = (value: number) => value.toLocaleString(undefined, { notation: 'compact', maximumFractionDigits: 1 });

interface Style {
  ink: (typeof INK)['light'];
  color: string[];
  opacity: (column: string | undefined, name: string) => number;
}

/** Shares as areas. One colour for all, or one for each group. */
function treemap(page: ResultPage, options: WidgetOptions, whole: ResultPage, { ink, color, opacity }: Style) {
  const value = options.split ? 2 : 1;
  const leaf = (r: ResultPage['rows'][number], fill: string | undefined) => ({
    name: text(r[0]), value: Number(r[value] ?? 0), group: options.split ? text(r[1]) : undefined,
    itemStyle: { color: fill, opacity: Math.min(opacity(options.x, text(r[0])), options.split ? opacity(options.split, text(r[1])) : 1) },
  });
  // An area cannot be negative, so only what adds to the total is drawn.
  const rows = page.rows.filter((r) => Number(r[value] ?? 0) > 0);
  const groups = options.split ? [...new Set(whole.rows.map((r) => text(r[1])))] : [];
  return {
    type: 'treemap', roam: false, nodeClick: false, breadcrumb: { show: false }, left: 0, right: 0, top: 0, bottom: 0,
    label: { color: '#ffffff', textBorderColor: 'rgba(0, 0, 0, 0.55)', textBorderWidth: 2, formatter: (p: { name: string; value: number }) => `${p.name}\n${compact(p.value)}` },
    upperLabel: { show: !!options.split, height: 22, color: ink.text },
    itemStyle: { borderColor: ink.surface, borderWidth: 1, gapWidth: 2 },
    data: options.split ? groups.map((name, i) => ({
      name, itemStyle: { borderColor: ink.line }, children: rows.filter((r) => text(r[1]) === name).map((r) => leaf(r, color[Math.min(i, color.length - 1)])),
    })).filter((g) => g.children.length) : rows.map((r) => leaf(r, color[0])),
  };
}

/** The name of the last bar of a waterfall. */
export const TOTAL = 'Total';

/** Changes that add up to a total. Each box runs from the sum before a change to the sum after it. */
function waterfall(data: ChartData, options: WidgetOptions, { base, ink, color, valueAxis, opacity }: Style & { base: object; valueAxis: object }): EChartsCoreOption {
  let sum = 0;
  const changes = (data.series[0]?.values ?? []).map((v) => v ?? 0);
  const boxes = changes.map((change, i) => {
    const before = sum;
    sum += change;
    const fill = color[change < 0 ? 1 : 0];
    return { value: [before, sum, Math.min(before, sum), Math.max(before, sum)], change, itemStyle: { color: fill, color0: fill, borderColor: fill, borderColor0: fill, opacity: opacity(options.x, data.categories[i] ?? '') } };
  });
  const whole = { value: [0, sum, Math.min(0, sum), Math.max(0, sum)], change: sum, itemStyle: { color: ink.soft, color0: ink.soft, borderColor: ink.soft, borderColor0: ink.soft } };
  const tooltip = { ...(base as { tooltip: object }).tooltip, trigger: 'item', formatter: (p: { name: string; data: { change: number } }) => `${p.name}: ${formatNumber(p.data.change)}` };
  return {
    ...base, tooltip, grid: { left: 8, right: 16, top: 12, bottom: 8, containLabel: true },
    xAxis: { type: 'category', data: [...data.categories, TOTAL], axisLine: { lineStyle: { color: ink.line } }, axisTick: { show: false }, axisLabel: { color: ink.soft, hideOverlap: true } }, yAxis: valueAxis,
    series: [{ type: 'candlestick', name: data.series[0]?.name, barMaxWidth: 40, data: [...boxes, whole] }],
  };
}

export interface Matrix {
  columns: string[];
  rows: { name: string; cells: (number | null)[]; total: number | null }[];
  /** Null if the values cannot be added together. */
  totals: (number | null)[] | null;
  largest: number;
}

/** Arranges grouped rows as a table, with one group down the side and the other across the top. */
export function matrix(page: ResultPage, options: WidgetOptions): Matrix {
  const number = (v: unknown) => (v === null || v === undefined ? null : Number(v));
  const columns = options.split ? [...new Set(page.rows.map((r) => text(r[1])))].sort((a, b) => a.localeCompare(b, undefined, { numeric: true })) : (options.y ?? []);
  const place = new Map(columns.map((c, i) => [c, i]));
  const byName = new Map<string, (number | null)[]>();
  for (const r of page.rows) {
    const cells = byName.get(text(r[0])) ?? new Array<number | null>(columns.length).fill(null);
    if (options.split) {
      cells[place.get(text(r[1])) ?? 0] = number(r[2]);
    } else {
      columns.forEach((_, i) => (cells[i] = number(r[i + 1])));
    }
    byName.set(text(r[0]), cells);
  }
  const adds = ['SUM', 'COUNT', undefined].includes(options.calculation);
  const sum = (values: (number | null)[]) => values.reduce((all: number, v) => all + (v ?? 0), 0);
  const rows = [...byName].map(([name, cells]) => ({ name, cells, total: adds && options.split ? sum(cells) : null }));
  if (options.order === 'largest') {
    rows.sort((a, b) => total(b.cells) - total(a.cells));
  }
  return {
    columns, rows, totals: adds ? columns.map((_, i) => sum(rows.map((r) => r.cells[i] ?? null))) : null,
    largest: Math.max(0, ...rows.flatMap((r) => r.cells.map((c) => Math.abs(c ?? 0)))),
  };
}
