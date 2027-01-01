// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { HttpClient, HttpErrorResponse, HttpParameterCodec, HttpParams } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import {
  ActivityEvent, Choices, Content, ContentKind, ContentSummary, ContentVersion, DataSource, Definition, DocumentFormat, Edition, Environment, Filter, Hit, InputValues, ItemKind, LibraryEntry, Note, Outcome, PublishedContent, QueryText, ResultPage, ResultQuery, Run, RunDetail, Scenario, ScenarioContent, Stage, TemplateField, TemplateTool, Tool, ToolForm, ToolReview, TourSummary, Usage, Version, VersionSummary,
} from './models';

/** Angular leaves characters such as + unencoded, but column names can contain them. */
const STRICT: HttpParameterCodec = {
  encodeKey: encodeURIComponent, encodeValue: encodeURIComponent, decodeKey: decodeURIComponent, decodeValue: decodeURIComponent,
};

/** Calls the server. */
@Injectable({ providedIn: 'root' })
export class Api {
  private readonly http = inject(HttpClient);

  tools(kind: ItemKind = 'TOOL'): Promise<Tool[]> {
    return firstValueFrom(this.http.get<Tool[]>('/api/tools', { params: { kind } }));
  }

  tool(id: string): Promise<Tool> {
    return firstValueFrom(this.http.get<Tool>(`/api/tools/${id}`));
  }

  form(id: string): Promise<ToolForm> {
    return firstValueFrom(this.http.get<ToolForm>(`/api/tools/${id}/form`));
  }

  /** The interface and inputs an earlier run used. */
  runForm(runId: string): Promise<ToolForm> {
    return firstValueFrom(this.http.get<ToolForm>(`/api/runs/${runId}/form`));
  }

  choices(name: string, environment: Environment): Promise<Choices> {
    return firstValueFrom(this.http.get<Choices>('/api/lists/choices', { params: { name, environment } }));
  }

  createTool(name: string, description: string, kind: ItemKind = 'TOOL'): Promise<{ id: string }> {
    return firstValueFrom(this.http.post<{ id: string }>('/api/tools', { kind, name, description }));
  }

  versions(id: string): Promise<VersionSummary[]> {
    return firstValueFrom(this.http.get<VersionSummary[]>(`/api/tools/${id}/versions`));
  }

  version(id: string, version: number): Promise<Version> {
    return firstValueFrom(this.http.get<Version>(`/api/tools/${id}/versions/${version}`));
  }

  newDraft(id: string, from: number): Promise<Version> {
    return firstValueFrom(this.http.post<Version>(`/api/tools/${id}/versions`, { from }));
  }

  saveDraft(id: string, version: Version, definition: Definition): Promise<{ revision: number; problems: string[] }> {
    return firstValueFrom(this.http.put<{ revision: number; problems: string[] }>(
      `/api/tools/${id}/versions/${version.version}`, { revision: version.revision, definition }));
  }

  async cancelVersion(id: string, version: number): Promise<void> {
    await firstValueFrom(this.http.post(`/api/tools/${id}/versions/${version}/cancellation`, null));
  }

  async promote(id: string, version: number, target: Stage): Promise<void> {
    await firstValueFrom(this.http.post(`/api/tools/${id}/versions/${version}/promotion`, { target }));
  }

  dataSources(): Promise<DataSource[]> {
    return firstValueFrom(this.http.get<DataSource[]>('/api/data-sources'));
  }

  startRun(toolId: string, version: number | null, inputs: Record<string, unknown>, reuse = false, scenario: string | null = null, privateRun = false): Promise<{ id: string }> {
    return firstValueFrom(this.http.post<{ id: string }>('/api/runs', { toolId, version, inputs, reuse, scenario, privateRun }));
  }

  notes(runId: string): Promise<Note[]> {
    return firstValueFrom(this.http.get<Note[]>(`/api/runs/${runId}/notes`));
  }

  async writeNote(runId: string, kind: Note['kind'], body: string): Promise<void> {
    await firstValueFrom(this.http.post(`/api/runs/${runId}/notes`, { kind, body }));
  }

  scenarios(toolId: string): Promise<Scenario[]> {
    return firstValueFrom(this.http.get<Scenario[]>(`/api/tools/${toolId}/scenarios`));
  }

  createScenario(toolId: string, scenario: ScenarioContent): Promise<{ id: string }> {
    return firstValueFrom(this.http.post<{ id: string }>(`/api/tools/${toolId}/scenarios`, scenario));
  }

  async changeScenario(id: string, scenario: ScenarioContent): Promise<void> {
    await firstValueFrom(this.http.put(`/api/scenarios/${id}`, scenario));
  }

  async deleteScenario(id: string): Promise<void> {
    await firstValueFrom(this.http.delete(`/api/scenarios/${id}`));
  }

  /** What people did in a period, newest first. */
  activity(from: string, to: string, find: string): Promise<ActivityEvent[]> {
    return firstValueFrom(this.http.get<ActivityEvent[]>('/api/activity', { params: new HttpParams({ encoder: STRICT }).set('from', from).set('to', to).set('find', find) }));
  }

  usage(days: number): Promise<Usage[]> {
    return firstValueFrom(this.http.get<Usage[]>('/api/activity/tools', { params: { days } }));
  }

  /** The newest runs that the user can find, or only their own. */
  runs(toolId?: string, mine = false): Promise<Run[]> {
    return firstValueFrom(this.http.get<Run[]>('/api/runs', { params: { ...(toolId ? { toolId } : {}), ...(mine ? { mine } : {}) } }));
  }

  run(id: string): Promise<RunDetail> {
    return firstValueFrom(this.http.get<RunDetail>(`/api/runs/${id}`));
  }

  /** Hides the user's own run from others, or shows it again. */
  async setPrivate(runId: string, privateRun: boolean): Promise<void> {
    await firstValueFrom(this.http.put(`/api/runs/${runId}/visibility`, { privateRun }));
  }

  /** The user's own runs that are in progress, or that ended since they last looked. */
  waitingRuns(): Promise<Run[]> {
    return firstValueFrom(this.http.get<Run[]>('/api/runs/waiting'));
  }

  /** The user's own newest results of a tool, or the run that is making them. */
  latestRun(toolId: string): Promise<Run | null> {
    return firstValueFrom(this.http.get<Run | null>('/api/runs/latest', { params: { toolId } }));
  }

  /** Notes that the user has seen how a run ended, or how all of them did. */
  async markSeen(id?: string): Promise<void> {
    await firstValueFrom(this.http.post(id ? `/api/runs/${id}/seen` : '/api/runs/seen', null));
  }

  search(text: string): Promise<Hit[]> {
    return firstValueFrom(this.http.get<Hit[]>('/api/search', { params: new HttpParams({ encoder: STRICT }).set('q', text) }));
  }

  contents(): Promise<ContentSummary[]> {
    return firstValueFrom(this.http.get<ContentSummary[]>('/api/content'));
  }

  content(id: string): Promise<PublishedContent> {
    return firstValueFrom(this.http.get<PublishedContent>(`/api/content/${id}`));
  }

  tours(): Promise<TourSummary[]> {
    return firstValueFrom(this.http.get<TourSummary[]>('/api/tours'));
  }

  async tourProgress(id: string, stop: number, finished: boolean): Promise<void> {
    await firstValueFrom(this.http.put(`/api/tours/${id}/progress`, { stop, finished }));
  }

  createContent(kind: ContentKind, title: string): Promise<{ id: string }> {
    return firstValueFrom(this.http.post<{ id: string }>('/api/content', { kind, title }));
  }

  /** The newest version of a page, published or not. */
  edition(id: string): Promise<Edition> {
    return firstValueFrom(this.http.get<Edition>(`/api/content/${id}/draft`));
  }

  saveContent(id: string, { version, revision }: Edition, content: Content): Promise<Edition> {
    return firstValueFrom(this.http.put<Edition>(`/api/content/${id}/draft`, { version, revision, content }));
  }

  async publishContent(id: string, { version, revision }: Edition): Promise<void> {
    await firstValueFrom(this.http.post(`/api/content/${id}/publication`, { version, revision }));
  }

  async unpublishContent(id: string): Promise<void> {
    await firstValueFrom(this.http.delete(`/api/content/${id}/publication`));
  }

  async deleteContent(id: string): Promise<void> {
    await firstValueFrom(this.http.delete(`/api/content/${id}`));
  }

  /** Everything that is published for the user to read. */
  library(): Promise<LibraryEntry[]> {
    return firstValueFrom(this.http.get<LibraryEntry[]>('/api/content/library'));
  }

  contentVersions(id: string): Promise<ContentVersion[]> {
    return firstValueFrom(this.http.get<ContentVersion[]>(`/api/content/${id}/versions`));
  }

  contentVersion(id: string, version: number): Promise<Content> {
    return firstValueFrom(this.http.get<Content>(`/api/content/${id}/versions/${version}`));
  }

  image(id: string): Promise<Blob> {
    return firstValueFrom(this.http.get(`/api/images/${id}`, { responseType: 'blob' }));
  }

  addImage(data: Blob): Promise<{ id: string }> {
    return firstValueFrom(this.http.post<{ id: string }>('/api/images', data, { headers: { 'Content-Type': data.type } }));
  }

  /** A package file with these items, optionally with the shared lists that tools use. */
  exportPackage(ids: string[], lists: boolean, version?: number): Promise<string> {
    const params = { id: ids, lists, ...(version ? { version } : {}) };
    return firstValueFrom(this.http.get('/api/packages', { params, responseType: 'text' }));
  }

  /** Says what an import would do. */
  checkPackage(file: string): Promise<Outcome[]> {
    return firstValueFrom(this.http.post<Outcome[]>('/api/packages/check', file, { headers: { 'Content-Type': 'application/json' } }));
  }

  importPackage(file: string, overwrite: boolean): Promise<Outcome[]> {
    return firstValueFrom(this.http.post<Outcome[]>('/api/packages', file, { params: { overwrite }, headers: { 'Content-Type': 'application/json' } }));
  }

  /** What an AI coding agent, or a person, needs to write a package file. */
  packageHelp(part: 'instructions' | 'schema'): Promise<string> {
    return firstValueFrom(this.http.get(`/api/packages/${part}`, { responseType: 'text' }));
  }

  /** What a step sent to its data source. */
  ranQuery(runId: string, stepId: string): Promise<QueryText> {
    return firstValueFrom(this.http.get<QueryText>(`/api/runs/${runId}/steps/${stepId}/query`));
  }

  /** The query a step would run, without running it. */
  previewQuery(definition: Definition, stepId: string, inputs: InputValues, runId: string | null): Promise<QueryText> {
    return firstValueFrom(this.http.post<QueryText>('/api/runs/query-preview', { definition, stepId, inputs, runId }));
  }

  /** Checks a tool that need not be saved: what is wrong, where choices are used, and the queries that each set of choices makes. */
  review(definition: Definition, cases: InputValues[], runId: string | null): Promise<ToolReview> {
    return firstValueFrom(this.http.post<ToolReview>('/api/runs/review', { definition, cases, runId }));
  }

  async cancelRun(id: string): Promise<void> {
    await firstValueFrom(this.http.post(`/api/runs/${id}/cancellation`, null));
  }

  rows(runId: string, stepId: string, query: ResultQuery): Promise<ResultPage> {
    const params = matching(query).set('offset', query.offset).set('limit', query.limit);
    return firstValueFrom(this.http.get<ResultPage>(`/api/runs/${runId}/steps/${stepId}/rows`, { params }));
  }

  /** A result as a file, with the search, filters and order that are on the screen. */
  async exportResult(runId: string, stepId: string, format: 'XLSX' | 'CSV', query: ResultQuery): Promise<Blob> {
    try {
      return await firstValueFrom(this.http.get(`/api/runs/${runId}/steps/${stepId}/export`, { params: matching(query).set('format', format), responseType: 'blob' }));
    } catch (e) {
      throw e instanceof HttpErrorResponse && e.error instanceof Blob ? await explained(e, e.error) : e;
    }
  }

  /** The document that a step made, with the name it was given. */
  async document(runId: string, stepId: string): Promise<{ name: string; data: Blob }> {
    try {
      const response = await firstValueFrom(this.http.get(`/api/runs/${runId}/steps/${stepId}/document`, { responseType: 'blob', observe: 'response' }));
      const name = /filename\*=UTF-8''([^;]+)/.exec(response.headers.get('Content-Disposition') ?? '')?.[1];
      return { name: name ? decodeURIComponent(name) : stepId, data: response.body ?? new Blob() };
    } catch (e) {
      throw e instanceof HttpErrorResponse && e.error instanceof Blob ? await explained(e, e.error) : e;
    }
  }

  /** Stores a Word or Excel file. The names are the inputs and steps that it reads. */
  addTemplate(file: Blob): Promise<{ id: string; format: DocumentFormat; names: string[] }> {
    return firstValueFrom(this.http.post<{ id: string; format: DocumentFormat; names: string[] }>('/api/templates', file, { headers: { 'Content-Type': 'application/octet-stream' } }));
  }

  template(id: string): Promise<Blob> {
    return firstValueFrom(this.http.get(`/api/templates/${id}/file`, { responseType: 'blob' }));
  }

  templateFields(id: string, tool: TemplateTool): Promise<TemplateField[]> {
    return firstValueFrom(this.http.post<TemplateField[]>(`/api/templates/${id}/fields`, tool));
  }

  /** A file with every field in it, to start from. */
  starterTemplate(format: DocumentFormat, tool: TemplateTool): Promise<Blob> {
    return firstValueFrom(this.http.post('/api/templates/starter', tool, { params: { format }, responseType: 'blob' }));
  }

  /** How a step's result differs from the one in an earlier run. */
  changes(runId: string, stepId: string, since: string, by: string[], measures: string[], unchanged: boolean): Promise<ResultPage> {
    let params = new HttpParams({ encoder: STRICT }).set('since', since).set('unchanged', unchanged);
    by.forEach((column) => (params = params.append('by', column)));
    measures.forEach((measure) => (params = params.append('measure', measure)));
    return firstValueFrom(this.http.get<ResultPage>(`/api/runs/${runId}/steps/${stepId}/changes`, { params }));
  }

  /** Calculates over a whole result. Each measure is a function and column, such as SUM:amount. */
  summary(runId: string, stepId: string, by: string[], measures: string[], filters: Filter[] = []): Promise<ResultPage> {
    let params = new HttpParams({ encoder: STRICT });
    by.forEach((column) => (params = params.append('by', column)));
    measures.forEach((measure) => (params = params.append('measure', measure)));
    params = withFilters(params, filters);
    return firstValueFrom(this.http.get<ResultPage>(`/api/runs/${runId}/steps/${stepId}/summary`, { params }));
  }
}

const withFilters = (params: HttpParams, filters: Filter[] = []): HttpParams =>
  filters.reduce((all, { column, values }) => all.append('filter', JSON.stringify({ column, values })), params);

/** The search, filters and order of a query. */
function matching(query: ResultQuery): HttpParams {
  let params = new HttpParams({ encoder: STRICT });
  if (query.sort) {
    params = params.set('sort', query.sort).set('descending', query.descending);
  }
  if (query.search) {
    params = params.set('search', query.search);
  }
  return withFilters(params, query.filters);
}

/** Reads the explanation of an error that arrived where a file was expected. */
async function explained(error: HttpErrorResponse, body: Blob): Promise<HttpErrorResponse> {
  let detail: unknown = null;
  try {
    detail = JSON.parse(await body.text());
  } catch {
    // Not from this server, so there is no explanation.
  }
  return new HttpErrorResponse({ error: detail, status: error.status, headers: error.headers, url: error.url ?? undefined });
}

/** The server's explanation if it gave one, otherwise a general message. */
export function errorText(error: unknown): string {
  if (error instanceof HttpErrorResponse) {
    const detail = (error.error as { detail?: string } | null)?.detail;
    return detail ?? (error.status === 0 ? 'The server could not be reached' : 'Something went wrong. Please try again.');
  }
  return error instanceof Error ? error.message : 'Something went wrong. Please try again.';
}
