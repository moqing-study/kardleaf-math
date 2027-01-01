/**
 * 数学公式渲染扩展（KardLeaf Math 优化版）
 *
 * **优化要点：**
 * - 同步导入 KaTeX 并配合 LRU HTML 缓存，彻底消除异步渲染引起的公式闪烁与高度跳动
 * - 点击行内公式时仅放置折叠光标（不创建非空选区），并同步清理原生选区冻结态，
 *   彻底根治 Android WebView 下「点到公式无限循环闪动、跳动、闪退」的问题
 */
import katex from 'katex';
import { EditorSelection, type EditorState } from '@codemirror/state';
import { EditorView, WidgetType } from '@codemirror/view';
import type { SyntaxNodeRef } from '@lezer/common';
import type { InlineRenderingSpec, RevealStrategy } from './types';
import { setSourceRevealEnabled } from '../../core/facets';
import { setMouseSelecting, setNativeSelectionActive } from '../../core/mouseSelecting';

const MAX_INLINE_KATEX_CACHE = 500;
const inlineKatexHtmlCache = new Map<string, string>();
let lastInlineMathTapMs = 0;

function renderInlineKaTeXCached(tex: string): string | null {
  const cached = inlineKatexHtmlCache.get(tex);
  if (cached !== undefined) {
    inlineKatexHtmlCache.delete(tex);
    inlineKatexHtmlCache.set(tex, cached);
    return cached;
  }
  try {
    const html = katex.renderToString(tex, {
      displayMode: false,
      throwOnError: false,
      strict: 'ignore',
    });
    if (inlineKatexHtmlCache.size >= MAX_INLINE_KATEX_CACHE) {
      const oldestKey = inlineKatexHtmlCache.keys().next().value;
      if (oldestKey !== undefined) {
        inlineKatexHtmlCache.delete(oldestKey);
      }
    }
    inlineKatexHtmlCache.set(tex, html);
    return html;
  } catch {
    return null;
  }
}

class MathWidget extends WidgetType {
  constructor(
    private readonly tex: string,
    private readonly nodeFrom: number,
    private readonly nodeTo: number,
  ) {
    super();
  }

  eq(other: MathWidget) {
    return (
      this.tex === other.tex &&
      this.nodeFrom === other.nodeFrom &&
      this.nodeTo === other.nodeTo
    );
  }

  toDOM(view: EditorView) {
    const container = document.createElement('span');
    container.className = 'cm-math-inline';
    container.setAttribute('data-math-inline', 'true');

    const renderedHtml = renderInlineKaTeXCached(this.tex);
    if (renderedHtml !== null) {
      container.innerHTML = renderedHtml;
    } else {
      container.textContent = this.tex;
      container.classList.add('cm-math-error');
    }

    const revealSourceAtCursor = (event: Event) => {
      event.preventDefault();
      event.stopPropagation();
      const now = Date.now();
      if (now - lastInlineMathTapMs < 160) return;
      lastInlineMathTapMs = now;

      const docLen = view.state.doc.length;
      const safeFrom = Math.min(Math.max(0, this.nodeFrom + 1), docLen);
      const safeTo = Math.min(Math.max(safeFrom, this.nodeTo - 1), docLen);
      // 仅放置折叠光标（避免非空选区触发 Android WebView selectionchange 循环重建）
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

    container.addEventListener('pointerdown', revealSourceAtCursor);
    container.addEventListener('mousedown', revealSourceAtCursor);

    return container;
  }

  ignoreEvent(event: Event) {
    return event.type !== 'pointerdown' && event.type !== 'mousedown';
  }
}

function extractInlineMath(node: SyntaxNodeRef, state: EditorState): string | null {
  if (node.name !== 'InlineMath') return null;
  const text = state.sliceDoc(node.from, node.to);
  return text.slice(1, -1);
}

export const mathTheme = EditorView.theme({
  '.cm-math-inline': {
    display: 'inline-block',
    verticalAlign: 'middle',
    padding: '0 2px',
    cursor: 'text',
  },
  '.cm-math-block': {
    padding: '8px 0',
    textAlign: 'center',
  },
  '.cm-math-error': {
    color: 'rgba(200, 60, 60, 0.8)',
    fontStyle: 'italic',
    fontFamily: 'monospace',
    fontSize: '0.9em',
  },
});

export const replaceMathFormulas: InlineRenderingSpec = {
  nodeNames: ['InlineMath'],
  extension: {
    createDecoration(node: SyntaxNodeRef, state: EditorState) {
      const tex = extractInlineMath(node, state);
      if (!tex || !tex.trim()) return null;
      return new MathWidget(tex, node.from, node.to);
    },
    getRevealStrategy(): RevealStrategy {
      return 'active';
    },
  },
};
