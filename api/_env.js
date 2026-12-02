const KNOWN_PLACEHOLDERS = new Set([
  'YOUR_API_FOOTBALL_KEY',
  'YOUR_SPORTMONKS_API_TOKEN',
  'YOUR_SPORTRADAR_API_KEY',
  'YOUR_ODDS_API_KEY',
  'YOUR_THE_ODDS_API_KEY',
  'MY_GEMINI_API_KEY',
  'null',
  'undefined'
]);

export function sanitizeApiKey(rawValue) {
  if (typeof rawValue !== 'string') return '';
  const candidate = rawValue.trim();
  if (!candidate) return '';
  if (KNOWN_PLACEHOLDERS.has(candidate)) return '';
  const upper = candidate.toUpperCase();
  if (upper.startsWith('YOUR_') || upper.startsWith('MY_')) return '';
  if (candidate.startsWith('${') && candidate.endsWith('}')) return '';
  return candidate;
}

export function resolveKey(envNames, headerValue) {
  const fromHeader = sanitizeApiKey(headerValue);
  if (fromHeader) return fromHeader;
  for (const name of envNames) {
    const val = sanitizeApiKey(process.env[name]);
    if (val) return val;
  }
  return '';
}

export function setCorsAndCacheHeaders(res, cacheControl = 'no-store') {
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  res.setHeader('Cache-Control', cacheControl);
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Access-Control-Allow-Headers', 'Content-Type, x-odds-api-key, x-api-football-key, x-sportmonks-token, x-sportradar-key');
  res.setHeader('Access-Control-Allow-Methods', 'GET, OPTIONS');
}
