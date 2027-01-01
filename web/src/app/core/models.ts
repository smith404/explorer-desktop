// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
export type Stage = 'DRAFT' | 'SANDBOX' | 'LIVE' | 'RETIRED' | 'CANCELLED';
export type Environment = 'SANDBOX' | 'LIVE';
export type StepType = 'SQL' | 'DAX' | 'STORAGE' | 'SCRIPT' | 'LIST' | 'DOCUMENT';
export type DocumentFormat = 'WORD' | 'EXCEL';
export type InputType = 'TEXT' | 'INTEGER' | 'DECIMAL' | 'DATE' | 'BOOLEAN' | 'TABLE';
export type ItemKind = 'TOOL' | 'LIST';
export type DataSourceType = 'SQLSERVER' | 'ANALYSIS_SERVICES' | 'STORAGE';

export interface Tool {
  id: string;
  kind: ItemKind;
  name: string;
  description: string;
  liveVersion: number | null;
}

export interface TableColumn {
  name: string;
  label: string | null;
  type: InputType;
  defaultValue: string | null;
  min: number | null;
  max: number | null;
}

export interface InputSpec {
  name: string;
  label: string | null;
  help: string | null;
  type: InputType;
  required: boolean;
  multiple: boolean;
  defaultValue: string | null;
  initial: 'FIRST' | 'LATEST' | 'ALL' | null;
  min: number | null;
  max: number | null;
  /** Shared list that values must come from. */
  list: string | null;
  /** For a list, the input that narrows it. For a table, the input that supplies its rows. */
  parent: string | null;
  columns: TableColumn[];
}

export type TableRow = { key: string } & Record<string, string | number | boolean | null>;
/** Single values are kept as text, whatever their type. */
export type InputValue = string | string[] | TableRow[];
export type InputValues = Record<string, InputValue>;

export interface ListItem {
  value: string;
  label: string | null;
  group: string | null;
}

export interface ListSpec {
  items: ListItem[];
  valueColumn: string | null;
  labelColumn: string | null;
  groupColumn: string | null;
  refreshHours: number | null;
}

export interface Choices {
  items: ListItem[];
  loading: boolean;
  problem: string | null;
}

export type WidgetType = 'INPUT' | 'RUN' | 'TEXT' | 'PANEL' | 'TABS' | 'GRID' | 'CHART' | 'FIGURE' | 'DOWNLOAD' | 'RESET' | 'LIMITS';
export type ChartKind = 'bar' | 'line' | 'area' | 'pie' | 'scatter' | 'waterfall' | 'treemap' | 'heatmap' | 'pivot';
export type Calculation = 'SUM' | 'AVERAGE' | 'MIN' | 'MAX' | 'COUNT' | 'DISTINCT';

/** Appearance settings. Each widget type uses only some of them. */
export interface WidgetOptions {
  text?: string;
  heading?: boolean;
  tabs?: string[];
  /** People can fold a section away, and it can start like that. */
  folds?: boolean;
  closed?: boolean;
  /** How a field looks. Buttons are radio buttons, or checkboxes if several can be chosen. */
  display?: 'slider' | 'stepper' | 'checkbox' | 'switch' | 'dropdown' | 'buttons' | 'segments' | 'area';
  /** Text in a coloured box, or a line. */
  look?: 'note' | 'warning' | 'line';
  kind?: ChartKind;
  x?: string;
  y?: string[];
  split?: string;
  calculation?: Calculation;
  stacked?: boolean;
  horizontal?: boolean;
  order?: 'x' | 'largest';
  column?: string;
  decimals?: number;
  /** The ends of the bar for a figure with a limit, and where it starts to warn. */
  low?: number;
  high?: number;
  alert?: number;
  prefix?: string;
  suffix?: string;
  /** What clicking a chart or grid does: limit the other results on the page, or fill in an input. */
  click?: 'filter' | 'input';
  /** The column of a grid that can be clicked. */
  clickColumn?: string;
  clickInput?: string;
  /** Run the tool as soon as the input is filled in. */
  clickRun?: boolean;
}

/** Keeps rows that have one of these values in a column. Null stands for no value. */
export interface Filter {
  column: string;
  values: (string | null)[];
}

/** Something that was clicked in a chart or grid. */
export interface Pick {
  picked: { column: string; value: string | null }[];
  /** Add to what was clicked before. */
  add: boolean;
}

export interface Widget {
  id: string;
  type: WidgetType;
  parent: string | null;
  tab: number;
  x: number;
  y: number;
  w: number;
  h: number;
  title: string | null;
  input: string | null;
  step: string | null;
  options: WidgetOptions;
}

export interface PageSpec {
  widgets: Widget[];
}

/** Everything needed to show a tool, without its queries. */
export interface ToolForm {
  tool: Tool;
  version: number;
  environment: Environment;
  inputs: InputSpec[];
  steps: string[];
  /** Those of the steps that make a document, and so have no rows. */
  documents: string[];
  page: PageSpec | null;
  /** False if nobody may hide a run of this tool from others. */
  privateRuns?: boolean;
  /** True if nobody can change results, so each run reads its data again. */
  lockedResults?: boolean;
  values: Record<string, unknown> | null;
}

export interface StepSpec {
  id: string;
  name: string | null;
  type: StepType;
  /** Name of a data source. */
  connection: string | null;
  code: string;
  format: 'CSV' | 'PARQUET' | 'JSON' | null;
  dependsOn: string[];
  /** The Word or Excel file that a document is made from. */
  template?: DocumentTemplate | null;
  /** What a PDF looks like, for a document without a template. */
  layout?: PdfLayout | null;
}

/** A place where a step uses a choice or an earlier result. */
export interface InputUse {
  step: string;
  name: string;
  /** Where it is in the step's text, or 0 if it is elsewhere, such as in a document. */
  line: number;
  /** The step copes with nothing being chosen. */
  guarded: boolean;
  /** It comes straight after a comparison, which takes one value. */
  compared: boolean;
}

/** What a step would send to its data source. */
export interface StepReview {
  stepId: string;
  query: string | null;
  problem: string | null;
  /** It cannot be made until earlier steps have run. */
  waiting: boolean;
}

export interface ToolReview {
  problems: string[];
  uses: InputUse[];
  /** One for each set of choices that was sent. The inputs are what a script receives. */
  cases: { problem: string | null; inputs: Record<string, unknown>; steps: StepReview[] }[];
}

export type PdfBlockType = 'HEADING' | 'SUBHEADING' | 'TEXT' | 'FIGURES' | 'TABLE' | 'CHART' | 'PAGE_BREAK';

export interface PdfLayout {
  paper: 'A4' | 'LETTER';
  landscape: boolean;
  /** Small text on every page. */
  header: string | null;
  footer: string | null;
  blocks: PdfBlock[];
}

/** One part of a PDF. */
export interface PdfBlock {
  type: PdfBlockType;
  /** The text itself, or the title of a table or chart. */
  text: string | null;
  step: string | null;
  /** What a table shows, or none for every column. */
  columns: PdfColumn[];
  figures: { label: string; text: string }[];
  chart: PdfChart | null;
}

export interface PdfColumn {
  name: string;
  label: string | null;
  format: string | null;
  total: boolean;
}

export interface PdfChart {
  kind: 'BAR' | 'LINE';
  x: string;
  y: string[];
  horizontal: boolean;
}

export interface DocumentTemplate {
  id: string;
  name: string;
}

/** A place in a template that is filled in. */
export interface TemplateField {
  text: string;
  place: string;
  problem: string | null;
}

/** The tool that a template is for, which need not be saved. */
export interface TemplateTool {
  definition: Definition;
  stepId: string;
  runId: string | null;
}

export interface Definition {
  schemaVersion: number;
  inputs: InputSpec[];
  steps: StepSpec[];
  page?: PageSpec | null;
  list?: ListSpec | null;
  limits?: LimitSpec[];
  /** False if nobody may hide a run from others. */
  privateRuns?: boolean | null;
  /** Every tool has this. Shared lists do not. */
  retention?: Retention | null;
}

/** How long the results of a tool are kept. */
export interface Retention {
  /** Counted from the end of a run. */
  days: number | null;
  /** True if nobody may change or delete results of runs in production before then. */
  locked: boolean;
}

/** Something that every run is checked against. Without `by`, the whole result gives one value. */
export interface LimitSpec {
  name: string;
  step: string;
  by: string | null;
  calculation: Calculation;
  column: string;
  rule: 'AT_MOST' | 'AT_LEAST';
  limit: number;
  /** From here on, a value is close to the limit. */
  warning: number | null;
}

/** From best to worst. */
export type LimitOutcome = 'PASSED' | 'WARNING' | 'UNKNOWN' | 'BREACHED';

export interface LimitResult {
  name: string;
  step: string;
  outcome: LimitOutcome;
  limit: number;
  rule: LimitSpec['rule'];
  breaches: number;
  warnings: number;
  worst: { group: string | null; value: string }[];
  problem: string | null;
}

export interface Note {
  kind: 'NOTE' | 'SIGNED_OFF' | 'SENT_BACK';
  body: string;
  author: string;
  writtenAt: string;
}

/** When a scenario runs by itself. */
export interface Schedule {
  days: string[];
  time: string;
  zone: string;
  until: string;
  /** True if only the owner sees these runs. */
  privateRuns?: boolean | null;
}

/** What is stored for a scenario. The choices are only those that differ from how the tool starts. */
export interface ScenarioContent {
  name: string;
  inputs: Record<string, unknown>;
  shared: boolean;
  schedule: Schedule | null;
}

export interface Scenario extends ScenarioContent {
  id: string;
  toolId: string;
  owner: string;
  nextRunAt: string | null;
  lastProblem: string | null;
  mine: boolean;
  canChange: boolean;
}

export interface ActivityEvent {
  id: number;
  occurredAt: string;
  /** The id from Entra ID, which stays the same when the name changes. */
  actorId: string;
  actor: string;
  action: string;
  subject: string;
  detail: string | null;
  runId: string | null;
}

export interface Usage {
  id: string;
  name: string;
  runs: number;
  people: number;
  failed: number;
  minutes: number | null;
  breached: number;
  lastRunAt: string | null;
}

export interface VersionSummary {
  version: number;
  stage: Stage;
  author: string;
  createdAt: string;
  promotedBy: string | null;
  promotedAt: string | null;
}

export interface Version {
  version: number;
  stage: Stage;
  revision: number;
  definition: Definition;
}

/** A query with its values written in, or why there is none. */
export interface QueryText {
  query: string | null;
  problem: string | null;
}
/** Something tools can read, as published by the functions. */
export interface DataSource {
  name: string;
  type: DataSourceType;
  description: string;
  sandbox: boolean;
  live: boolean;
  publishedAt: string;
}

export interface Run {
  id: string;
  toolId: string;
  toolName: string;
  version: number;
  environment: Environment;
  status: string;
  inputs: string;
  requestedBy: string;
  requestedAt: string;
  startedAt: string | null;
  finishedAt: string | null;
  /** How it did against the limits of the tool. */
  outcome?: LimitOutcome | null;
  scenario?: string | null;
  decision?: 'SIGNED_OFF' | 'SENT_BACK' | null;
  /** True if only the person who asked for it can find it. */
  privateRun?: boolean;
  /** When its results are deleted. Empty while it has not ended. */
  keepUntil?: string | null;
  /** True if nobody can change or delete the results before then. */
  resultsLocked?: boolean;
  resultsDeletedAt?: string | null;
}

export interface StepStatus {
  stepId: string;
  status: string;
  rowCount: number | null;
  byteCount: number | null;
  error: string | null;
  /** The technical reason, which only Tool Admins get. */
  errorDetail?: string | null;
  /** When the data was read, if an earlier result was used again. */
  reusedFrom?: string | null;
  /** True while its data source is busy with other queries. */
  waiting?: boolean;
}

export interface RunDetail {
  run: Run;
  /** Those of the steps that make a document. */
  documents: string[];
  steps: StepStatus[];
  canCancel: boolean;
  /** True if the user asked for this run and has not yet seen how it ended. */
  unseen?: boolean;
  limits?: LimitResult[];
  /** True if the user may sign it off or send it back. */
  canDecide?: boolean;
  /** True if the user asked for this run. */
  mine?: boolean;
  /** True if the user may hide it from others. */
  canBePrivate?: boolean;
  /** True if the tool wants results that nobody can change, but the storage account is not set up for it. */
  lockMissing?: boolean;
}

export interface Column {
  name: string;
  type: 'STRING' | 'LONG' | 'DOUBLE' | 'DECIMAL' | 'BOOLEAN' | 'DATE' | 'TIMESTAMP';
}

export interface ResultPage {
  columns: Column[];
  rows: (string | number | boolean | null)[][];
  total: number;
  /** Columns that were to be filtered, but that this result does not have. */
  ignored?: string[];
}

export interface ResultQuery {
  offset: number;
  limit: number;
  sort: string | null;
  descending: boolean;
  search: string;
  filters?: Filter[];
}

export type ContentKind = 'GUIDE' | 'ARTICLE' | 'QUESTIONS' | 'LINK' | 'TOUR';

/** Something found by searching. The link is a full address for another site, and otherwise a path in this application. */
export interface Hit {
  kind: ContentKind | ItemKind | 'PAGE';
  name: string;
  description: string;
  link: string;
}

export interface Content {
  title: string;
  description: string;
  keywords: string;
  /** Text of a guide or article, as HTML. */
  body: string;
  /** Address that a link leads to. */
  url: string;
  tour?: Tour | null;
  questions?: Questions | null;
}

/** Questions that lead to a result. The first step is where it starts. */
export interface Questions {
  steps: GuideStep[];
}

export interface GuideStep {
  id: string;
  type: 'QUESTION' | 'RESULT';
  title: string;
  /** HTML shown under the title. */
  text: string;
  /** More than one answer can be chosen. */
  several: boolean;
  answers: Answer[];
  /** The first rule that fits decides what comes next, before the chosen answer does. */
  rules: Rule[];
  /** Where to go when no rule fits and the answer does not say. */
  next: string | null;
}

export interface Answer {
  id: string;
  label: string;
  next: string | null;
}

export interface Rule {
  when: Condition[];
  next: string | null;
}

export interface Condition {
  question: string;
  answers: string[];
  match: 'ANY' | 'ALL' | 'NONE';
}

/** One message of a guided tour. */
export interface Stop {
  /** Path of the page it is shown on. */
  page: string;
  /** Tour id of the part of the page it points at, or empty for none. */
  target: string;
  title: string;
  /** What to say, as HTML. */
  text: string;
}

export interface Tour {
  /** Start it the first time someone opens the page of the first stop. */
  automatic: boolean;
  adminsOnly: boolean;
  stops: Stop[];
}

/** A published tour, and how far this person is through it. */
export interface TourSummary {
  id: string;
  name: string;
  page: string;
  automatic: boolean;
  /** The stop they last saw, or null if they have not started. */
  stop: number | null;
  finished: boolean;
}

export interface ContentSummary {
  id: string;
  kind: ContentKind;
  name: string;
  description: string;
  published: boolean;
  draft: boolean;
  changedBy: string;
  changedAt: string;
}

/** A published page that anyone can open. The address is set only for another site. */
export interface LibraryEntry {
  id: string;
  kind: ContentKind;
  name: string;
  description: string;
  url: string | null;
}

export interface ContentVersion {
  version: number;
  stage: Stage;
  author: string;
  changedAt: string;
}

/** What an import does, or did, with one item of a package. */
export interface Outcome {
  kind: ContentKind | ItemKind | null;
  name: string;
  id: string | null;
  action: 'CREATE' | 'NEW_DRAFT' | 'REPLACE_DRAFT' | 'UNCHANGED' | 'FAIL';
  version: number | null;
  revision: number | null;
  /** The draft here has changes that are not in the file. */
  overwrites: boolean;
  /** What stops the import. */
  errors: string[];
  /** What must be put right before the draft can be promoted or published. */
  problems: string[];
  notes: string[];
}

export interface PublishedContent {
  kind: ContentKind;
  content: Content;
  publishedAt: string;
}

export interface Edition {
  kind: ContentKind;
  version: number;
  revision: number;
  draft: boolean;
  published: boolean;
  content: Content;
  /** What stops it from being published. */
  problems: string[];
}
