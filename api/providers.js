import { resolveKey, setCorsAndCacheHeaders } from './_env.js';

export default async function handler(req, res) {
  setCorsAndCacheHeaders(res, 'no-store');
  if (req.method === 'OPTIONS') {
    return res.status(204).end();
  }

  const apiFootball = Boolean(resolveKey(['API_FOOTBALL_KEY', 'VITE_API_FOOTBALL_KEY']));
  const oddsApi = Boolean(resolveKey(['ODDS_API_KEY', 'VITE_ODDS_API_KEY', 'THE_ODDS_API_KEY']));
  const sportmonks = Boolean(resolveKey(['SPORTMONKS_API_TOKEN', 'VITE_SPORTMONKS_API_TOKEN']));
  const sportradar = Boolean(resolveKey(['SPORTRADAR_API_KEY', 'VITE_SPORTRADAR_API_KEY']));

  return res.status(200).json({
    serverProxy: true,
    apiFootball,
    oddsApi,
    sportmonks,
    sportradar
  });
}
