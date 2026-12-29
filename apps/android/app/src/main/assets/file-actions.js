(() => {
  if (window.__gatewayFiles || window !== top) return;
  window.__gatewayFiles = true;
  const selector = '[data-files-page] li[data-files-entry="file"][data-files-path]';
  function attach(entry) {
    const row = entry.firstElementChild;
    if (!row || row.querySelector('[data-apk-download]')) return;
    const button = document.createElement('button');
    button.type = 'button';
    button.dataset.apkDownload = '';
    button.textContent = '下载';
    button.style.cssText = 'flex:none;color:inherit;background:color-mix(in srgb,currentColor 9%,transparent);border:1px solid color-mix(in srgb,currentColor 12%,transparent);border-radius:20px;padding:4px 10px;font:500 12px system-ui;cursor:pointer;backdrop-filter:blur(12px)';
    button.onclick = event => {
      event.stopPropagation();
      const root = entry.closest('[data-files-page]').querySelector('[data-files-path][data-path-label]')?.title;
      const path = entry.dataset.filesPath;
      if (!root || !path || path.split(/[\\/]/).includes('..')) return;
      const full = /^(\/|[A-Za-z]:[\\/])/.test(path) ? path : root.replace(/[\\/]$/, '') + '/' + path;
      location.href = 'dshapk://download?path=' + encodeURIComponent(full);
    };
    row.append(button);
  }
  document.querySelectorAll(selector).forEach(attach);
  new MutationObserver(records => {
    for (const record of records) for (const node of record.addedNodes) {
      if (node.nodeType !== 1 || node.hasAttribute('data-apk-download')) continue;
      const entry = node.closest(selector);
      if (entry) attach(entry);
      node.querySelectorAll(selector).forEach(attach);
    }
  }).observe(document.body, {childList:true, subtree:true});
})();
