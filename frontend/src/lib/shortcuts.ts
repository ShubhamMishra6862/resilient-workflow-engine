import { useEffect } from 'react';

/** True on Apple platforms (macOS/iOS) where ⌘ (Meta) is the primary modifier. */
const isApplePlatform = (): boolean => {
  if (typeof navigator === 'undefined') return false;
  const platform =
    (navigator as Navigator & { userAgentData?: { platform?: string } }).userAgentData?.platform ||
    navigator.platform ||
    navigator.userAgent ||
    '';
  return /mac|iphone|ipad|ipod/i.test(platform);
};

type TextField = HTMLInputElement | HTMLTextAreaElement;

const isTextField = (el: Element | null): el is TextField => {
  if (!el) return false;
  if (el.tagName === 'TEXTAREA') return true;
  if (el.tagName === 'INPUT') {
    const type = (el as HTMLInputElement).type;
    return !['checkbox', 'radio', 'button', 'submit', 'reset', 'range', 'color', 'file'].includes(type);
  }
  return false;
};

const selectedTextWithin = (el: TextField): string => {
  const start = el.selectionStart;
  const end = el.selectionEnd;
  if (start == null || end == null || end <= start) return '';
  return el.value.slice(start, end);
};

const writeClipboard = (text: string) => {
  try {
    // execCommand copies the current selection (works for inputs and page text),
    // and covers environments where the async Clipboard API is unavailable.
    if (document.execCommand('copy')) return;
  } catch {
    /* fall through to the async API */
  }
  navigator.clipboard?.writeText(text).catch(() => {});
};

const replaceSelection = (el: TextField, text: string) => {
  const start = el.selectionStart ?? el.value.length;
  const end = el.selectionEnd ?? el.value.length;
  el.setRangeText(text, start, end, 'end');
  // Notify React's onChange listeners of the programmatic edit.
  el.dispatchEvent(new Event('input', { bubbles: true }));
};

/**
 * Global clipboard shortcuts that behave like a normal web page on both
 * platforms — ⌘ (Mac) / Ctrl (Windows & Linux) with C, X, V and A.
 *
 * Copy/cut/select-all use the current selection; paste targets the focused
 * text field. Native handling is preserved when nothing is handled here.
 */
export function useClipboardShortcuts() {
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      const mod = isApplePlatform() ? e.metaKey : e.ctrlKey;
      if (!mod || e.altKey) return;

      const key = e.key.toLowerCase();
      if (key !== 'a' && key !== 'c' && key !== 'x' && key !== 'v') return;

      const active = document.activeElement;
      const field = isTextField(active) ? active : null;

      if (key === 'a') {
        if (field) {
          field.select();
        } else {
          const selection = window.getSelection();
          if (selection) {
            const range = document.createRange();
            range.selectNodeContents(document.body);
            selection.removeAllRanges();
            selection.addRange(range);
          }
        }
        e.preventDefault();
        return;
      }

      if (key === 'c' || key === 'x') {
        const text = field ? selectedTextWithin(field) : window.getSelection()?.toString() ?? '';
        if (!text) return; // nothing selected — let the browser decide
        writeClipboard(text);
        if (key === 'x' && field) replaceSelection(field, '');
        e.preventDefault();
        return;
      }

      // key === 'v'
      if (!field || !navigator.clipboard?.readText) return;
      e.preventDefault();
      navigator.clipboard
        .readText()
        .then((text) => {
          if (text) replaceSelection(field, text);
        })
        .catch(() => {});
    };

    document.addEventListener('keydown', onKeyDown);
    return () => document.removeEventListener('keydown', onKeyDown);
  }, []);
}
