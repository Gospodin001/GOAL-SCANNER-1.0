package com.goalscanner.app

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private val Bg = Color(0xFF080D18)
private val Panel = Color(0xFF121C2D)
private val Green = Color(0xFF9BE15D)
private val Muted = Color(0xFF91A0B7)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { GoalScannerScreen() }
    }
}

data class Match(val country:String, val league:String, val home:String, val away:String, val time:String, val tier:Int?)

@Composable
fun GoalScannerScreen() {
    var sport by remember { mutableStateOf("football") }
    var onlyHigh by remember { mutableStateOf(false) }
    var baseUrl by remember { mutableStateOf("http://10.0.2.2:8000") }
    var matches by remember { mutableStateOf(emptyList<Match>()) }
    var message by remember { mutableStateOf("Нажмите «Обновить», чтобы загрузить расписание.") }
    var loading by remember { mutableStateOf(false) }
    var providerInfo by remember { mutableStateOf("Источники ещё не проверены") }
    var accuracyOpen by remember { mutableStateOf(false) }
    var accuracyLoading by remember { mutableStateOf(false) }
    var accuracySummary by remember { mutableStateOf<JSONObject?>(null) }
    var accuracyError by remember { mutableStateOf("") }
    val sports = listOf("football" to "Футбол", "hockey" to "Хоккей", "basketball" to "Баскетбол", "handball" to "Гандбол")
    val scope = rememberCoroutineScope()

    MaterialTheme(colorScheme = darkColorScheme(primary = Green, background = Bg, surface = Panel)) {
        Column(Modifier.fillMaxSize().background(Bg).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("GOAL SCANNER", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Black)
                    Text("SPORTS INTELLIGENCE  •  BETA", color = Muted, fontSize = 10.sp, letterSpacing = 1.4.sp)
                }
                TextButton(onClick = {
                    accuracyOpen = true
                    accuracyLoading = true
                    accuracyError = ""
                    scope.launch {
                        try {
                            val data = withContext(Dispatchers.IO) {
                                val url = baseUrl.trimEnd('/') + "/api/v1/accuracy/summary?sport=" + sport + "&window=20"
                                val req = Request.Builder().url(url).build()
                                val body = OkHttpClient().newCall(req).execute().use { it.body?.string() ?: "{}" }
                                JSONObject(body)
                            }
                            accuracySummary = data
                        } catch (e: Exception) {
                            accuracyError = "Не удалось загрузить статистику: " + (e.message ?: "ошибка сети")
                        } finally { accuracyLoading = false }
                    }
                }) { Text("ТОЧНОСТЬ", color = Green, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                Surface(color = Color(0xFF1E3326), shape = RoundedCornerShape(20.dp)) {
                    Text("● LIVE DATA", color = Green, modifier = Modifier.padding(horizontal=11.dp, vertical=7.dp), fontSize=10.sp)
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                sports.forEach { (key, label) ->
                    val selected = sport == key
                    Surface(color = if (selected) Green else Panel, shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f).clickable { sport = key }) {
                        Text(label, color = if (selected) Bg else Color.White, fontSize = 11.sp,
                            fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical=12.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("Матчи и аналитика", color=Color.White, fontSize=19.sp, fontWeight=FontWeight.Bold)
                    Text("Страны A–Я  •  Лиги 1–3", color=Muted, fontSize=12.sp)
                }
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("HIGH", color=Green, fontSize=11.sp, fontWeight=FontWeight.Bold)
                    Switch(checked=onlyHigh, onCheckedChange={onlyHigh=it}, modifier=Modifier.height(32.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(value=baseUrl, onValueChange={baseUrl=it}, label={Text("Адрес сервера")},
                modifier=Modifier.fillMaxWidth(), singleLine=true, colors=OutlinedTextFieldDefaults.colors(
                    focusedTextColor=Color.White, unfocusedTextColor=Color.White, focusedBorderColor=Green,
                    unfocusedBorderColor=Muted, focusedLabelColor=Green, unfocusedLabelColor=Muted))
            Spacer(Modifier.height(9.dp))
            Button(onClick={
                loading=true
                message="Загрузка..."
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            val req=Request.Builder().url("${baseUrl.trimEnd('/')}/api/v1/scan?sport=$sport").build()
                            val body=OkHttpClient().newCall(req).execute().use { it.body?.string() ?: "{}" }
                            JSONObject(body)
                        }
                        val arr=result.optJSONArray("events")
                        val parsed=mutableListOf<Match>()
                        if (arr!=null) for (i in 0 until arr.length()) {
                            val e=arr.getJSONObject(i)
                            parsed.add(Match(e.optString("country"),e.optString("league"),e.optString("home_name"),
                                e.optString("away_name"),e.optString("start_time"), if(e.isNull("league_tier")) null else e.optInt("league_tier")))
                        }
                        matches=parsed
                        message=result.optString("note","Загрузка завершена")
                        providerInfo="Провайдеры: "+(result.optJSONArray("providers")?.length() ?: 0)
                    } catch (e:Exception) {
                        message="Не удалось подключиться: ${e.message ?: "проверьте адрес сервера"}"
                    } finally { loading=false }
                }
            }, enabled=!loading, modifier=Modifier.fillMaxWidth(), colors=ButtonDefaults.buttonColors(containerColor=Green, contentColor=Bg)) {
                Text(if(loading) "ЗАГРУЖАЕМ..." else "ОБНОВИТЬ МАТЧИ", fontWeight=FontWeight.Black)
            }
            Spacer(Modifier.height(8.dp))
            Text(providerInfo, color=Muted, fontSize=11.sp)
            Text(message, color=Muted, fontSize=12.sp, modifier=Modifier.padding(vertical=8.dp))
            if (onlyHigh) Text("HIGH пока не формируется: модель не откалибрована на исторических данных.", color=Green, fontSize=12.sp)
            LazyColumn(verticalArrangement=Arrangement.spacedBy(9.dp)) {
                items(matches) { m ->
                    Surface(color=Panel, shape=RoundedCornerShape(16.dp), modifier=Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Text(m.country.ifBlank{"Страна не указана"}, color=Green, fontSize=11.sp, fontWeight=FontWeight.Bold, modifier=Modifier.weight(1f))
                                Text(m.time.take(16).replace("T"," "), color=Muted, fontSize=11.sp)
                            }
                            Spacer(Modifier.height(7.dp))
                            Text("${m.home}  —  ${m.away}", color=Color.White, fontWeight=FontWeight.Bold, fontSize=15.sp)
                            Text("${m.league}  •  ${m.tier?.let{"Дивизион $it"} ?: "Уровень не подтверждён"}", color=Muted, fontSize=11.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text("Без подтверждённых данных прогнозы и коэффициенты не показываются.", color=Muted, fontSize=10.sp)
        }
        if (accuracyOpen) {
            val data = accuracySummary
            AlertDialog(
                onDismissRequest = { accuracyOpen = false },
                containerColor = Panel,
                title = { Text("ТОЧНОСТЬ ПРОГНОЗОВ", color = Color.White, fontWeight = FontWeight.Black) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text("Вид спорта: " + sports.first { it.first == sport }.second, color = Green)
                        when {
                            accuracyLoading -> Text("Загружаем статистику…", color = Muted)
                            accuracyError.isNotBlank() -> Text(accuracyError, color = Color(0xFFFF8A80))
                            data == null -> Text("Статистика пока недоступна.", color = Muted)
                            else -> {
                                val pct = if (data.isNull("winner_accuracy_pct")) "—" else data.optDouble("winner_accuracy_pct").toString() + "%"
                                val l6 = data.optJSONObject("last_6")
                                val l6pct = if (l6 == null || l6.isNull("accuracy_pct")) "—" else l6.optDouble("accuracy_pct").toString() + "%"
                                Text("Последние 6: " + (l6?.optInt("correct") ?: 0) + "/" + (l6?.optInt("settled") ?: 0) + " • " + l6pct, color = Color.White)
                                Text("Последние 20: " + data.optInt("winner_correct") + "/" + data.optInt("settled") + " • " + pct, color = Color.White)
                                Text("Текущая серия верных: " + data.optInt("current_correct_streak"), color = Green)
                                Text("Точность тоталов: " + (if (data.isNull("totals_accuracy_pct")) "—" else data.optDouble("totals_accuracy_pct").toString() + "%"), color = Color.White)
                                Text("Зафиксировано прогнозов: " + data.optInt("recorded") + "; ожидают результата: " + data.optInt("pending"), color = Muted)
                                Text("Показатель рассчитывается только по сохранённым прогнозам с подтверждённым итоговым счётом.", color = Muted, fontSize = 11.sp)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { accuracyOpen = false }) { Text("ЗАКРЫТЬ", color = Green) } }
            )
        }
    }
}
