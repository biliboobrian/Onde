package app.onde.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onde.data.STATION_COUNTRIES
import app.onde.data.Station
import app.onde.data.errorText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.text.Collator
import java.util.Locale

/** Radios en direct : les stations enregistrées, celles du pays, et la recherche dans l'annuaire. */
@Composable
fun StationsScreen(onBack: () -> Unit) {
    val app = LocalApp.current
    val keyboard = LocalSoftwareKeyboardController.current
    val saved by app.settings.stations.flow.collectAsStateWithLifecycle()
    val playing by app.player.state.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    val query = text.trim()
    val chosen by app.settings.stationCountry.flow.collectAsStateWithLifecycle()
    val here = remember { Locale.getDefault().country.takeIf { it.length == 2 } ?: "FR" }
    val country = chosen.ifEmpty { here }
    val countries = remember(country) {
        val name = { code: String -> Locale("", code).getDisplayCountry(Locale.FRENCH) }
        (STATION_COUNTRIES + here + country).distinct().sortedWith(compareBy(Collator.getInstance(Locale.FRENCH), name))
    }
    val found by produceState<Load<List<Station>>>(Load.Pending, query, country, attempt) {
        value = Load.Pending
        // Laisse finir la frappe avant d'interroger l'annuaire.
        if (query.isNotEmpty()) delay(400)
        value = try { Load.Done(if (query.isEmpty()) app.stations.popular(country) else app.stations.search(query)) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { Load.Failed(errorText(e)) }
    }

    Column {
        ScreenTitle("Radios en direct", onBack)
        Field(text, { text = it }, "Chercher une station", Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp), leading = OndeIcons.search,
            onDone = { keyboard?.hide() },
            trailing = if (text.isEmpty()) null else { { IconBtn(OndeIcons.close, "Effacer", { text = "" }) } })
        LazyColumn(contentPadding = PaddingValues(bottom = BottomSpace)) {
            val row: @Composable (Station) -> Unit = { s ->
                StationRow(s, current = playing.station?.id == s.id, saved = saved.any { it.id == s.id }, onClick = { app.player.play(s) }) { toggleStation(app, s) }
            }
            if (query.isEmpty() && saved.isNotEmpty()) {
                item { Label("Mes stations") }
                items(saved, { "saved:" + it.id }) { row(it) }
            }
            if (query.isEmpty()) item {
                Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 12.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Les plus écoutées", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Picker(countries, country, { Locale("", it).getDisplayCountry(Locale.FRENCH) }, description = "Choisir le pays") { app.settings.stationCountry.value = it }
                }
            }
            when (val f = found) {
                Load.Pending -> item { Loading() }
                is Load.Failed -> item { Message(OndeIcons.offline, "Annuaire indisponible", f.message, "Réessayer") { attempt++ } }
                is Load.Done ->
                    if (f.value.isEmpty()) item { Message(OndeIcons.live, "Aucune station", if (query.isEmpty()) "L'annuaire ne propose rien pour ce pays." else "Rien ne correspond à « $query ».") }
                    else items(f.value, { it.id }) { row(it) }
            }
        }
    }
}

@Composable
private fun StationRow(station: Station, current: Boolean, saved: Boolean, onClick: () -> Unit, onSave: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = Gutter, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Cover(station.logo, Modifier.size(48.dp), OndeIcons.live)
        Column(Modifier.weight(1f)) {
            Text(station.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, color = if (current) Onde.primary else Color.Unspecified)
            if (station.detail.isNotEmpty()) Text(station.detail, color = Onde.muted, fontSize = 14.sp, lineHeight = 19.6.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconBtn(if (saved) OndeIcons.heartFilled else OndeIcons.heart, if (saved) "Retirer de mes stations" else "Ajouter à mes stations", onSave,
            tint = if (saved) Onde.primary else Color.Unspecified)
    }
}
