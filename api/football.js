import { resolveKey, setCorsAndCacheHeaders } from './_env.js';

function getSingleHeader(req, name) {
  const v = req.headers[name];
  return Array.isArray(v) ? v[0] : v;
}

export default async function handler(req, res) {
  setCorsAndCacheHeaders(res, 's-maxage=20, stale-while-revalidate=30');
  if (req.method === 'OPTIONS') {
    return res.status(204).end();
  }

  const provider = typeof req.query?.provider === 'string' ? req.query.provider : 'api_football';

  if (provider === 'sportmonks') {
    const token = resolveKey(
      ['SPORTMONKS_API_TOKEN', 'VITE_SPORTMONKS_API_TOKEN'],
      getSingleHeader(req, 'x-sportmonks-token')
    );
    if (!token) {
      return res.status(200).json({ configured: false, data: [] });
    }
    const upstream = `https://api.sportmonks.com/v3/football/livescores/inplay?include=${encodeURIComponent(
      'participants;scores;statistics;events;league;state;periods'
    )}&api_token=${encodeURIComponent(token)}`;
    try {
      const resp = await fetch(upstream, { headers: { Accept: 'application/json' } });
      if (resp.status === 429) {
        return res.status(200).json({ configured: true, rateLimited: true, data: [] });
      }
      if (!resp.ok) {
        return res.status(200).json({ configured: true, upstreamStatus: resp.status, data: [] });
      }
      const json = await resp.json();
      return res.status(200).json({
        configured: true,
        rateLimited: false,
        data: Array.isArray(json?.data) ? json.data : []
      });
    } catch (err) {
      return res.status(502).json({
        configured: true,
        data: [],
        error: err instanceof Error ? err.message : 'Sportmonks request failed'
      });
    }
  }

  if (provider === 'sportradar') {
    const key = resolveKey(
      ['SPORTRADAR_API_KEY', 'VITE_SPORTRADAR_API_KEY'],
      getSingleHeader(req, 'x-sportradar-key')
    );
    if (!key) {
      return res.status(200).json({ configured: false, summaries: [] });
    }
    const upstream = 'https://api.sportradar.com/soccer/trial/v4/es/schedules/live/summaries.json';
    try {
      const resp = await fetch(upstream, {
        headers: {
          Accept: 'application/json',
          'x-api-key': key
        }
      });
      if (resp.status === 429) {
        return res.status(200).json({ configured: true, rateLimited: true, summaries: [] });
      }
      if (!resp.ok) {
        return res.status(200).json({ configured: true, upstreamStatus: resp.status, summaries: [] });
      }
      const json = await resp.json();
      return res.status(200).json({
        configured: true,
        rateLimited: false,
        summaries: Array.isArray(json?.summaries) ? json.summaries : []
      });
    } catch (err) {
      return res.status(502).json({
        configured: true,
        summaries: [],
        error: err instanceof Error ? err.message : 'Sportradar request failed'
      });
    }
  }

  // Default: API-Football v3
  const afKey = resolveKey(
    ['API_FOOTBALL_KEY', 'VITE_API_FOOTBALL_KEY'],
    getSingleHeader(req, 'x-api-football-key')
  );
  if (!afKey) {
    return res.status(200).json({ configured: false, response: [] });
  }

  const endpoint = typeof req.query?.endpoint === 'string' ? req.query.endpoint : 'fixtures';
  const upstream = new URL('https://v3.football.api-sports.io/fixtures');

  if (endpoint === 'statistics') {
    const fixture = typeof req.query?.fixture === 'string' ? req.query.fixture : '';
    if (!/^[0-9]+$/.test(fixture)) {
      return res.status(400).json({ error: 'Invalid fixture id' });
    }
    upstream.pathname = '/fixtures/statistics';
    upstream.searchParams.set('fixture', fixture);
  } else if (endpoint === 'events') {
    const fixture = typeof req.query?.fixture === 'string' ? req.query.fixture : '';
    if (!/^[0-9]+$/.test(fixture)) {
      return res.status(400).json({ error: 'Invalid fixture id' });
    }
    upstream.pathname = '/fixtures/events';
    upstream.searchParams.set('fixture', fixture);
  } else {
    const date = typeof req.query?.date === 'string' ? req.query.date : '';
    const live = typeof req.query?.live === 'string' ? req.query.live : '';
    if (live === 'all') {
      upstream.searchParams.set('live', 'all');
    } else if (/^\d{4}-\d{2}-\d{2}$/.test(date)) {
      upstream.searchParams.set('date', date);
    } else {
      return res.status(400).json({ error: 'Missing valid date or live=all parameter' });
    }
  }

  try {
    const resp = await fetch(upstream.toString(), {
      headers: {
        Accept: 'application/json',
        'x-apisports-key': afKey
      }
    });
    if (resp.status === 429) {
      return res.status(200).json({ configured: true, rateLimited: true, response: [] });
    }
    if (!resp.ok) {
      return res.status(200).json({ configured: true, upstreamStatus: resp.status, response: [] });
    }
    const json = await resp.json();
    return res.status(200).json({
      configured: true,
      rateLimited: false,
      response: Array.isArray(json?.response) ? json.response : []
    });
  } catch (err) {
    return res.status(502).json({
      configured: true,
      response: [],
      error: err instanceof Error ? err.message : 'API-Football request failed'
    });
  }
}
