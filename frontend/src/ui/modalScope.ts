const FOCUSABLE = 'a[href],button,input,select,textarea,iframe,[tabindex]';
type Layer = {element: HTMLElement; initial: HTMLElement | null; close: () => void; opener: HTMLElement | null};
const layers: Layer[] = [];
const previousInert = new Map<HTMLElement, boolean>();
let previousOverflow = '';

function focusable(element: HTMLElement) {
  return [...element.querySelectorAll<HTMLElement>(FOCUSABLE)].filter(item =>
    item.tabIndex >= 0 && !item.matches(':disabled') && !item.closest('[inert]') &&
    item.getClientRects().length > 0 && getComputedStyle(item).visibility !== 'hidden');
}

function restoreInert() {
  previousInert.forEach((value, element) => { element.inert = value; });
  previousInert.clear();
}

function isolateTopLayer() {
  restoreInert();
  // Admite portales y paneles dentro de la página sin volver inerte un ancestro.
  let current: HTMLElement | null = layers.at(-1)?.element ?? null;
  while (current && current !== document.body) {
    for (const sibling of current.parentElement?.children ?? []) {
      if (sibling instanceof HTMLElement && sibling !== current && !sibling.hasAttribute('data-cj-modal-backdrop')) {
        previousInert.set(sibling, sibling.inert);
        sibling.inert = true;
      }
    }
    current = current.parentElement;
  }
}

function focusInside(layer: Layer) {
  (layer.initial ?? focusable(layer.element)[0] ?? layer.element).focus({preventScroll: true});
}

function onFocus(event: FocusEvent) {
  const top = layers.at(-1);
  if (top && !top.element.contains(event.target as Node)) focusInside(top);
}

function onKeyDown(event: KeyboardEvent) {
  const top = layers.at(-1);
  if (!top || event.defaultPrevented) return;
  if (event.key === 'Escape') {
    event.preventDefault();
    event.stopImmediatePropagation();
    top.close();
  } else if (event.key === 'Tab') {
    const items = focusable(top.element);
    const index = items.indexOf(document.activeElement as HTMLElement);
    if (!items.length) {
      event.preventDefault();
      focusInside(top);
    } else if (index < 0 || (!event.shiftKey && index === items.length - 1) || (event.shiftKey && index === 0)) {
      event.preventDefault();
      items[event.shiftKey ? items.length - 1 : 0].focus();
    }
  }
}

export function activateModal(element: HTMLElement, initial: HTMLElement | null, close: () => void) {
  const opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
  const layer = {element, initial, close, opener};
  if (!layers.length) {
    previousOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    document.addEventListener('keydown', onKeyDown);
    document.addEventListener('focusin', onFocus);
  }
  layers.push(layer);
  isolateTopLayer();
  focusInside(layer);
  return () => {
    const index = layers.indexOf(layer);
    if (index < 0) return;
    const wasTop = index === layers.length - 1;
    for (const higher of layers.slice(index + 1)) {
      if (higher.opener && element.contains(higher.opener)) higher.opener = layer.opener;
    }
    layers.splice(index, 1);
    isolateTopLayer();
    if (!layers.length) {
      document.body.style.overflow = previousOverflow;
      document.removeEventListener('keydown', onKeyDown);
      document.removeEventListener('focusin', onFocus);
    }
    if (wasTop) {
      if (layer.opener?.isConnected && !layer.opener.closest('[inert]')) layer.opener.focus({preventScroll: true});
      else if (layers.length) focusInside(layers[layers.length - 1]);
    }
  };
}
