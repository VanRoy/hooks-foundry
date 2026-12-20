// Theme toggle, same behavior as the admin console (src/main/resources/static/js/app.js).
// The initial theme is set inline in <head> (partials/head-styles.hbs) to avoid a flash.
document.addEventListener('click', (e) => {
  if (!e.target.closest('.theme-toggle')) return;
  const root = document.documentElement;
  const next = root.dataset.theme === 'dark' ? 'light' : 'dark';
  root.dataset.theme = next;
  localStorage.setItem('hf-theme', next);
});
