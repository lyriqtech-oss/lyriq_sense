package com.lyriq.sense

import android.hardware.Sensor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

private val ink = Color(0xFF0A0B10)
private val violet = Color(0xFFC895FA)
private val muted = Color(0xFF9FA3B5)
private val line = Color(0xFF343143)

@Composable
fun SenseHero(active: Int, total: Int, transmitting: Boolean, status: String) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF302044), Color(0xFF181926), ink)))
            .border(1.dp, Color(0xFF514361), RoundedCornerShape(28.dp))
            .padding(22.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Text("✦  LYRIQ  /  SENSE", color = violet,
                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Text("Seu dispositivo.\nEm tempo real.", style = MaterialTheme.typography.headlineMedium,
                color = Color.White, fontWeight = FontWeight.Bold, lineHeight = MaterialTheme.typography.headlineMedium.lineHeight)
            Text("Sensores, posição e módulos em um só lugar.",
                color = Color(0xFFC5C1D0), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SenseHeroMetric("$active / $total", "SENSORES")
                SenseHeroMetric(if (transmitting) "ATIVO" else "LOCAL", "TRANSMISSÃO")
            }
            Text(if (transmitting) status else "Nenhum dado está sendo enviado",
                color = if (transmitting) Color(0xFF8CE0BA) else muted,
                style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SenseHeroMetric(value: String, label: String) {
    Column(
        Modifier.background(Color(0x662B2738), RoundedCornerShape(14.dp))
            .border(1.dp, Color(0xFF534661), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(value, color = Color.White, fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.titleMedium)
        Text(label, color = Color(0xFFB6AFC3), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun SenseNavigation(selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Sensores", "GPS", "Módulos", "MQTT", "Sessões").forEach { tab ->
            val active = selected == tab
            Box(Modifier.clip(RoundedCornerShape(13.dp))
                .background(if (active) violet else Color(0xFF1B1C29))
                .border(1.dp, if (active) violet else line, RoundedCornerShape(13.dp))
                .clickable { onSelect(tab) }
                .padding(horizontal = 17.dp, vertical = 12.dp)) {
                Text(tab, color = if (active) Color(0xFF1F122B) else Color(0xFFC1C0CB),
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}

@Composable
fun SenseSectionTitle(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 5.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(subtitle, color = muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun SenseSensorTile(
    sensor: Sensor,
    enabled: Boolean,
    selected: Boolean,
    details: Boolean,
    unit: String,
    preview: SensorPreview?,
    onView: () -> Unit,
    onToggle: () -> Unit
) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(19.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF191B26)),
        border = androidx.compose.foundation.BorderStroke(1.dp,
            if (selected) Color(0xFF9262BE) else Color(0xFF30313E))) {
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text(sensor.name, style = MaterialTheme.typography.titleMedium,
                        color = Color.White, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (selected) "EM VISUALIZAÇÃO" else sensor.vendor,
                        color = muted, style = MaterialTheme.typography.labelSmall)
                }
                Spacer(Modifier.width(8.dp))
                Box(Modifier.background(if (enabled) Color(0xFF183B34) else Color(0xFF3A2831),
                    RoundedCornerShape(9.dp)).padding(horizontal = 9.dp, vertical = 5.dp)) {
                    Text(if (enabled) "LIGADO" else "DESLIGADO",
                        color = if (enabled) Color(0xFF9DEBC9) else Color(0xFFFFB3C1),
                        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
            if (enabled) {
                if (preview != null) {
                    Text(preview.values.take(3).joinToString("  ·  ") {
                        String.format(Locale.US, "%.3f", it)
                    } + "  $unit", color = Color(0xFFF5E6FF),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("AO VIVO  ·  precisão ${preview.accuracy}", color = Color(0xFF8CE0BA),
                        style = MaterialTheme.typography.labelSmall)
                } else {
                    Text(if (sensor.reportingMode == Sensor.REPORTING_MODE_ONE_SHOT)
                        "Disparo único • toque em Ver leitura" else "Aguardando amostra ou permissão",
                        color = muted, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (details) {
                Text("$unit  •  ${sensor.stringType}", color = muted,
                    style = MaterialTheme.typography.bodySmall, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onView, enabled = enabled) { Text("Ver leitura") }
                TextButton(onClick = onToggle) { Text(if (enabled) "Desligar" else "Ligar") }
            }
        }
    }
}

@Composable
fun SensePanel(
    eyebrow: String,
    title: String,
    status: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF191B26)),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF30313E))) {
        Column(Modifier.padding(19.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Text(eyebrow.uppercase(), color = violet, style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold)
            Text(title, color = Color.White, style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold)
            Text(status, color = muted, style = MaterialTheme.typography.bodySmall)
            content()
        }
    }
}
