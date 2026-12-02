import { resolveKey, setCorsAndCacheHeaders } from './_env.js';

const SAFE_SPORT_KEY_REGEX = /^[a-z0-9_]+$/;

export default async function handler(req, res) {
  setCorsAndCacheHeaders(res, 's-maxage=45, stale-while-revalidate=60');
  if (req.method === 'OPTIONS') {
    return res.status(204).end();
  }

  const sportKey = typeof req.query?.sportKey === 'string' ? req.query.sportKey.trim() : '';
  if (!sportKey || !SAFE_SPORT_KEY_REGEX.test(sportKey)) {
    return res.status(400).json({ error: 'Invalid sportKey parameter' });
  }

  const headerKey = Array.isArray(req.headers['x-odds-api-key'])
    ? req.headers['x-odds-api-key'][0]
    : req.headers['x-odds-api-key'];
  const apiKey = resolveKey(['ODDS_API_KEY', 'VITE_ODDS_API_KEY', 'THE_ODDS_API_KEY'], headerKey);

  if (!apiKey) {
    return res.status(200).json({ configured: false, events: [] });
  }

  const upstream = `https://api.the-odds-api.com/v4/sports/${sportKey}/odds/?apiKey=${encodeURIComponent(
    apiKey
  )}&regions=eu,uk&markets=h2h,totals&oddsFormat=decimal`;

  try {
    const response = await fetch(upstream, {
      headers: {
        Accept: 'application/json',
        'User-Agent': 'FootballRadarAI-Vercel/1.0'
      }
    });
    if (response.status === 429) {
      return res.status(200).json({ configured: true, rateLimited: true, events: [] });
    }
    if (!response.ok) {
      return res.status(200).json({
        configured: true,
        upstreamStatus: response.status,
        events: []
      });
    }
    const events = await response.json();
    return res.status(200).json({
      configured: true,
      rateLimited: false,
      events: Array.isArray(events) ? events : []
    });
  } catch (err) {
    return res.status(502).json({
      configured: true,
      events: [],
      error: err instanceof Error ? err.message : 'Odds API fetch failed'
    });
  }
}
