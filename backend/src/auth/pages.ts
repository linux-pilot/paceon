const ESCAPES: Record<string, string> = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };
export const escapeHtml = (s: string) => s.replace(/[&<>"']/g, (c) => ESCAPES[c]);

/** Headers for the mail-link pages: the token is in the URL, so never leak it via Referer. */
export const PAGE_HEADERS = {
  'Content-Type': 'text/html; charset=utf-8',
  'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'",
  'Referrer-Policy': 'no-referrer',
  'Cache-Control': 'no-store',
};

export function page(title: string, message: string, form?: { error?: string }): string {
  const formHtml = form
    ? `<form method="post">
<label for="password">New password (10–128 characters)</label>
<input id="password" name="password" type="password" minlength="10" maxlength="128" autocomplete="new-password" required autofocus>
${form.error ? `<p role="alert">${escapeHtml(form.error)}</p>` : ''}
<button type="submit">Set password</button>
</form>`
    : '';
  return `<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>${escapeHtml(title)} · Paceon</title>
<style>body{font-family:system-ui,sans-serif;max-width:28rem;margin:4rem auto;padding:0 1rem;color:#111;background:#fff}
input,button{display:block;width:100%;box-sizing:border-box;margin:.5rem 0;padding:.6rem;font:inherit}
button{background:#111;color:#fff;border:0;border-radius:4px}
@media(prefers-color-scheme:dark){body{color:#eee;background:#111}button{background:#eee;color:#111}}</style>
</head><body><h1>${escapeHtml(title)}</h1><p>${escapeHtml(message)}</p>${formHtml}</body></html>`;
}
