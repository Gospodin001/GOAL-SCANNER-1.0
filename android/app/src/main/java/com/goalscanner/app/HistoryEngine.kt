package com.goalscanner.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.exp

internal data class HistoricalMatch(
    val sport: String, val league: String, val home: String, val away: String,
    val kickoff: String, val homeScore: Double, val awayScore: Double, val modelPick: String
) {
    val total: Double get() = homeScore + awayScore
    val actualOutcome: String get() = when {
        homeScore > awayScore -> "home"
        awayScore > homeScore -> "away"
        else -> "draw"
    }
}

internal data class HistoryAnalysis(
    val expectedTotal: Double, val probabilities: List<Pair<Double, Int>>,
    val mainProbability: Int, val homeGames: Int, val awayGames: Int, val h2hGames: Int,
    val h2hOverRate: Int?, val homeHot: Int?, val awayHot: Int?, val reliable: Boolean
)

internal object ApiRequestGate {
    private val mutex = Mutex()
    private var lastRequestAt = 0L
    suspend fun <T> run(block: suspend () -> T): T {
        mutex.lock()
        try {
            val wait = 5100L - (System.currentTimeMillis() - lastRequestAt)
            if (lastRequestAt > 0L && wait > 0L) delay(wait)
            return block()
        } finally {
            lastRequestAt = System.currentTimeMillis()
            mutex.unlock()
        }
    }
}

internal object HistoryEngine {
    private const val PREFS = "goal_scanner_cache"
    private const val PREFIX = "history_day_"
    private const val API = "https://live2sport.com/api/v1/matches"
    private const val DAYS = 30
    private val sportSlugs = listOf("soccer", "hockey", "basketball", "handball")
    private val client = OkHttpClient.Builder().callTimeout(java.time.Duration.ofSeconds(25)).build()

    private fun number(o: JSONObject, vararg keys: String): Double? {
        for (k in keys) {
            if (!o.has(k) || o.isNull(k)) continue
            val v = o.opt(k)
            val n = when (v) {
                is Number -> v.toDouble()
                is String -> v.replace(",", ".").toDoubleOrNull()
                else -> null
            }
            if (n != null && n.isFinite()) return n
        }
        return null
    }

    private fun name(e: JSONObject, a: String, b: String): String {
        val v = e.opt(a) ?: e.opt(b) ?: return ""
        return if (v is JSONObject) v.optString("name", v.optString("short_name", "")) else v.toString()
    }

    private fun score(value: Any?): Pair<Double, Double>? {
        if (value is JSONObject) {
            val h = number(value, "home", "home_score", "home_goals", "home_points")
            val a = number(value, "away", "away_score", "away_goals", "away_points")
            if (h != null && a != null) return h to a
        }
        if (value is String) {
            val ns = Regex("""\d+(?:[.,]\d+)?""").findAll(value)
                .mapNotNull { it.value.replace(",", ".").toDoubleOrNull() }.toList()
            if (ns.size >= 2) return ns[0] to ns[1]
        }
        return null
    }

    private fun sport(e: JSONObject): String? = when (
        (e.opt("sport")?.toString() ?: e.optString("sport_slug", "")).lowercase()
    ) {
        "soccer", "football", "4" -> "football"
        "hockey", "ice hockey", "3" -> "hockey"
        "basketball", "2" -> "basketball"
        "handball", "19" -> "handball"
        else -> null
    }

    private fun parse(e: JSONObject): HistoricalMatch? {
        if (e.optString("status", "") != "finished") return null
        val s = sport(e) ?: return null
        val h = name(e, "home_team", "home_name").trim()
        val a = name(e, "away_team", "away_name").trim()
        if (h.isBlank() || a.isBlank()) return null
        val scoreObj = e.optJSONObject("score")
        val actual = score(scoreObj?.opt("final")) ?: score(e.opt("final_score")) ?: run {
            val hs = number(e, "home_score", "actual_home_score")
            val ascore = number(e, "away_score", "actual_away_score")
            if (hs != null && ascore != null) hs to ascore else null
        } ?: return null
        val kickoff = e.optString("kickoff_utc", e.optString("start_time", ""))
        if (kickoff.isBlank()) return null
        val pick = e.optJSONObject("forecast")?.optString("model_pick", "")?.trim()?.lowercase().orEmpty()
        return HistoricalMatch(s, e.optString("league", e.optString("competition", "")), h, a,
            kickoff, actual.first, actual.second, pick)
    }

    fun read(context: Context): List<HistoricalMatch> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = LocalDate.now(java.time.ZoneId.of("America/New_York"))
        val all = mutableListOf<HistoricalMatch>()
        for (i in 1..DAYS) {
            val dayKey = today.minusDays(i.toLong()).format(DateTimeFormatter.BASIC_ISO_DATE)
            for (slug in sportSlugs) {
                val raw = prefs.getString(PREFIX + dayKey + "_" + slug, null) ?: continue
                val arr = runCatching { JSONArray(raw) }.getOrNull() ?: continue
                for (j in 0 until arr.length()) parse(arr.optJSONObject(j) ?: continue)?.let(all::add)
            }
        }
        return all.distinctBy { "${it.sport}|${it.kickoff}|${it.home}|${it.away}" }
            .sortedByDescending { it.kickoff }
    }

    suspend fun sync(context: Context, progress: (Int, Int) -> Unit): List<HistoricalMatch> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = LocalDate.now(java.time.ZoneId.of("America/New_York"))
        var completed = 0
        val totalRequests = DAYS * sportSlugs.size
        outer@ for (i in 1..DAYS) {
            val day = today.minusDays(i.toLong())
            val dayKey = day.format(DateTimeFormatter.BASIC_ISO_DATE)
            for (slug in sportSlugs) {
                val key = PREFIX + dayKey + "_" + slug
                if (prefs.contains(key)) {
                    completed++
                    progress(completed, totalRequests)
                    continue
                }
                try {
                    val url = API + "?sport=" + slug + "&date=" + day.format(DateTimeFormatter.ISO_LOCAL_DATE) +
                        "&status=finished&limit=250"
                    val req = Request.Builder().url(url).header("User-Agent", "GOAL-SCANNER-OVER/2.1").build()
                    val payload = ApiRequestGate.run {
                        withContext(Dispatchers.IO) {
                            client.newCall(req).execute().use { r ->
                                if (!r.isSuccessful) throw IllegalStateException("HTTP " + r.code)
                                JSONObject(r.body?.string() ?: "{}")
                            }
                        }
                    }
                    val rows = payload.optJSONArray("matches") ?: payload.optJSONArray("events") ?: JSONArray()
                    prefs.edit().putString(key, rows.toString()).apply()
                    completed++
                    progress(completed, totalRequests)
                } catch (_: Exception) {
                    break@outer
                }
            }
        }
        prefs.edit().putLong("history_last_sync", System.currentTimeMillis()).apply()
        return read(context)
    }

    private fun norm(s: String) = s.trim().lowercase()
    private fun teamGames(team: String, s: String, data: List<HistoricalMatch>) =
        data.filter { it.sport == s && (norm(it.home) == norm(team) || norm(it.away) == norm(team)) }
            .sortedByDescending { it.kickoff }

    private fun hot(team: String, s: String, data: List<HistoricalMatch>): Int? {
        val rows = teamGames(team, s, data).take(6)
        if (rows.size < 6 || rows.any { it.modelPick.isBlank() }) return null
        return rows.count { m ->
            val pick = m.modelPick
            val predicted = when {
                pick in listOf("home", "home win", "1", "h") || pick.contains("home win") -> "home"
                pick in listOf("away", "away win", "2", "a") || pick.contains("away win") -> "away"
                pick in listOf("draw", "tie", "x", "d") || pick.contains("draw") -> "draw"
                norm(m.home) == pick -> "home"
                norm(m.away) == pick -> "away"
                else -> "unknown"
            }
            predicted == m.actualOutcome
        }
    }

    private fun mainLine(s: String) = when (s) {
        "football" -> 2.5
        "hockey" -> 5.5
        "basketball" -> 159.5
        else -> 55.5
    }
    private fun lines(s: String) = when (s) {
        "football" -> listOf(1.5, 2.5, 3.5, 4.5, 5.5)
        "hockey" -> listOf(3.5, 4.5, 5.5, 6.5, 7.5)
        "basketball" -> listOf(139.5, 149.5, 159.5, 169.5, 179.5)
        else -> listOf(45.5, 50.5, 55.5, 60.5, 65.5)
    }
    private fun sigma(s: String) = when (s) {
        "football" -> 0.85
        "hockey" -> 1.35
        "basketball" -> 11.0
        else -> 4.2
    }
    private data class Form(val games: List<HistoricalMatch>, val total: Double, val scored: Double, val conceded: Double)
    private fun avg(xs: List<Double>) = if (xs.isEmpty()) 0.0 else xs.average()
    private fun form(team: String, s: String, data: List<HistoricalMatch>): Form {
        val g = teamGames(team, s, data).take(10)
        return Form(g,
            avg(g.map { it.total }),
            avg(g.map { if (norm(it.home) == norm(team)) it.homeScore else it.awayScore }),
            avg(g.map { if (norm(it.home) == norm(team)) it.awayScore else it.homeScore }))
    }

    fun analyze(sport: String, league: String, home: String, away: String, data: List<HistoricalMatch>): HistoryAnalysis? {
        val h = form(home, sport, data)
        val a = form(away, sport, data)
        if (h.games.size < 5 || a.games.size < 5) return null
        val lg = data.filter { it.sport == sport && it.league.equals(league, true) }.take(60)
        val leagueAvg = if (lg.isEmpty()) (h.total + a.total) / 2.0 else avg(lg.map { it.total })
        val muForm = 0.40 * h.total + 0.40 * a.total + 0.20 * leagueAvg
        val mu = 0.25 * (h.scored + a.conceded) + 0.25 * (a.scored + h.conceded) + 0.50 * muForm
        val h2h = data.filter { it.sport == sport &&
            ((norm(it.home) == norm(home) && norm(it.away) == norm(away)) ||
             (norm(it.home) == norm(away) && norm(it.away) == norm(home))) }.take(10)
        val ps = lines(sport).map { line ->
            val z = ((mu - (line + 0.5)) / sigma(sport)).coerceIn(-30.0, 30.0)
            val pTotal = 1.0 / (1.0 + exp(-z))
            val hr = h.games.count { it.total > line }.toDouble() / h.games.size
            val ar = a.games.count { it.total > line }.toDouble() / a.games.size
            val teamRate = (hr + ar) / 2.0
            val h2hRate = if (h2h.isEmpty()) teamRate else h2h.count { it.total > line }.toDouble() / h2h.size
            val pHistory = if (h2h.isEmpty()) teamRate else 0.80 * teamRate + 0.20 * h2hRate
            line to ((0.65 * pTotal + 0.35 * pHistory).coerceIn(0.01, 0.99) * 100).toInt()
        }
        val main = mainLine(sport)
        val mainProb = ps.firstOrNull { it.first == main }?.second ?: 0
        val h2hRate = if (h2h.isEmpty()) null else
            (h2h.count { it.total > main }.toDouble() / h2h.size * 100).toInt()
        val mainZ = ((mu - (main + 0.5)) / sigma(sport)).coerceIn(-30.0, 30.0)
        val pTotalMain = 1.0 / (1.0 + exp(-mainZ))
        val homeRateMain = h.games.count { it.total > main }.toDouble() / h.games.size
        val awayRateMain = a.games.count { it.total > main }.toDouble() / a.games.size
        val teamRateMain = (homeRateMain + awayRateMain) / 2.0
        val h2hRateMain = if (h2h.isEmpty()) teamRateMain else h2h.count { it.total > main }.toDouble() / h2h.size
        val pHistoryMain = if (h2h.isEmpty()) teamRateMain else 0.80 * teamRateMain + 0.20 * h2hRateMain
        val reliable = kotlin.math.abs(pTotalMain - pHistoryMain) <= 0.20
        return HistoryAnalysis(mu, ps, mainProb, h.games.size, a.games.size, h2h.size,
            h2hRate, hot(home, sport, data), hot(away, sport, data), reliable)
    }
}
