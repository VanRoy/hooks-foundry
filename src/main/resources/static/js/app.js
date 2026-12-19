// Hooks Foundry console: small progressive enhancements. Everything works without it,
// except the theme toggle, copy buttons and auto-opened dialogs.
(() => {
  const root = document.documentElement;

  // Theme toggle (initial theme is set inline in <head> to avoid a flash)
  document.addEventListener('click', (e) => {
    const toggle = e.target.closest('.theme-toggle');
    if (toggle) {
      const next = root.dataset.theme === 'dark' ? 'light' : 'dark';
      root.dataset.theme = next;
      localStorage.setItem('hf-theme', next);
      return;
    }

    // Copy to clipboard: <button data-copy="value">
    const copy = e.target.closest('[data-copy]');
    if (copy) {
      navigator.clipboard.writeText(copy.dataset.copy).then(() => {
        const label = copy.textContent;
        copy.classList.add('copied');
        if (!copy.querySelector('svg')) copy.textContent = 'Copied';
        setTimeout(() => { copy.classList.remove('copied'); if (!copy.querySelector('svg')) copy.textContent = label; }, 1500);
      });
      return;
    }

    // Close the enclosing dialog: <button data-close>
    const close = e.target.closest('[data-close]');
    if (close) close.closest('dialog')?.close();
  });

  // One-time secrets are rendered in <dialog data-open>: open it as a modal once on screen
  const openDialogs = (scope) => scope.querySelectorAll('dialog[data-open]').forEach((d) => {
    if (!d.open) d.showModal();
    d.removeAttribute('data-open');
  });
  document.addEventListener('DOMContentLoaded', () => openDialogs(document));
  document.addEventListener('htmx:load', (e) => openDialogs(e.detail.elt));
})();
