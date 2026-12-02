package com.example.data.remote

import android.util.Log
import com.example.BuildConfig
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

interface EspnSoccerService {
    @GET("apis/site/v2/sports/soccer/{league}/scoreboard")
    suspend fun getScoreboard(
        @Path("league") leagueSlug: String,
        @Query("dates") dates: String? = null
    ): Response<EspnScoreboardDto>

    @GET("apis/site/v2/sports/soccer/{league}/summary")
    suspend fun getMatchSummary(
        @Path("league") leagueSlug: String,
        @Query("event") eventId: String
    ): Response<EspnSummaryDto>

    @GET("apis/site/v2/sports/soccer/{league}/teams/{teamId}/schedule")
    suspend fun getTeamSchedule(
        @Path("league") leagueSlug: String,
        @Path("teamId") teamId: String
    ): Response<EspnTeamScheduleDto>

    @GET("apis/site/v2/sports/soccer/{league}/teams/{teamId}")
    suspend fun getTeamDetail(
        @Path("league") leagueSlug: String,
        @Path("teamId") teamId: String
    ): Response<EspnTeamDetailResponseDto>
}

interface ApiFootballService {
    @GET("fixtures")
    suspend fun getFixtures(
        @Query("date") date: String? = null,
        @Query("live") live: String? = null,
        @Query("league") leagueId: Int? = null,
        @Query("season") season: Int? = null
    ): Response<ApiFootballFixturesResponseDto>

    @GET("fixtures")
    suspend fun getLiveFixtures(
        @Query("live") live: String = "all"
    ): Response<ApiFootballFixturesResponseDto>

    @GET("fixtures/statistics")
    suspend fun getFixtureStatistics(
        @Query("fixture") fixtureId: String
    ): Response<ApiFootballStatisticsResponseDto>

    @GET("fixtures/events")
    suspend fun getFixtureEvents(
        @Query("fixture") fixtureId: String
    ): Response<ApiFootballEventsResponseDto>
}

interface SportmonksService {
    @GET("livescores/inplay")
    suspend fun getInPlayLivescores(
        @Query("include") include: String = "participants;scores;statistics;events;league;state;periods"
    ): Response<SportmonksLivescoresResponseDto>
}

interface SportradarService {
    @GET("soccer/trial/v4/{locale}/schedules/live/summaries.json")
    suspend fun getLiveSummaries(
        @Path("locale") locale: String = "es"
    ): Response<SportradarLiveSummariesResponseDto>
}

interface OddsApiService {
    @GET("sports/{sportKey}/odds")
    suspend fun getSportOdds(
        @Path("sportKey") sportKey: String,
        @Query("regions") regions: String = "eu",
        @Query("markets") markets: String = "h2h,totals",
        @Query("oddsFormat") oddsFormat: String = "decimal"
    ): Response<List<OddsEventDto>>
}

object NetworkClientFactory {
    private const val API_FOOTBALL_BASE_URL = "https://v3.football.api-sports.io/"
    private const val SPORTMONKS_BASE_URL = "https://api.sportmonks.com/v3/football/"
    private const val SPORTRADAR_BASE_URL = "https://api.sportradar.com/"
    private const val ODDS_API_BASE_URL = "https://api.the-odds-api.com/v4/"
    private const val ESPN_BASE_URL = "https://site.api.espn.com/"

    val moshi: Moshi by lazy {
        Moshi.Builder()
            .add(FlexibleScalarJsonAdapter())
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    private val moshiConverterFactory: MoshiConverterFactory by lazy {
        MoshiConverterFactory.create(moshi)
    }

    private val baseOkHttpClient: OkHttpClient by lazy {
        val logging = HttpLoggingInterceptor { message ->
            Log.d("RadarHttp", ApiKeyConfig.sanitizeLogLine(message))
        }.apply {
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BASIC
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
            redactHeader("x-apisports-key")
            redactHeader("x-api-key")
            redactHeader("Authorization")
        }

        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("Accept", "application/json")
                    .header("User-Agent", "FootballRadarAI-Android/1.0")
                    .build()
                chain.proceed(req)
            }
            .addInterceptor(logging)
            .build()
    }

    private fun headerAuthClient(headerName: String, keyProvider: () -> String?): OkHttpClient {
        val authInterceptor = Interceptor { chain ->
            val key = keyProvider()
            val builder = chain.request().newBuilder()
            if (!key.isNullOrBlank()) {
                builder.header(headerName, key)
            }
            chain.proceed(builder.build())
        }
        return baseOkHttpClient.newBuilder()
            .addInterceptor(authInterceptor)
            .build()
    }

    private fun queryAuthClient(paramName: String, keyProvider: () -> String?): OkHttpClient {
        val authInterceptor = Interceptor { chain ->
            val original = chain.request()
            val key = keyProvider()
            val request = if (!key.isNullOrBlank()) {
                val urlWithKey = original.url.newBuilder()
                    .setQueryParameter(paramName, key)
                    .build()
                original.newBuilder().url(urlWithKey).build()
            } else {
                original
            }
            chain.proceed(request)
        }
        return baseOkHttpClient.newBuilder()
            .addInterceptor(authInterceptor)
            .build()
    }

    fun <T> createService(baseUrl: String, client: OkHttpClient, serviceClass: Class<T>): T {
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(moshiConverterFactory)
            .build()
            .create(serviceClass)
    }

    val espnService: EspnSoccerService by lazy {
        createService(ESPN_BASE_URL, baseOkHttpClient, EspnSoccerService::class.java)
    }

    val apiFootballService: ApiFootballService by lazy {
        val client = headerAuthClient("x-apisports-key") { ApiKeyConfig.apiFootballKeyOrNull() }
        createService(API_FOOTBALL_BASE_URL, client, ApiFootballService::class.java)
    }

    val sportmonksService: SportmonksService by lazy {
        val client = queryAuthClient("api_token") { ApiKeyConfig.sportmonksTokenOrNull() }
        createService(SPORTMONKS_BASE_URL, client, SportmonksService::class.java)
    }

    val sportradarService: SportradarService by lazy {
        val client = headerAuthClient("x-api-key") { ApiKeyConfig.sportradarKeyOrNull() }
        createService(SPORTRADAR_BASE_URL, client, SportradarService::class.java)
    }

    val oddsApiService: OddsApiService by lazy {
        val client = queryAuthClient("apiKey") { ApiKeyConfig.oddsApiKeyOrNull() }
        createService(ODDS_API_BASE_URL, client, OddsApiService::class.java)
    }
}
