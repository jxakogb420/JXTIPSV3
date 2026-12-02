import { setCorsAndCacheHeaders } from './_env.js';

const SAFE_PATH_REGEX = /^[a-zA-Z0-9._/-]+$/;

export default async function handler(req, res) {
  setCorsAndCacheHeaders(res, 's-maxage=15, stale-while-revalidate=30');
  if (req.method === 'OPTIONS') {
    return res.status(204).end();
  }

  const rawPath = typeof req.query?.path === 'string' ? req.query.path.replace(/^\/+/, '') : '';
  if (!rawPath || rawPath.includes('..') || !SAFE_PATH_REGEX.test(rawPath)) {
    return res.status(400).json({ error: 'Invalid ESPN path parameter' });
  }

  const upstream = new URL(`https://site.api.espn.com/apis/site/v2/sports/soccer/${rawPath}`);
  if (typeof req.query?.dates === 'string' && /^[0-9-]+$/.test(req.query.dates)) {
    upstream.searchParams.set('dates', req.query.dates);
  }
  if (typeof req.query?.event === 'string' && /^[0-9a-zA-Z_-]+$/.test(req.query.event)) {
    upstream.searchParams.set('event', req.query.event);
  }

  try {
    const response = await fetch(upstream.toString(), {
      headers: {
        Accept: 'application/json',
        'User-Agent': 'FootballRadarAI-Vercel/1.0'
      }
    });
    if (!response.ok) {
      return res.status(response.status).json({ error: `ESPN upstream HTTP ${response.status}` });
    }
    const payload = await response.json();
    return res.status(200).json(payload);
  } catch (err) {
    return res.status(502).json({
      error: 'Failed to reach ESPN Live Feed',
      detail: err instanceof Error ? err.message : 'Unknown error'
    });
  }
}
