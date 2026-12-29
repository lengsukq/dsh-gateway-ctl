(() => {
  if (window.__gatewayFiles || window !== top) return;
  window.__gatewayFiles = true;

  const TREE_SELECTOR = '[data-files-page] li[data-files-entry="file"][data-files-path]';
  const CARD_SELECTOR = '[data-presented-file]';
  const PREVIEW_SELECTOR = '[data-textpreview-state]';

  function isSafePath(value) {
    return typeof value === 'string' && value.length > 0 && !value.split(/[\\/]/).includes('..');
  }

  function isAbsolutePath(value) {
    return /^(\/|[A-Za-z]:[\\/])/.test(value);
  }

  function createButton(kind, getPath, extraStyle) {
    const button = document.createElement('button');
    button.type = 'button';
    button.dataset.apkDownload = kind;
    button.setAttribute('aria-label', '下载到手机');
    button.title = '下载到手机';
    button.innerHTML = '<svg viewBox="0 0 16 16" width="13" height="13" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" style="flex:none"><path d="M8 2.5v7.5"/><path d="M5 7.5 8 10.5l3-3"/><path d="M3 13h10"/></svg><span>下载</span>';
    button.style.cssText =
      'flex:none;position:relative;z-index:3;pointer-events:auto;display:inline-flex;align-items:center;gap:4px;' +
      'white-space:nowrap;color:inherit;height:26px;padding:0 9px;border-radius:999px;font:500 12px/1 system-ui;' +
      'background:color-mix(in srgb,currentColor 8%,transparent);' +
      'border:1px solid color-mix(in srgb,currentColor 14%,transparent);' +
      'box-shadow:0 1px 2px color-mix(in srgb,currentColor 6%,transparent),inset 0 0.5px 0 color-mix(in srgb,#fff 40%,transparent);' +
      'backdrop-filter:blur(12px);-webkit-backdrop-filter:blur(12px);cursor:pointer;' +
      (extraStyle || '');
    button.onclick = event => {
      event.preventDefault();
      event.stopPropagation();
      const full = getPath();
      if (!isSafePath(full) || !isAbsolutePath(full)) return;
      location.href = 'dshapk://download?path=' + encodeURIComponent(full);
    };
    return button;
  }

  function attachTreeEntry(entry) {
    const row = entry.firstElementChild;
    if (!row || row.querySelector('[data-apk-download="tree"]')) return;
    const button = createButton('tree', () => {
      const page = entry.closest('[data-files-page]');
      const root = page?.querySelector('[data-files-path][data-path-label]')?.title;
      const rel = entry.dataset.filesPath;
      if (!isSafePath(root) || !isSafePath(rel)) return '';
      return isAbsolutePath(rel) ? rel : root.replace(/[\\/]$/, '') + '/' + rel;
    }, 'height:24px;padding:0 8px;margin-left:6px;');
    row.append(button);
  }

  function attachPresentedCard(card) {
    if (card.querySelector('[data-apk-download="card"]')) return;
    const body = card.lastElementChild;
    if (!body || body.tagName !== 'DIV') return;
    const last = body.lastElementChild;
    const actions = last && last.tagName === 'DIV' ? last : null;
    const hasSibling = !!(actions && actions.firstElementChild);
    const button = createButton('card', () => {
      const path = card.querySelector('button[title]')?.title;
      return isSafePath(path) && isAbsolutePath(path) ? path : '';
    }, 'height:28px;');
    if (actions) {
      if (actions.style) {
        actions.style.alignItems = 'center';
        if (!actions.style.gap) actions.style.gap = '6px';
      } else if (hasSibling) {
        button.style.marginRight = '6px';
      }
      if (typeof actions.prepend === 'function') actions.prepend(button);
      else actions.insertBefore(button, actions.firstChild);
    } else {
      body.append(button);
    }
  }

  function syncPreview(preview) {
    const pathLabel = preview.querySelector('[data-textpreview-path][data-path-label]');
    const header = pathLabel?.parentElement;
    if (!header) return;
    const existing = header.querySelector('[data-apk-download="preview"]');
    if (preview.dataset.textpreviewState === 'directory') {
      if (existing) existing.remove();
      return;
    }
    if (existing) return;
    const button = createButton('preview', () => {
      if (preview.dataset.textpreviewState === 'directory') return '';
      const path = preview.querySelector('[data-textpreview-path][data-path-label]')?.title;
      return isSafePath(path) && isAbsolutePath(path) ? path : '';
    }, 'height:26px;margin-left:6px;');
    header.insertBefore(button, pathLabel.nextSibling);
  }

  function scanRoot(root) {
    if (!root || root.nodeType !== 1) return;
    if (root.matches?.(TREE_SELECTOR)) attachTreeEntry(root);
    if (root.matches?.(CARD_SELECTOR)) attachPresentedCard(root);
    if (root.matches?.(PREVIEW_SELECTOR)) syncPreview(root);
    root.closest?.(TREE_SELECTOR) && attachTreeEntry(root.closest(TREE_SELECTOR));
    root.closest?.(CARD_SELECTOR) && attachPresentedCard(root.closest(CARD_SELECTOR));
    root.closest?.(PREVIEW_SELECTOR) && syncPreview(root.closest(PREVIEW_SELECTOR));
    root.querySelectorAll?.(TREE_SELECTOR).forEach(attachTreeEntry);
    root.querySelectorAll?.(CARD_SELECTOR).forEach(attachPresentedCard);
    root.querySelectorAll?.(PREVIEW_SELECTOR).forEach(syncPreview);
  }

  document.querySelectorAll(TREE_SELECTOR).forEach(attachTreeEntry);
  document.querySelectorAll(CARD_SELECTOR).forEach(attachPresentedCard);
  document.querySelectorAll(PREVIEW_SELECTOR).forEach(syncPreview);

  new MutationObserver(records => {
    for (const record of records) {
      if (record.type === 'attributes') {
        const target = record.target;
        if (target?.nodeType === 1 && target.matches?.(PREVIEW_SELECTOR)) syncPreview(target);
        continue;
      }
      for (const node of record.addedNodes) {
        if (node.nodeType !== 1 || node.hasAttribute?.('data-apk-download')) continue;
        scanRoot(node);
      }
    }
  }).observe(document.body, {
    childList: true,
    subtree: true,
    attributes: true,
    attributeFilter: ['data-textpreview-state'],
  });
})();
