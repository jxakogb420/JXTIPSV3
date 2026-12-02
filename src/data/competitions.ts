import { CompetitionInfo } from '../types/radar';

export const ALL_COMPETITIONS: CompetitionInfo[] = [
  // 5 Grandes Ligas Europeas
  {
    id: 'eng_1',
    name: 'Premier League',
    shortName: 'Premier',
    country: 'Inglaterra',
    tier: 'BIG_FIVE_LEAGUE',
    espnSlug: 'eng.1',
    apiFootballId: 39,
    oddsApiSportKey: 'soccer_epl'
  },
  {
    id: 'esp_1',
    name: 'LaLiga',
    shortName: 'LaLiga',
    country: 'España',
    tier: 'BIG_FIVE_LEAGUE',
    espnSlug: 'esp.1',
    apiFootballId: 140,
    oddsApiSportKey: 'soccer_spain_la_liga'
  },
  {
    id: 'ita_1',
    name: 'Serie A',
    shortName: 'Serie A',
    country: 'Italia',
    tier: 'BIG_FIVE_LEAGUE',
    espnSlug: 'ita.1',
    apiFootballId: 135,
    oddsApiSportKey: 'soccer_italy_serie_a'
  },
  {
    id: 'ger_1',
    name: 'Bundesliga',
    shortName: 'Bundesliga',
    country: 'Alemania',
    tier: 'BIG_FIVE_LEAGUE',
    espnSlug: 'ger.1',
    apiFootballId: 78,
    oddsApiSportKey: 'soccer_germany_bundesliga'
  },
  {
    id: 'fra_1',
    name: 'Ligue 1',
    shortName: 'Ligue 1',
    country: 'Francia',
    tier: 'BIG_FIVE_LEAGUE',
    espnSlug: 'fra.1',
    apiFootballId: 61,
    oddsApiSportKey: 'soccer_france_ligue_one'
  },

  // Otras Ligas Top Europeas (Países Bajos, Portugal, Bélgica, Turquía, Escocia)
  {
    id: 'ned_1',
    name: 'Eredivisie',
    shortName: 'Eredivisie',
    country: 'Países Bajos',
    tier: 'TOP_EUROPEAN_LEAGUE',
    espnSlug: 'ned.1',
    apiFootballId: 88,
    oddsApiSportKey: 'soccer_netherlands_eredivisie'
  },
  {
    id: 'por_1',
    name: 'Primeira Liga',
    shortName: 'Liga Portugal',
    country: 'Portugal',
    tier: 'TOP_EUROPEAN_LEAGUE',
    espnSlug: 'por.1',
    apiFootballId: 94,
    oddsApiSportKey: 'soccer_portugal_primeira_liga'
  },
  {
    id: 'bel_1',
    name: 'Belgian Pro League',
    shortName: 'Pro League',
    country: 'Bélgica',
    tier: 'TOP_EUROPEAN_LEAGUE',
    espnSlug: 'bel.1',
    apiFootballId: 144,
    oddsApiSportKey: 'soccer_belgium_first_div'
  },
  {
    id: 'tur_1',
    name: 'Süper Lig',
    shortName: 'Süper Lig',
    country: 'Turquía',
    tier: 'TOP_EUROPEAN_LEAGUE',
    espnSlug: 'tur.1',
    apiFootballId: 203,
    oddsApiSportKey: 'soccer_turkey_super_league'
  },
  {
    id: 'sco_1',
    name: 'Scottish Premiership',
    shortName: 'Premiership',
    country: 'Escocia',
    tier: 'TOP_EUROPEAN_LEAGUE',
    espnSlug: 'sco.1',
    apiFootballId: 179,
    oddsApiSportKey: 'soccer_spl'
  },

  // Copas Domésticas y Supercopas
  {
    id: 'eng_fa',
    name: 'FA Cup',
    shortName: 'FA Cup',
    country: 'Inglaterra',
    tier: 'DOMESTIC_CUP',
    espnSlug: 'eng.fa',
    apiFootballId: 45,
    oddsApiSportKey: 'soccer_fa_cup',
    isKnockoutDefault: true
  },
  {
    id: 'eng_efl',
    name: 'EFL Cup / Carabao Cup',
    shortName: 'Carabao Cup',
    country: 'Inglaterra',
    tier: 'DOMESTIC_CUP',
    espnSlug: 'eng.league_cup',
    apiFootballId: 48,
    oddsApiSportKey: 'soccer_england_efl_cup',
    isKnockoutDefault: true
  },
  {
    id: 'esp_cdr',
    name: 'Copa del Rey',
    shortName: 'Copa del Rey',
    country: 'España',
    tier: 'DOMESTIC_CUP',
    espnSlug: 'esp.copa_del_rey',
    apiFootballId: 143,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },
  {
    id: 'esp_sc',
    name: 'Supercopa de España',
    shortName: 'Supercopa ESP',
    country: 'España',
    tier: 'DOMESTIC_CUP',
    espnSlug: 'esp.super_cup',
    apiFootballId: 556,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },
  {
    id: 'ita_ci',
    name: 'Coppa Italia',
    shortName: 'Coppa Italia',
    country: 'Italia',
    tier: 'DOMESTIC_CUP',
    espnSlug: 'ita.coppa_italia',
    apiFootballId: 137,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },
  {
    id: 'ger_dfb',
    name: 'DFB-Pokal',
    shortName: 'DFB-Pokal',
    country: 'Alemania',
    tier: 'DOMESTIC_CUP',
    espnSlug: 'ger.dfb_pokal',
    apiFootballId: 81,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },
  {
    id: 'fra_cdf',
    name: 'Coupe de France',
    shortName: 'Coupe France',
    country: 'Francia',
    tier: 'DOMESTIC_CUP',
    espnSlug: 'fra.coupe_de_france',
    apiFootballId: 66,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },
  {
    id: 'ned_cup',
    name: 'KNVB Beker (Copa Holanda)',
    shortName: 'KNVB Beker',
    country: 'Países Bajos',
    tier: 'DOMESTIC_CUP',
    espnSlug: 'ned.cup',
    apiFootballId: 90,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },

  // Competiciones Europeas UEFA
  {
    id: 'uefa_ucl',
    name: 'UEFA Champions League',
    shortName: 'Champions',
    country: 'Europa',
    tier: 'EUROPEAN_CLUB',
    espnSlug: 'uefa.champions',
    apiFootballId: 2,
    oddsApiSportKey: 'soccer_uefa_champs_league'
  },
  {
    id: 'uefa_uel',
    name: 'UEFA Europa League',
    shortName: 'Europa League',
    country: 'Europa',
    tier: 'EUROPEAN_CLUB',
    espnSlug: 'uefa.europa',
    apiFootballId: 3,
    oddsApiSportKey: 'soccer_uefa_europa_league'
  },
  {
    id: 'uefa_uecl',
    name: 'UEFA Conference League',
    shortName: 'Conference',
    country: 'Europa',
    tier: 'EUROPEAN_CLUB',
    espnSlug: 'uefa.europa.conf',
    apiFootballId: 848,
    oddsApiSportKey: 'soccer_uefa_europa_conference_league'
  },
  {
    id: 'uefa_sc',
    name: 'Supercopa de Europa',
    shortName: 'UEFA Super Cup',
    country: 'Europa',
    tier: 'EUROPEAN_CLUB',
    espnSlug: 'uefa.super_cup',
    apiFootballId: 531,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },

  // Principales Copas Internacionales (Libertadores, Sudamericana, Concacaf, Mundial de Clubes)
  {
    id: 'conmebol_lib',
    name: 'CONMEBOL Libertadores',
    shortName: 'Libertadores',
    country: 'Sudamérica',
    tier: 'INTERNATIONAL_CUP',
    espnSlug: 'conmebol.libertadores',
    apiFootballId: 13,
    oddsApiSportKey: 'soccer_conmebol_copa_libertadores'
  },
  {
    id: 'conmebol_sud',
    name: 'CONMEBOL Sudamericana',
    shortName: 'Sudamericana',
    country: 'Sudamérica',
    tier: 'INTERNATIONAL_CUP',
    espnSlug: 'conmebol.sudamericana',
    apiFootballId: 11,
    oddsApiSportKey: 'soccer_conmebol_copa_sudamericana'
  },
  {
    id: 'concacaf_champions',
    name: 'Concacaf Champions Cup',
    shortName: 'Concacaf Cup',
    country: 'Internacional',
    tier: 'INTERNATIONAL_CUP',
    espnSlug: 'concacaf.champions',
    apiFootballId: 16,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },
  {
    id: 'fifa_cwc',
    name: 'Mundial de Clubes FIFA',
    shortName: 'Mundial Clubes',
    country: 'Internacional',
    tier: 'INTERNATIONAL_CUP',
    espnSlug: 'fifa.cwc',
    apiFootballId: 15,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },

  // Ligas Top de América
  {
    id: 'bra_1',
    name: 'Brasileirão Série A',
    shortName: 'Brasileirão',
    country: 'Brasil',
    tier: 'AMERICAS_LEAGUE',
    espnSlug: 'bra.1',
    apiFootballId: 71,
    oddsApiSportKey: 'soccer_brazil_campeonato'
  },
  {
    id: 'arg_1',
    name: 'Liga Profesional Argentina',
    shortName: 'Liga Argentina',
    country: 'Argentina',
    tier: 'AMERICAS_LEAGUE',
    espnSlug: 'arg.1',
    apiFootballId: 128,
    oddsApiSportKey: 'soccer_argentina_primera_division'
  },
  {
    id: 'mex_1',
    name: 'Liga MX',
    shortName: 'Liga MX',
    country: 'México',
    tier: 'AMERICAS_LEAGUE',
    espnSlug: 'mex.1',
    apiFootballId: 262,
    oddsApiSportKey: 'soccer_mexico_ligamx'
  },
  {
    id: 'usa_1',
    name: 'Major League Soccer (MLS)',
    shortName: 'MLS',
    country: 'EE. UU.',
    tier: 'AMERICAS_LEAGUE',
    espnSlug: 'usa.1',
    apiFootballId: 253,
    oddsApiSportKey: 'soccer_usa_mls'
  },

  // Fútbol Chileno
  {
    id: 'chi_1',
    name: 'Primera División de Chile',
    shortName: 'Primera CHI',
    country: 'Chile',
    tier: 'CHILEAN_FOOTBALL',
    espnSlug: 'chi.1',
    apiFootballId: 265,
    oddsApiSportKey: 'soccer_chile_campeonato'
  },
  {
    id: 'chi_2',
    name: 'Primera B de Chile',
    shortName: 'Primera B CHI',
    country: 'Chile',
    tier: 'CHILEAN_FOOTBALL',
    espnSlug: 'chi.2',
    apiFootballId: 266,
    oddsApiSportKey: null
  },
  {
    id: 'chi_copa',
    name: 'Copa Chile',
    shortName: 'Copa Chile',
    country: 'Chile',
    tier: 'CHILEAN_FOOTBALL',
    espnSlug: 'chi.copa_chi',
    apiFootballId: 267,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  },
  {
    id: 'chi_sc',
    name: 'Supercopa de Chile',
    shortName: 'Supercopa CHI',
    country: 'Chile',
    tier: 'CHILEAN_FOOTBALL',
    espnSlug: 'chi.super_cup',
    apiFootballId: 528,
    oddsApiSportKey: null,
    isKnockoutDefault: true
  }
];

export const COUNTRIES = [
  'Todos',
  'Inglaterra',
  'España',
  'Italia',
  'Alemania',
  'Francia',
  'Países Bajos',
  'Portugal',
  'Bélgica',
  'Turquía',
  'Escocia',
  'Europa',
  'Sudamérica',
  'Internacional',
  'Brasil',
  'Argentina',
  'México',
  'EE. UU.',
  'Chile'
];
