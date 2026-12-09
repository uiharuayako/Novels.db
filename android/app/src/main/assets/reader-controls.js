(() => {
  const isReader = Boolean(document.getElementById('reader-app'));
  const settings = window.novelsAndroid || (window.novelsAndroid = {
    setInk(enabled) {
      this.ink = enabled;
      document.documentElement.toggleAttribute('data-novels-android-ink', enabled);
    },
    page(direction) {
      const stage = document.getElementById('page-area');
      if (!stage || !this.ink || document.querySelector('dialog[open]')) return;
      const active = document.activeElement;
      if (active?.matches('input, textarea, select, [contenteditable]:not([contenteditable="false"])')) return;
      // Use the site's own PageUp / PageDown handlers, including its section and progress logic.
      stage.dispatchEvent(new KeyboardEvent('keydown', {
        key: direction < 0 ? 'PageUp' : 'PageDown', bubbles: true, cancelable: true
      }));
    }
  });
  if (!document.getElementById('novels-android-ink')) {
    const style = document.createElement('style');
    style.id = 'novels-android-ink';
    style.textContent = `
      html[data-novels-android-ink] *, html[data-novels-android-ink] *::before,
      html[data-novels-android-ink] *::after {
        animation: none !important;
        transition: none !important;
        scroll-behavior: auto !important;
      }
    `;
    document.head.append(style);

    // The current scroll reader requests smooth scroll in JavaScript. Keep its viewport
    // distance, iframe handling and pagination, but make the jump immediate in E Ink mode.
    for (const [target, method] of [[Element.prototype, 'scrollBy'], [Element.prototype, 'scrollTo'],
      [window, 'scrollBy'], [window, 'scrollTo']]) {
      const original = target[method];
      target[method] = function (options, ...rest) {
        const next = settings.ink && options && typeof options === 'object'
          ? { ...options, behavior: 'instant' } : options;
        return original.call(this, next, ...rest);
      };
    }
  }
  return isReader ? (document.getElementById('reader-app').dataset.mode || 'book') : '';
})()
