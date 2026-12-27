'use strict';
// Keyboard shortcuts, the way Chrome and Brave have them.
// match() turns a key event into the name of an action (or null). main.js runs the action.
// It is used for the page and for Comet's own toolbar, so a shortcut works wherever the cursor is.

function match(input, platform) {
  if (!input || input.type !== 'keyDown') return null;
  const mac = platform === 'darwin';
  const key = String(input.key || '');
  const k = key.length === 1 ? key.toLowerCase() : key;
  const mod = mac ? !!input.meta : !!input.control; // the main modifier: Ctrl, or Cmd on a Mac
  const ctrl = !!input.control; const shift = !!input.shift; const alt = !!input.alt;
  const repeat = !!input.isAutoRepeat;

  // keys that need no modifier
  if (!ctrl && !alt && !input.meta) {
    if (k === 'F5') return 'reload';
    if (k === 'F11') return 'fullscreen';
    if (k === 'F12') return 'devtools';
    if (k === 'F6') return 'focusUrl';
    if (k === 'F3') return shift ? 'findPrev' : 'findNext';
    return null;
  }
  if (repeat && !['zoomIn', 'zoomOut'].includes(zoomAction(k, mod, alt))) return null;

  // Alt shortcuts
  if (alt && !mod) {
    if (k === 'ArrowLeft') return 'back';
    if (k === 'ArrowRight') return 'forward';
    if (k === 'Home') return 'home';
    if (k === 'd') return 'focusUrl';
    return null;
  }
  // Ctrl+Tab / Ctrl+Shift+Tab always use the real Ctrl key, also on a Mac
  if (ctrl && k === 'Tab') return shift ? 'prevTab' : 'nextTab';
  if (!mod || alt) return null;

  const z = zoomAction(k, mod, alt); if (z) return z;
  if (!shift) {
    if (/^[1-8]$/.test(k)) return 'tab' + k;
    switch (k) {
      case '9': return 'lastTab';
      case 't': return 'newTab';
      case 'w': return 'closeTab';
      case 'F4': return 'closeTab';
      case 'n': return 'newWindow';
      case 'l': return 'focusUrl';
      case 'k': return 'focusUrl';
      case 'e': return 'focusUrl';
      case 'f': return 'find';
      case 'g': return 'findNext';
      case 'd': return 'bookmark';
      case 'h': return 'history';
      case 'j': return 'downloads';
      case 'p': return 'print';
      case 's': return 'savePage';
      case 'u': return 'viewSource';
      case 'r': return 'reload';
      case 'F5': return 'hardReload';
      case 'PageDown': return 'nextTab';
      case 'PageUp': return 'prevTab';
      default: return null;
    }
  }
  switch (k) {
    case 't': return 'reopenTab';
    case 'n': return 'privateWindow';
    case 'g': return 'findPrev';
    case 'b': return 'bookmarksBar';
    case 'o': return 'bookmarksManager';
    case 'r': return 'hardReload';
    case 'i': return 'devtools';
    case 'Delete': return 'clearData';
    case 'Backspace': return 'clearData';
    case 'PageDown': return 'moveTabRight';
    case 'PageUp': return 'moveTabLeft';
    default: return null;
  }
}

function zoomAction(k, mod, alt) {
  if (!mod || alt) return null;
  if (k === '=' || k === '+') return 'zoomIn';
  if (k === '-' || k === '_') return 'zoomOut';
  if (k === '0') return 'zoomReset';
  return null;
}

module.exports = { match };
