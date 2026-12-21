package com.goalscanner.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.exp

private val Bg = Color(0xFF0B1118)
private val Panel = Color(0xFF151F2B)
private val Green = Color(0xFF55E69A)
private val Muted = Color(0xFF9AA9B8)
private val Amber = Color(0xFFFFC66D)
private const val API = "https://live2sport.com/api/v1/matches"
private const val PREFS = "goal_scanner_cache"

private data class LineProbability(val line: Double, val probability: Int)
private data class Fixture(
    val id: String,
    val sport: String,
    val league: String,
    val country: String,
    val home: String,
    val away: String,
    val kickoff: String,
    val expectedTotal: Double?,
    val probabilities: List<LineProbability>
) {
}

private fun mainLine(sport: String): Double = when (sport) {
    "football" -> 2.5
    "hockey" -> 5.5
    "basketball" -> 219.5
    else -> 55.5
}

private fun lines(sport: String): List<Double> = when (sport) {
    "football" -> listOf(1.5, 2.5, 3.5, 4.5, 5.5)
    "hockey" -> listOf(3.5, 4.5, 5.5, 6.5, 7.5)
    "basketball" -> listOf(199.5, 209.5, 219.5, 229.5, 239.5)
    else -> listOf(45.5, 50.5, 55.5, 60.5, 65.5)
}

private fun sigma(sport: String): Double = when (sport) {
    "football" -> 0.85
    "hockey" -> 1.35
    "basketball" -> 11.0
    else -> 4.2
}

private fun overProbability(mean: Double, line: Double, sport: String): Int {
    if (!mean.isFinite() || mean <= 0.0) return 0
    // Preliminary logistic estimate; not historically calibrated.
    val z = (mean - (line + 0.5)) / sigma(sport)
    val p = 1.0 / (1.0 + exp(-z.coerceIn(-30.0, 30.0)))
    return (p * 100.0).toInt().coerceIn(1, 99)
}

private fun number(obj: JSONObject, vararg keys: String): Double? {
    for (key in keys) {
        if (!obj.has(key) || obj.isNull(key)) continue
        val value = obj.opt(key)
        val parsed = when (value) {
            is Number -> value.toDouble()
            is String -> value.replace(",", ".").toDoubleOrNull()
            else -> null
        }
        if (parsed != null && parsed.isFinite()) return parsed
    }
    return null
}

private fun teamName(event: JSONObject, primary: String, secondary: String): String {
    val value = event.opt(primary) ?: event.opt(secondary) ?: return ""
    return if (value is JSONObject) {
        value.optString("name", value.optString("short_name", ""))
    } else value.toString()
}

private fun expectedTotal(event: JSONObject): Double? {
    val forecast = event.optJSONObject("forecast") ?: event
    number(forecast, "predicted_total", "total_points", "expected_total")?.let { return it }
    val score = forecast.opt("predicted_score") ?: event.opt("predicted_score")
    if (score is JSONObject) {
        val home = number(score, "home", "home_score", "home_goals", "home_points")
        val away = number(score, "away", "away_score", "away_goals", "away_points")
        if (home != null && away != null) return home + away
    }
    if (score is String) {
        val values = Regex("""\d+(?:[.,]\d+)?""").findAll(score)
            .mapNotNull { it.value.replace(",", ".").toDoubleOrNull() }.toList()
        if (values.size >= 2) return values[0] + values[1]
    }
    val home = number(forecast, "predicted_home", "home_expected", "home_score")
    val away = number(forecast, "predicted_away", "away_expected", "away_score")
    if (home != null && away != null) return home + away
    return null
}

private fun sportKey(event: JSONObject): String? {
    val raw = (event.opt("sport")?.toString() ?: event.opt("sport_slug")?.toString() ?: "").lowercase()
    return when (raw) {
        "soccer", "football", "4" -> "football"
        "hockey", "ice hockey", "3" -> "hockey"
        "basketball", "2" -> "basketball"
        "handball", "19" -> "handball"
        else -> null
    }
}

private fun isAdultCompetition(event: JSONObject, league: String, home: String, away: String): Boolean {
    val text = (league + " " + home + " " + away + " " + event.optString("category")).lowercase()
    val blocked = listOf(
        "women", "woman", "female", "ladies", "girls", "youth", "junior",
        "academy", "reserve", " u17", " u18", " u19", " u20", " u21", " u23",
        "under-17", "under-18", "under-19", "under-20", "under-21", "under-23",
        "wfc", " b team", " b-team", "u-17", "u-18", "u-19", "u-20", "u-21", "u-23",
        "жен", "дев", "молод", "юниор", "резерв", "академ", "до 17", "до 18", "до 19", "до 20", "до 21", "до 23"
    )
    return blocked.none { text.contains(it) }
}

private fun isStillUpcoming(value: String): Boolean {
    return runCatching { java.time.Instant.parse(value).isAfter(java.time.Instant.now()) }.getOrDefault(false)
}

private fun localKickoff(value: String): String {
    return try {
        val instant = java.time.Instant.parse(value)
        java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm")
            .withZone(ZoneId.systemDefault()).format(instant)
    } catch (_: Exception) {
        value.replace("T", " ").take(16)
    }
}

private fun parseFixtures(array: JSONArray): List<Fixture> {
    val result = mutableListOf<Fixture>()
    for (i in 0 until array.length()) {
        val e = array.optJSONObject(i) ?: continue
        val status = e.optString("status", "")
        if (status.isNotBlank() && status != "prematch") continue
        val sport = sportKey(e) ?: continue
        val home = teamName(e, "home_team", "home_name").trim()
        val away = teamName(e, "away_team", "away_name").trim()
        val league = e.optString("league", e.optString("competition", "Соревнование")).trim()
        val country = e.optString("country", "").trim()
        if (home.isBlank() || away.isBlank() || !isAdultCompetition(e, league, home, away)) continue
        val kickoff = e.optString("kickoff_utc", e.optString("start_time", ""))
        if (kickoff.isBlank()) continue
        val total = expectedTotal(e)
        val probs = emptyList<LineProbability>()
        result.add(
            Fixture(
                id = e.optString("id", sport + "_" + kickoff + "_" + home + "_" + away),
                sport = sport,
                league = league,
                country = country,
                home = home,
                away = away,
                kickoff = kickoff,
                expectedTotal = total,
                probabilities = probs
            )
        )
    }
    return result.distinctBy { it.id }.sortedBy { it.kickoff }
}

private suspend fun loadFixtures(context: Context, progress: (Int, Int) -> Unit): Pair<List<Fixture>, Boolean> {
    val client = OkHttpClient.Builder().callTimeout(java.time.Duration.ofSeconds(20)).build()
    val combined = JSONArray()
    val start = LocalDate.now(ZoneId.of("America/New_York"))
    val sports = listOf("soccer", "hockey", "basketball", "handball")
    val totalRequests = 4 * sports.size
    var completedRequests = 0
    try {
        for (day in 0..3) {
            val date = start.plusDays(day.toLong()).format(DateTimeFormatter.ISO_LOCAL_DATE)
            for (sport in sports) {
                val url = API + "?sport=" + sport + "&date=" + date + "&status=prematch&limit=250"
                val request = Request.Builder().url(url).header("User-Agent", "GOAL-SCANNER-OVER/2.1").build()
                val payload = ApiRequestGate.run {
                    withContext(Dispatchers.IO) {
                        client.newCall(request).execute().use { response ->
                            if (!response.isSuccessful) throw IllegalStateException("HTTP " + response.code)
                            JSONObject(response.body?.string() ?: "{}")
                        }
                    }
                }
                val rows = payload.optJSONArray("matches") ?: payload.optJSONArray("events") ?: JSONArray()
                for (i in 0 until rows.length()) {
                    val event = rows.optJSONObject(i) ?: continue
                    combined.put(event)
                }
                completedRequests++
                progress(completedRequests, totalRequests)
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("matches", combined.toString())
            .putLong("saved_at", System.currentTimeMillis())
            .apply()
        return parseFixtures(combined) to false
    } catch (error: Exception) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cached = prefs.getString("matches", null)
        if (!cached.isNullOrBlank()) {
            val parsed = parseFixtures(JSONArray(cached))
            if (parsed.isNotEmpty()) return parsed to true
        }
        throw error
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { GoalScannerScreen() }
    }
}

@Composable
private fun GoalScannerScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedSport by remember { mutableStateOf("all") }
    var selectedCountry by remember { mutableStateOf("Все страны") }
    var countryMenuExpanded by remember { mutableStateOf(false) }
    var onlyHigh by remember { mutableStateOf(false) }
    var fixtures by remember { mutableStateOf(emptyList<Fixture>()) }
    var loading by remember { mutableStateOf(false) }
    var stale by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Подключаем спортивные данные…") }
    var lastUpdated by remember { mutableStateOf("") }
    var history by remember { mutableStateOf(emptyList<HistoricalMatch>()) }
    var historyProgress by remember { mutableStateOf("История ещё не загружена") }

    val runScan: suspend () -> Unit = {
        loading = true
        message = "Сканируем 4 вида спорта за 4 дня. Соблюдаем лимит источника."
        try {
            val result = loadFixtures(context) { done, total ->
                message = "Сканирование: $done/$total запросов по видам спорта и датам."
            }
            fixtures = result.first
            stale = result.second
            lastUpdated = if (stale) {
                val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("saved_at", 0L)
                if (saved > 0L) java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.getDefault()).format(java.util.Date(saved)) else ""
            } else {
                java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
            }
            message = if (stale) "Нет свежего ответа. Показан сохранённый список от " + lastUpdated + "."
                else "Проверено 4 календарных дня. Матчей после фильтрации: " + fixtures.size + "."
        } catch (e: Exception) {
            message = "Источник временно недоступен: " + (e.message ?: "ошибка соединения") +
                ". Сохранённые данные не подменяются актуальными."
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        runScan()
        history = HistoryEngine.read(context)
        launch {
            var completedDays = 0
            history = HistoryEngine.sync(context) { done, total ->
                completedDays = done
                historyProgress = "История: $done/$total запросов"
            }
            historyProgress = "История: $completedDays/120 запросов • ${history.size} матчей"
        }
    }

    val analyses = remember(fixtures, history) {
        fixtures.associate { f ->
            f.id to HistoryEngine.analyze(f.sport, f.league, f.home, f.away, history)
        }
    }
    val countries = remember(fixtures) {
        listOf("Все страны") + fixtures.map { it.country }.filter { it.isNotBlank() }
            .distinct().sortedBy { it.lowercase() }
    }
    val visible = fixtures.filter {
        isStillUpcoming(it.kickoff) &&
            (selectedSport == "all" || it.sport == selectedSport) &&
            (selectedCountry == "Все страны" || it.country == selectedCountry) &&
            (!onlyHigh || (analyses[it.id]?.mainProbability ?: 0) >= 70)
    }
    val highCount = fixtures.count {
        isStillUpcoming(it.kickoff) &&
            (selectedSport == "all" || it.sport == selectedSport) &&
            (selectedCountry == "Все страны" || it.country == selectedCountry) &&
            (analyses[it.id]?.mainProbability ?: 0) >= 70
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Green, background = Bg, surface = Panel)) {
        Column(Modifier.fillMaxSize().background(Bg).padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("GOAL SCANNER", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Black)
                    Text("АВТОМАТИЧЕСКИЙ ОТБОР ТБ", color = Green, fontSize = 10.sp, letterSpacing = 1.2.sp)
                }
                Surface(color = if (stale) Color(0xFF46331A) else Color(0xFF163A2B), shape = RoundedCornerShape(18.dp)) {
                    Text(if (stale) "КЭШ" else "LIVE", color = if (stale) Amber else Green,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SportChip("Все", "all", selectedSport, Modifier.weight(1f)) { selectedSport = it }
                SportChip("Футбол", "football", selectedSport, Modifier.weight(1f)) { selectedSport = it }
                SportChip("Хоккей", "hockey", selectedSport, Modifier.weight(1f)) { selectedSport = it }
                SportChip("Баскет.", "basketball", selectedSport, Modifier.weight(1f)) { selectedSport = it }
                SportChip("Гандбол", "handball", selectedSport, Modifier.weight(1f)) { selectedSport = it }
            }
            Spacer(Modifier.height(10.dp))
            Box {
                OutlinedButton(onClick = { countryMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(selectedCountry, color = Color.White)
                }
                DropdownMenu(expanded = countryMenuExpanded, onDismissRequest = { countryMenuExpanded = false }) {
                    countries.forEach { country ->
                        DropdownMenuItem(text = { Text(country) }, onClick = {
                            selectedCountry = country
                            countryMenuExpanded = false
                        })
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Surface(color = Panel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Metric("Матчей", visible.size.toString(), Modifier.weight(1f))
                    Metric("HIGH ≥70%", highCount.toString(), Modifier.weight(1f))
                    Metric("Дней", "4", Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(9.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Только HIGH", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("Основной тотал от 70% по предварительной модели", color = Muted, fontSize = 10.sp)
                }
                Switch(checked = onlyHigh, onCheckedChange = { onlyHigh = it })
            }
            Button(
                onClick = { scope.launch { runScan() } },
                enabled = !loading,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Bg),
                shape = RoundedCornerShape(13.dp)
            ) {
                Text(if (loading) "ОБНОВЛЯЕМ…" else "ЗАПУСТИТЬ СКАНЕР", fontWeight = FontWeight.Black)
            }
            if (loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), color = Green)
            }
            Text(message, color = if (stale) Amber else Muted, fontSize = 11.sp, modifier = Modifier.padding(vertical = 8.dp))
            Text(historyProgress, color = Muted, fontSize = 10.sp, modifier = Modifier.padding(bottom = 7.dp))
            Text("ПРЕДСТОЯЩИЕ МАТЧИ", color = Green, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            if (visible.isEmpty() && !loading) {
                Surface(color = Panel, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("Подходящих матчей пока нет. Источник мог не передать нужную лигу, прогноз или уровень соревнования.",
                        color = Muted, fontSize = 12.sp, modifier = Modifier.padding(14.dp))
                }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.weight(1f)) {
                items(visible, key = { it.id }) { fixture -> MatchCard(fixture, analyses[fixture.id]) }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Источник: Live2Sport.com  •  Оценки предварительные и не прошли историческую калибровку. Коэффициенты на тоталы не передаются.",
                color = Muted, fontSize = 9.sp, modifier = Modifier.fillMaxWidth().clickable {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://live2sport.com/sports-api.php"))) }
                }, textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun SportChip(label: String, value: String, selected: String, modifier: Modifier, onClick: (String) -> Unit) {
    Surface(
        color = if (selected == value) Green else Panel,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.clickable { onClick(value) }
    ) {
        Text(label, color = if (selected == value) Bg else Color.White, fontSize = 10.sp,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 10.dp))
    }
}

@Composable
private fun Metric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = Green, fontSize = 19.sp, fontWeight = FontWeight.Black)
        Text(label, color = Muted, fontSize = 9.sp)
    }
}

@Composable
private fun MatchCard(fixture: Fixture, analysis: HistoryAnalysis?) {
    val sportLabel = when (fixture.sport) {
        "football" -> "⚽ ФУТБОЛ"
        "hockey" -> "🏒 ХОККЕЙ"
        "basketball" -> "🏀 БАСКЕТБОЛ"
        else -> "🤾 ГАНДБОЛ"
    }
    Surface(color = Panel, shape = RoundedCornerShape(15.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(sportLabel + "  •  " + (fixture.country.ifBlank { fixture.league }), color = Green, fontSize = 10.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if ((analysis?.mainProbability ?: 0) >= 70) {
                    Surface(color = Color(0xFF1D4734), shape = RoundedCornerShape(8.dp)) {
                        Text("HIGH", color = Green, fontSize = 9.sp, fontWeight = FontWeight.Black,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp))
                    }
                }
            }
            Spacer(Modifier.height(5.dp))
            Text(fixture.home + "  —  " + fixture.away, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(fixture.league + "  •  " + localKickoff(fixture.kickoff),
                color = Muted, fontSize = 10.sp)
            Spacer(Modifier.height(8.dp))
            if (analysis == null) {
                val providerText = fixture.expectedTotal?.let {
                    "Прогнозный тотал источника: " + String.format(java.util.Locale.US, "%.1f", it) + ". "
                } ?: ""
                Text(providerText + "Недостаточно истории для независимой оценки (нужно минимум 5 игр каждой команды).",
                    color = Amber, fontSize = 11.sp)
            } else {
                Text("Расчётный тотал по форме команд: " +
                    String.format(java.util.Locale.US, "%.1f", analysis.expectedTotal),
                    color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text("Выборка: ${analysis.homeGames} игр хозяев • ${analysis.awayGames} игр гостей • H2H: ${analysis.h2hGames}",
                    color = Muted, fontSize = 9.sp)
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    analysis.probabilities.forEach { p ->
                        val emphasized = p.first == mainLine(fixture.sport)
                        Surface(
                            color = if (emphasized) Color(0xFF1D4734) else Color(0xFF202C39),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(Modifier.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("ТБ " + p.first, color = if (emphasized) Green else Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                Text(p.second.toString() + "%", color = if (p.second >= 70) Green else Muted,
                                    fontSize = 12.sp, fontWeight = FontWeight.Black)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                val h2hText = analysis.h2hOverRate?.let { "H2H ТБ ${mainLine(fixture.sport)}: ${it}%" } ?: "H2H: мало данных"
                val hotText = buildList {
                    if (analysis.homeHot != null) add("${fixture.home}: Hot Trend ${analysis.homeHot}/6")
                    if (analysis.awayHot != null) add("${fixture.away}: Hot Trend ${analysis.awayHot}/6")
                }.joinToString(" • ").ifBlank { "Hot Trend: нет 6 проверяемых прогнозов" }
                Text(h2hText + " • " + hotText, color = if (analysis.homeHot == 6 || analysis.awayHot == 6) Green else Muted, fontSize = 9.sp)
                if (!analysis.reliable) {
                    Text("Компоненты модели заметно расходятся — надёжность снижена.", color = Amber, fontSize = 9.sp)
                }
            }
        }
    }
}
