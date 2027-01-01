// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
import { afterNextRender, Component, DestroyRef, effect, ElementRef, inject, input, output, signal, untracked, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ChainedCommands, Editor } from '@tiptap/core';
import { errorText } from '../core/api';
import { Images } from '../shared/images';
import { CALLOUTS, extensions, SIZES } from './extensions';
import { Link, LinkPicker } from './link-picker';

interface Tool {
  label: string;
  hint: string;
  /** Name of the part of the text that this button makes. */
  active?: string;
  run: (chain: ChainedCommands) => ChainedCommands;
  style?: string;
  /** Left out where there is little room. */
  long?: boolean;
}

const TOOLS: Tool[] = [
  { label: 'B', hint: 'Bold (Ctrl+B)', active: 'bold', style: 'bold', run: (c) => c.toggleBold() },
  { label: 'I', hint: 'Italic (Ctrl+I)', active: 'italic', style: 'italic', run: (c) => c.toggleItalic() },
  { label: 'U', hint: 'Underline (Ctrl+U)', active: 'underline', style: 'underline', run: (c) => c.toggleUnderline() },
  { label: 'Highlight', hint: 'Highlight', active: 'highlight', run: (c) => c.toggleHighlight(), long: true },
  { label: '• List', hint: 'Bulleted list', active: 'bulletList', run: (c) => c.toggleBulletList() },
  { label: '1. Steps', hint: 'Numbered steps', active: 'orderedList', run: (c) => c.toggleOrderedList() },
  { label: 'Box', hint: 'Coloured box for a note, tip or warning', active: 'callout', run: (c) => c.toggleWrap('callout') },
  { label: 'Quote', hint: 'Quote', active: 'blockquote', run: (c) => c.toggleBlockquote(), long: true },
  { label: 'Code', hint: 'Code, such as a query', active: 'codeBlock', run: (c) => c.toggleCodeBlock(), long: true },
  { label: 'Table', hint: 'Insert a table', run: (c) => c.insertTable({ rows: 3, cols: 3, withHeaderRow: true }), long: true },
  { label: 'Fold-out', hint: 'Part that opens when it is clicked', active: 'details', run: (c) => c.setDetails(), long: true },
  { label: 'Line', hint: 'Line across the page', run: (c) => c.setHorizontalRule(), long: true },
];
const TABLE_TOOLS: Tool[] = [
  { label: 'Add row', hint: 'Add a row below', run: (c) => c.addRowAfter() },
  { label: 'Add column', hint: 'Add a column to the right', run: (c) => c.addColumnAfter() },
  { label: 'Remove row', hint: 'Remove this row', run: (c) => c.deleteRow() },
  { label: 'Remove column', hint: 'Remove this column', run: (c) => c.deleteColumn() },
  { label: 'Remove table', hint: 'Remove the whole table', run: (c) => c.deleteTable() },
];
/** Lines between paragraphs make the text easier to edit elsewhere. Between words they would show as spaces. */
const BLOCK_END = /(<\/(?:p|h2|h3|ul|ol|li|div|blockquote|table|tr|th|td|pre|details|summary)>)(?=<)/g;

/** Edits a text as it will look. Pictures can be pasted or dropped in. */
@Component({
  selector: 'app-rich-text',
  imports: [FormsModule, LinkPicker],
  template: `
    <div class="frame">
      <div class="bars">
      <div class="tools" role="toolbar" [attr.aria-label]="label() + ': formatting'">
        @if (!source()) {
          @if (!compact()) {
            <select aria-label="Style" [value]="style()" (change)="setStyle($any($event.target).value)">
              <option value="0">Normal text</option><option value="2">Heading</option><option value="3">Smaller heading</option>
            </select>
          }
          @for (tool of tools(); track tool.label) {
            <button type="button" [title]="tool.hint" [class]="tool.style" [attr.aria-label]="tool.hint" [attr.aria-pressed]="tool.active ? active(tool.active) : null" (click)="use(tool)">{{ tool.label }}</button>
          }
          <button type="button" title="Link to a tool, page or website" [attr.aria-pressed]="active('link')" (click)="linking.set(!linking())">Link</button>
          <button type="button" title="Insert a picture. You can also paste or drop one." [disabled]="uploading()" (click)="file.click()">{{ uploading() ? 'Adding…' : 'Picture' }}</button>
          <input #file type="file" hidden accept="image/png,image/jpeg,image/gif,image/webp" (change)="add($any(file.files)); file.value = ''" />
          <button type="button" title="Undo (Ctrl+Z)" [disabled]="!can('undo')" (click)="run('undo')">Undo</button>
          <button type="button" title="Redo (Ctrl+Y)" [disabled]="!can('redo')" (click)="run('redo')">Redo</button>
        }
        @if (!compact()) { <button type="button" class="last" [attr.aria-pressed]="source()" (click)="source.set(!source())">{{ source() ? 'Back to the page' : 'HTML' }}</button> }
      </div>
      @if (linking()) { <app-link-picker [href]="href()" (chosen)="link($event)" (removed)="unlink()" (closed)="linking.set(false)" /> }
      @if (!source() && active('table')) {
        <div class="tools" role="toolbar" aria-label="Table">@for (tool of tableTools; track tool.label) { <button type="button" [title]="tool.hint" (click)="use(tool)">{{ tool.label }}</button> }</div>
      }
      @if (!source() && active('callout')) {
        <div class="tools" role="toolbar" aria-label="Box"><span>Box:</span>
          @for (kind of callouts; track kind) { <button type="button" [attr.aria-pressed]="attribute('callout', 'kind') === kind" (click)="change('callout', { kind })">{{ kind }}</button> }</div>
      }
      @if (!source() && active('picture')) {
        <div class="tools" role="toolbar" aria-label="Picture"><span>Picture:</span>
          @for (size of sizes; track size) { <button type="button" [attr.aria-pressed]="attribute('picture', 'size') === size" (click)="change('picture', { size })">{{ size || 'full width' }}</button> }
          <label>Says what it shows, for people who cannot see it <input [value]="attribute('picture', 'alt')" (change)="change('picture', { alt: $any($event.target).value })" /></label></div>
      }
      </div>
      @if (problem()) { <p class="error" role="alert">{{ problem() }}</p> }
      @if (source()) { <textarea [attr.aria-label]="label() + ' as HTML'" rows="24" [ngModel]="value()" (ngModelChange)="typed($event)"></textarea> }
      <div #page class="page" [class.compact]="compact()" [hidden]="source()"></div>
    </div>
  `,
  styles: `
    .frame { border: 1px solid var(--mat-sys-outline); border-radius: 8px; background: var(--mat-sys-surface-container-lowest); }
    .frame:focus-within { border-color: var(--mat-sys-primary); }
    .bars { position: sticky; top: 0; z-index: 1; } .tools { display: flex; flex-wrap: wrap; align-items: center; gap: 2px; padding: 6px; border-bottom: 1px solid var(--mat-sys-outline-variant); border-radius: 8px 8px 0 0; background: var(--mat-sys-surface-container-low); }
    .tools button, .tools select { min-width: 32px; height: 32px; padding: 0 8px; border: 0; border-radius: 6px; background: none; color: inherit; font: var(--mat-sys-label-large); cursor: pointer; }
    .tools option { color: CanvasText; background: Canvas; }
    .tools button:hover:not(:disabled), .tools select:hover { background: var(--mat-sys-surface-container-high); }
    .tools button[aria-pressed='true'] { background: var(--mat-sys-secondary-container); color: var(--mat-sys-on-secondary-container); }
    .tools button:disabled { opacity: 0.4; cursor: default; }
    .tools .bold { font-weight: 800; } .tools .italic { font-style: italic; } .tools .underline { text-decoration: underline; } .tools .last { margin-left: auto; }
    label { display: flex; flex: 1; align-items: center; gap: 8px; margin-left: 8px; } label input { flex: 1; padding: 4px 8px; }
    .error { margin: 8px 16px; }
    textarea { display: block; box-sizing: border-box; width: 100%; padding: 16px; border: 0; background: none; color: inherit; font: 13px/20px ui-monospace, monospace; resize: vertical; }
    .page ::ng-deep .ProseMirror { min-height: 420px; padding: 8px 24px 24px; outline: none; }
    .page.compact ::ng-deep .ProseMirror { min-height: 72px; padding: 4px 16px; }
    .page ::ng-deep {
      .ProseMirror-selectednode { outline: 2px solid var(--mat-sys-primary); }
      .selectedCell { background: var(--mat-sys-secondary-container); }
      [data-type='details'] > button { display: none; }
      [data-type='detailsContent'][hidden] { display: block; }
      .ProseMirror-gapcursor::after { content: ''; display: block; width: 20px; border-top: 1px solid currentColor; }
    }
  `,
})
export class RichText {
  private readonly images = inject(Images);
  private readonly page = viewChild.required<ElementRef<HTMLElement>>('page');
  readonly value = input.required<string>();
  /** What the text is, for screen readers. */
  readonly label = input('Text');
  readonly compact = input(false);
  readonly changed = output<string>();
  protected readonly source = signal(false);
  protected readonly linking = signal(false);
  protected readonly uploading = signal(false);
  protected readonly problem = signal('');
  protected readonly tableTools = TABLE_TOOLS;
  protected readonly callouts = CALLOUTS;
  protected readonly sizes = ['', ...SIZES];
  /** Goes up whenever the text or the cursor changes, so that the buttons follow. */
  private readonly moved = signal(0);
  private readonly editor = signal<Editor | undefined>(undefined);
  private sent?: string;

  constructor() {
    afterNextRender(() => this.editor.set(this.create()));
    effect(() => {
      const value = this.value();
      const editor = this.editor();
      if (editor && value !== this.sent) {
        this.sent = value;
        // Undo must not go back to before the text was there.
        untracked(() => editor.chain().setMeta('addToHistory', false).setContent(RichText.editable(value), { emitUpdate: false }).setTextSelection(0).run());
      }
    });
    inject(DestroyRef).onDestroy(() => this.editor()?.destroy());
  }

  /** Large headings belong to the title of the page. */
  private static editable(text: string): string {
    return text.replace(/<(\/?)h1\b/gi, '<$1h2');
  }

  private create(): Editor {
    return new Editor({
      element: this.page().nativeElement,
      extensions: extensions((id) => this.images.load(id)),
      editorProps: {
        attributes: { class: 'rich', role: 'textbox', 'aria-multiline': 'true', 'aria-label': this.label() },
        handlePaste: (_, event) => this.add(event.clipboardData?.files),
        handleDrop: (_, event) => this.add(event.dataTransfer?.files),
      },
      onTransaction: () => this.moved.update((n) => n + 1),
      onUpdate: ({ editor }) => {
        this.sent = editor.isEmpty ? '' : editor.getHTML().replaceAll(' colspan="1" rowspan="1"', '').replace(BLOCK_END, '$1\n');
        this.changed.emit(this.sent);
      },
    });
  }

  protected tools(): Tool[] {
    return this.compact() ? TOOLS.filter((t) => !t.long) : TOOLS;
  }

  protected typed(html: string): void {
    this.changed.emit(html);
  }

  protected active(name: string): boolean {
    this.moved();
    return this.editor()?.isActive(name) ?? false;
  }

  protected attribute(name: string, key: string): string {
    this.moved();
    return this.editor()?.getAttributes(name)[key] ?? '';
  }

  protected href(): string {
    return this.attribute('link', 'href');
  }

  protected style(): string {
    this.moved();
    return [2, 3].find((level) => this.editor()?.isActive('heading', { level }))?.toString() ?? '0';
  }

  protected setStyle(level: string): void {
    const chain = this.editor()?.chain().focus();
    (level === '0' ? chain?.setParagraph() : chain?.setHeading({ level: level === '2' ? 2 : 3 }))?.run();
  }

  protected use(tool: Tool): void {
    const editor = this.editor();
    if (editor) {
      tool.run(editor.chain().focus()).run();
    }
  }

  protected can(command: 'undo' | 'redo'): boolean {
    this.moved();
    return this.editor()?.can()[command]() ?? false;
  }

  protected run(command: 'undo' | 'redo'): void {
    this.editor()?.chain().focus()[command]().run();
  }

  protected change(name: string, attributes: object): void {
    this.editor()?.chain().focus().updateAttributes(name, attributes).run();
  }

  protected link({ href, text, button }: Link): void {
    const editor = this.editor();
    const attributes = { href, class: button ? 'button' : null };
    if (editor?.state.selection.empty && !editor.isActive('link')) {
      editor.chain().focus().insertContent({ type: 'text', text, marks: [{ type: 'link', attrs: attributes }] }).run();
    } else {
      editor?.chain().focus().extendMarkRange('link').setLink(attributes).run();
    }
    this.linking.set(false);
  }

  protected unlink(): void {
    this.editor()?.chain().focus().extendMarkRange('link').unsetLink().run();
    this.linking.set(false);
  }

  /** Returns true if there are files, which the browser should then leave alone. */
  protected add(files: FileList | undefined | null): boolean {
    const pictures = [...(files ?? [])].filter((f) => f.type.startsWith('image/'));
    if (pictures.length) {
      void this.upload(pictures);
    }
    return pictures.length > 0;
  }

  private async upload(pictures: File[]): Promise<void> {
    this.uploading.set(true);
    this.problem.set('');
    try {
      for (const picture of pictures) {
        const id = await this.images.add(picture);
        this.editor()?.chain().focus().insertContent({ type: 'picture', attrs: { src: `image:${id}` } }).run();
      }
    } catch (e) {
      this.problem.set(errorText(e));
    } finally {
      this.uploading.set(false);
    }
  }
}
