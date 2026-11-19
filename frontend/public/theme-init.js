// Set an explicit preference before the first paint. With no preference, CSS follows the system.
try {
  const stored = window.localStorage.getItem('cj-theme');
  if (stored === 'light' || stored === 'dark') {
    document.documentElement.dataset.theme = stored;
  }
} catch {
  // The system theme still works when storage is unavailable.
}
