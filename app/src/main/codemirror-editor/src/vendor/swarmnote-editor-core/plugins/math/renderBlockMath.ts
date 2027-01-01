/**
 * 块级数学公式渲染扩展（KardLeaf Math 优化版）
 *
 * - 同步导入 KaTeX 并配合 LRU HTML 缓存，消除块级公式挂载与滚动时的高度跳动和闪烁
 * - 点击块级公式时仅放置折叠光标并清理原生选区冻结态，彻底根治 Android WebView 闪动闪退
 */
import katex from 'katex';
import { syntaxTree } from '@codemirror/language';
import { setSourceRevealEnabled, sourceRevealEnabledField } from '../../core/facets';
import { shouldRebuildBlockDecorations } from '../../core/pluginUpdateHelper';
import {
  renderingSelection,
  selectionRenderingFrozen,
  setMouseSelecting,
  setNativeSelectionActive,
} from '../../core/mouseSelecting';
import {
  EditorSelection,
  type EditorState,
  type Extension,
  RangeSetBuilder,
  StateField,
} from '@codemirror/state';
import {
  Decoration,
  type DecorationSet,
  EditorView,
  WidgetType,
} from '@codemirror/view';
import 'katex/dist/katex.css';

const MAX_BLOCK_KATEX_CACHE = 300;
const blockKatexHtmlCache = new Map<string, string>();
let lastBlockMathTapMs = 0;

function renderBlockKaTeXCached(tex: string): string | null {
  const cached = blockKatexHtmlCache.get(tex);
  if (cached !== undefined) {
    blockKatexHtmlCache.delete(tex);
    blockKatexHtmlCache.set(tex, cached);
    return cached;
  }
  try {
    const html = katex.renderToString(tex, {
      displayMode: true,
      throwOnError: false,
      strict: 'ignore',
    });
    if (blockKatexHtmlCache.size >= MAX_BLOCK_KATEX_CACHE) {
      const oldestKey = blockKatexHtmlCache.keys().next().value;
      if (oldestKey !== undefined) {
        blockKatexHtmlCache.delete(oldestKey);
      }
    }
    blockKatexHtmlCache.set(tex, html);
    return html;
  } catch {
    return null;
  }
}

class BlockMathWidget extends WidgetType {
  constructor(
    private readonly tex: string,
    private readonly contentFrom: number,
    private readonly contentTo: number,
  ) {
    super();
  }

  eq(other: BlockMathWidget) {
    return (
      other.tex === this.tex &&
      other.contentFrom === this.contentFrom &&
      other.contentTo === this.contentTo
    );
  }

  toDOM(view: EditorView) {
    const card = document.createElement('div');
    card.className = 'cm-math-block-card';

    const formula = document.createElement('div');
    formula.className = 'cm-math-block';

    const renderedHtml = renderBlockKaTeXCached(this.tex);
    if (renderedHtml !== null) {
      formula.innerHTML = renderedHtml;
    } else {
      formula.textContent = this.tex;
      formula.classList.add('cm-math-error');
    }

    const editBtn = document.createElement('button');
    editBtn.className = 'cm-math-block-edit';
    editBtn.type = 'button';
    editBtn.title = '编辑源码';
    editBtn.innerHTML =
      '<svg xmlns="http://www.w3.org/2000/svg" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="m18 16 4-4-4-4"/><path d="m6 8-4 4 4 4"/><path d="m14.5 4-5 16"/></svg>';

    card.appendChild(formula);
    card.appendChild(editBtn);

    const enterSource = (event: Event) => {
      event.preventDefault();
      event.stopPropagation();
      const now = Date.now();
      if (now - lastBlockMathTapMs < 160) return;
      lastBlockMathTapMs = now;

      const docLen = view.state.doc.length;
      const safeTo = Math.min(Math.max(0, this.contentTo), docLen);
      view.dispatch({
        selection: EditorSelection.cursor(safeTo),
        effects: [
          setMouseSelecting.of(false),
          setNativeSelectionActive.of(false),
          setSourceRevealEnabled.of(true),
        ],
        scrollIntoView: true,
      });
      view.focus();
    };

    editBtn.addEventListener('pointerdown', enterSource);
    editBtn.addEventListener('mousedown', enterSource);
    card.addEventListener('pointerdown', enterSource);
    card.addEventListener('mousedown', enterSource);

    return card;
  }

  ignoreEvent(event: Event) {
    return event.type !== 'pointerdown' && event.type !== 'mousedown';
  }
}

function buildBlockMathDecorations(state: EditorState): DecorationSet {
  const builder = new RangeSetBuilder<Decoration>();
  const tree = syntaxTree(state);

  const sel = renderingSelection(state).main;
  const cursorLine = state.doc.lineAt(sel.head).number;

  tree.iterate({
    enter(node) {
      if (node.name !== 'BlockMath') return;

      const fromLine = state.doc.lineAt(node.from).number;
      const toLine = state.doc.lineAt(node.to).number;
      const selFromLine = state.doc.lineAt(sel.from).number;
      const selToLine = state.doc.lineAt(sel.to).number;

      const intersects = !selectionRenderingFrozen(state) && (
        (cursorLine >= fromLine && cursorLine <= toLine) ||
        (selFromLine <= toLine && selToLine >= fromLine));

      const text = state.sliceDoc(node.from, node.to);
      const startMatch = text.match(/^\$\$\s*/);
      const endMatch = text.match(/\s*\$\$$/);
      const startLen = startMatch?.[0].length ?? 2;
      const endLen = endMatch?.[0].length ?? 2;

      const contentFrom = node.from + startLen;
      const contentTo = Math.max(contentFrom, node.to - endLen);

      const inner = text.slice(startLen, text.length - endLen).trim();
      if (!inner) return;

      const widget = new BlockMathWidget(inner, contentFrom, contentTo);

      if (state.field(sourceRevealEnabledField) && intersects) {
        builder.add(node.to, node.to, Decoration.widget({ widget, block: true, side: 1 }));
      } else {
        builder.add(node.from, node.to, Decoration.replace({ widget, block: true }));
      }
    },
  });

  return builder.finish();
}

const blockMathField = StateField.define<DecorationSet>({
  create: (state) => buildBlockMathDecorations(state),
  update(prev, tr) {
    if (shouldRebuildBlockDecorations(tr)) {
      return buildBlockMathDecorations(tr.state);
    }
    return prev;
  },
  provide: (f) => EditorView.decorations.from(f),
});

const blockMathTheme = EditorView.theme({
  '.cm-math-block-card': {
    position: 'relative',
    border: '1px solid transparent',
    borderRadius: '6px',
    margin: '8px 0',
    padding: '10px 12px',
    cursor: 'pointer',
    contain: 'layout style',
    transition: 'border-color 0.12s ease, background-color 0.12s ease',
  },
  '.cm-math-block-card:hover': {
    borderColor: 'rgba(127, 127, 127, 0.25)',
    backgroundColor: 'rgba(127, 127, 127, 0.04)',
  },
  '.cm-math-block': {
    textAlign: 'center',
    overflowX: 'auto',
  },
  '.cm-math-block-edit': {
    position: 'absolute',
    top: '6px',
    right: '8px',
    border: 'none',
    background: 'transparent',
    cursor: 'pointer',
    color: 'rgba(127, 127, 127, 0.7)',
    padding: '4px',
    borderRadius: '4px',
    opacity: '0',
    transition: 'opacity 0.12s ease, background-color 0.12s ease',
    display: 'inline-flex',
    alignItems: 'center',
    justifyContent: 'center',
    lineHeight: '0',
  },
  '.cm-math-block-card:hover .cm-math-block-edit': {
    opacity: '1',
  },
  '.cm-math-block-edit:hover': {
    backgroundColor: 'rgba(127, 127, 127, 0.15)',
  },
  '.cm-math-error': {
    color: 'rgba(200, 60, 60, 0.85)',
    fontStyle: 'italic',
    fontFamily: 'monospace',
    fontSize: '0.9em',
  },
});

export function createBlockMathExtension(): Extension {
  return [blockMathField, blockMathTheme];
}
