package com.atemremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.atemremote.AppSettings
import com.atemremote.SourceBank
import com.atemremote.SwitcherViewModel
import com.atemremote.atem.AtemClient
import com.atemremote.atem.AtemState
import com.atemremote.atem.ConnectionStatus
import com.atemremote.atem.MeState
import com.atemremote.atem.TransitionStyle

@Composable
fun SwitcherScreen(vm: SwitcherViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val meIdx by vm.selectedMe.collectAsStateWithLifecycle()
    var showSettings by remember { mutableStateOf(settings.host.isBlank()) }

    val me = s.me(meIdx) ?: MeState(meIdx)
    val client = vm.client
    val live = s.status == ConnectionStatus.CONNECTED

    MaterialTheme(colorScheme = darkColorScheme()) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Panel.Bg)
                .safeDrawingPadding()
                .padding(8.dp),
        ) {
            TopBar(s, meIdx, onSelectMe = vm::selectMe, onSettings = { showSettings = true })
            Spacer(Modifier.height(6.dp))

            Row(Modifier.fillMaxWidth().weight(1f)) {
                // ------------------------------------------------ Barramentos (ênfase)
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    val banks = remember(s.inputs, meIdx, settings.bankSize) {
                        vm.banksFor(s, meIdx, settings.bankSize)
                    }
                    var bank by remember(meIdx) { mutableIntStateOf(0) }
                    val current = banks.getOrNull(bank.coerceIn(0, (banks.size - 1).coerceAtLeast(0)))
                    val slots = settings.bankSize

                    if (current == null) {
                        Box(Modifier.fillMaxWidth().weight(2f), contentAlignment = Alignment.Center) {
                            Text(
                                when (s.status) {
                                    ConnectionStatus.DISCONNECTED -> "Desconectado — toque em ⚙ para configurar o IP"
                                    else -> "Aguardando fontes do switcher…"
                                },
                                color = Panel.TextDim, fontSize = 16.sp,
                            )
                        }
                    } else {
                        BusRow(
                            title = "PROGRAM", color = Panel.Red, bank = current, slots = slots,
                            active = me.program, activeLabel = sourceLabel(s, me.program),
                            requireLongPress = settings.protectProgram, enabled = live,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        ) { id -> client.program(meIdx, id) }
                        Spacer(Modifier.height(10.dp))
                        BusRow(
                            title = "PREVIEW", color = Panel.Green, bank = current, slots = slots,
                            active = me.preview, activeLabel = sourceLabel(s, me.preview),
                            requireLongPress = false, enabled = live,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        ) { id -> client.preview(meIdx, id) }
                    }
                    Spacer(Modifier.height(8.dp))
                    BankSelector(banks, bank, me) { bank = it }
                    Spacer(Modifier.height(8.dp))
                    KeyerStrip(s, me, meIdx, client, live)
                }

                Spacer(Modifier.width(10.dp))

                // ------------------------------------------------ Bloco de transição
                TransitionBlock(
                    me = me, meIdx = meIdx, client = client, live = live,
                    leverTop = vm.tbarTop[meIdx] ?: false,
                    onLeverEnd = { vm.tbarTop[meIdx] = it },
                    modifier = Modifier.width(250.dp).fillMaxHeight(),
                )
            }
        }

        if (showSettings) {
            SettingsDialog(
                current = settings, status = s.status, error = s.lastError,
                onSave = { newSettings, reconnect -> vm.saveSettings(newSettings, reconnect) },
                onDisconnect = { vm.disconnect() },
                onDismiss = { showSettings = false },
            )
        }
    }
}

private fun sourceLabel(s: AtemState, id: Int): String {
    if (id < 0) return "—"
    val info = s.inputs[id] ?: return id.toString()
    return if (info.longName.isNotBlank() && info.longName != info.shortName)
        "${info.shortName} · ${info.longName}" else info.shortName
}

// ============================================================================ Topo

@Composable
private fun TopBar(s: AtemState, meIdx: Int, onSelectMe: (Int) -> Unit, onSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        val (dot, label) = when (s.status) {
            ConnectionStatus.CONNECTED -> Panel.Green to "ONLINE"
            ConnectionStatus.SYNCING -> Panel.Amber to "SINCRONIZANDO"
            ConnectionStatus.CONNECTING -> Panel.Amber to "CONECTANDO"
            ConnectionStatus.DISCONNECTED -> Panel.Red to "OFFLINE"
        }
        Box(Modifier.size(12.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(label, color = Panel.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(
                (s.productName.ifBlank { "ATEM" } + if (s.host.isNotBlank()) "  ·  ${s.host}" else ""),
                color = Panel.TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(16.dp))
        if (s.lastError != null && s.status != ConnectionStatus.CONNECTED) {
            Text(s.lastError, color = Panel.Amber, fontSize = 11.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        } else {
            Spacer(Modifier.weight(1f))
        }
        val meCount = s.meCount.coerceAtLeast(1)
        if (meCount > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (i in 0 until meCount) {
                    PanelButton(
                        text = "M/E ${i + 1}", litColor = Panel.Blue, lit = i == meIdx,
                        textSize = 13.sp, modifier = Modifier.width(70.dp).height(36.dp),
                    ) { onSelectMe(i) }
                }
            }
            Spacer(Modifier.width(10.dp))
        }
        PanelButton(
            text = "⚙", litColor = Panel.TextDim, lit = false, textSize = 18.sp,
            modifier = Modifier.size(width = 48.dp, height = 36.dp),
        ) { onSettings() }
    }
}

// ============================================================================ Barramentos

@Composable
private fun BusRow(
    title: String,
    color: Color,
    bank: SourceBank,
    slots: Int,
    active: Int,
    activeLabel: String,
    requireLongPress: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = color, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
            Spacer(Modifier.width(10.dp))
            Text(activeLabel, color = Panel.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (requireLongPress) {
                Spacer(Modifier.width(8.dp))
                Text("(toque longo)", color = Panel.TextDim, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in 0 until slots) {
                val src = bank.sources.getOrNull(i)
                if (src == null) {
                    Spacer(Modifier.weight(1f))
                } else {
                    androidx.compose.runtime.key(src.id) {
                        PanelButton(
                            text = src.shortName.ifBlank { src.id.toString() },
                            sub = src.longName,
                            litColor = color,
                            lit = src.id == active,
                            requireLongPress = requireLongPress,
                            enabled = enabled,
                            textSize = 18.sp,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        ) { onSelect(src.id) }
                    }
                }
            }
        }
    }
}

@Composable
private fun BankSelector(banks: List<SourceBank>, selected: Int, me: MeState, onSelect: (Int) -> Unit) {
    if (banks.size <= 1) return
    Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        banks.forEachIndexed { i, b ->
            val ind = buildList {
                if (b.sources.any { it.id == me.program }) add(Panel.Red)
                if (b.sources.any { it.id == me.preview }) add(Panel.Green)
            }
            PanelButton(
                text = b.label, litColor = Panel.Amber, lit = i == selected, textSize = 12.sp,
                indicators = ind, modifier = Modifier.weight(1f).fillMaxHeight(),
            ) { onSelect(i) }
        }
    }
}

// ============================================================================ Keyers / DSK

@Composable
private fun KeyerStrip(s: AtemState, me: MeState, meIdx: Int, client: AtemClient, live: Boolean) {
    Row(
        Modifier.fillMaxWidth().height(52.dp).horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SectionLabel("PRÓX.\nTRANS")
        val sel = me.nextSelection
        fun toggle(bit: Int) {
            val mask = sel xor (1 shl bit)
            if (mask != 0) client.nextSelection(meIdx, mask)
        }
        SmallBtn("BKGD", Panel.Amber, sel and 1 != 0, live) { toggle(0) }
        for (k in 0 until me.keyCount) {
            SmallBtn("KEY ${k + 1}", Panel.Amber, sel and (1 shl (k + 1)) != 0, live) { toggle(k + 1) }
        }

        if (me.keyCount > 0) {
            Spacer(Modifier.width(8.dp))
            SectionLabel("ON\nAIR")
            for (k in 0 until me.keyCount) {
                val on = me.keyOnAir.getOrElse(k) { false }
                SmallBtn("KEY ${k + 1}", Panel.Red, on, live) { client.keyOnAir(meIdx, k, !on) }
            }
        }

        // DSKs só fazem sentido no M/E de programa principal (M/E 1)
        if (meIdx == 0 && s.dsks.isNotEmpty()) {
            for (d in s.dsks) {
                Spacer(Modifier.width(8.dp))
                SectionLabel("DSK\n${d.index + 1}")
                SmallBtn("TIE", Panel.Amber, d.tie, live) { client.dskTie(d.index, !d.tie) }
                SmallBtn("CUT", Panel.Red, d.onAir && !d.inTransition, live) { client.dskOnAir(d.index, !d.onAir) }
                SmallBtn("AUTO", Panel.Red, d.inTransition, live, blink = d.inTransition) { client.dskAuto(d.index) }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, color = Panel.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold, lineHeight = 11.sp)
}

@Composable
private fun SmallBtn(text: String, color: Color, lit: Boolean, enabled: Boolean, blink: Boolean = false, onPress: () -> Unit) {
    PanelButton(
        text = text, litColor = color, lit = lit, enabled = enabled, blink = blink, textSize = 12.sp,
        modifier = Modifier.width(64.dp).fillMaxHeight(),
    ) { onPress() }
}

// ============================================================================ Bloco de transição

@Composable
private fun TransitionBlock(
    me: MeState,
    meIdx: Int,
    client: AtemClient,
    live: Boolean,
    leverTop: Boolean,
    onLeverEnd: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Panel.Surface)
            .padding(8.dp),
    ) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // Estilo da transição
            Row(Modifier.fillMaxWidth().height(34.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StyleBtn(TransitionStyle.MIX, me, meIdx, client, live)
                StyleBtn(TransitionStyle.DIP, me, meIdx, client, live)
                StyleBtn(TransitionStyle.WIPE, me, meIdx, client, live)
            }
            Row(Modifier.fillMaxWidth().height(34.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StyleBtn(TransitionStyle.DVE, me, meIdx, client, live)
                StyleBtn(TransitionStyle.STING, me, meIdx, client, live)
            }

            // Rate (frames) do estilo selecionado
            val rate = me.rateFor(me.nextStyle)
            Row(
                Modifier.fillMaxWidth().height(34.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PanelButton("−", Panel.TextDim, false, Modifier.weight(1f).fillMaxHeight(),
                    enabled = live && rate != null) {
                    if (rate != null) client.rate(meIdx, me.nextStyle, rate - 1)
                }
                Column(Modifier.weight(1.4f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("RATE", color = Panel.TextDim, fontSize = 9.sp)
                    Text(rate?.let { "${it}f" } ?: "—", color = Panel.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                PanelButton("+", Panel.TextDim, false, Modifier.weight(1f).fillMaxHeight(),
                    enabled = live && rate != null) {
                    if (rate != null) client.rate(meIdx, me.nextStyle, rate + 1)
                }
            }

            PanelButton(
                "PREV TRANS", Panel.Amber, me.previewTransition, Modifier.fillMaxWidth().height(32.dp),
                enabled = live, textSize = 12.sp,
            ) { client.previewTransition(meIdx, !me.previewTransition) }

            Spacer(Modifier.weight(0.1f))

            // CUT e AUTO — os botões principais
            PanelButton(
                "CUT", Panel.White, false, Modifier.fillMaxWidth().weight(1f),
                enabled = live, textSize = 26.sp,
            ) { client.cut(meIdx) }
            PanelButton(
                "AUTO", Panel.Red, me.inTransition, Modifier.fillMaxWidth().weight(1f),
                enabled = live, textSize = 26.sp,
                sub = if (me.inTransition) "${me.remainingFrames}f" else null,
            ) { client.auto(meIdx) }

            PanelButton(
                "FTB", Panel.Red, me.ftbBlack || me.ftbInTransition,
                Modifier.fillMaxWidth().height(44.dp),
                enabled = live, blink = me.ftbBlack, requireLongPress = true,
                sub = "segure", textSize = 15.sp,
            ) { client.fadeToBlack(meIdx) }
        }

        Spacer(Modifier.width(8.dp))

        Column(Modifier.width(62.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("T-BAR", color = Panel.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            androidx.compose.runtime.key(meIdx) {
                TBar(
                    me = me,
                    leverTop = leverTop,
                    onPosition = { if (live) client.tbar(meIdx, it) },
                    onLeverEnd = onLeverEnd,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            }
        }
    }
}

@Composable
private fun RowScope.StyleBtn(style: Int, me: MeState, meIdx: Int, client: AtemClient, live: Boolean) {
    PanelButton(
        TransitionStyle.labels[style], Panel.Amber, me.nextStyle == style,
        Modifier.weight(1f).fillMaxHeight(), enabled = live, textSize = 12.sp,
    ) { client.nextStyle(meIdx, style) }
}

// ============================================================================ Configurações

@Composable
private fun SettingsDialog(
    current: AppSettings,
    status: ConnectionStatus,
    error: String?,
    onSave: (AppSettings, Boolean) -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    var host by remember { mutableStateOf(current.host) }
    var port by remember { mutableStateOf(current.port.toString()) }
    var bankSize by remember { mutableIntStateOf(current.bankSize) }
    var protect by remember { mutableStateOf(current.protectProgram) }

    fun build() = AppSettings(
        host = host.trim(),
        port = port.toIntOrNull()?.coerceIn(1, 65535) ?: AtemClient.DEFAULT_PORT,
        bankSize = bankSize,
        protectProgram = protect,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Conexão com o switcher") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = host, onValueChange = { host = it },
                        label = { Text("IP do ATEM") }, singleLine = true,
                        placeholder = { Text("192.168.10.240") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.weight(2f),
                    )
                    OutlinedTextField(
                        value = port, onValueChange = { port = it.filter(Char::isDigit).take(5) },
                        label = { Text("Porta") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Text("Status: ${status.name}" + (error?.let { " — $it" } ?: ""), fontSize = 12.sp)

                Text("Botões por banco", fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (n in listOf(6, 8, 10, 12, 16, 20)) {
                        PanelButton(
                            n.toString(), Panel.Amber, bankSize == n, textSize = 13.sp,
                            modifier = Modifier.size(width = 44.dp, height = 34.dp),
                        ) { bankSize = n }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Proteger PROGRAM", fontSize = 13.sp)
                        Text("Exige toque longo para cortar direto no PGM", fontSize = 11.sp, color = Panel.TextDim)
                    }
                    Switch(checked = protect, onCheckedChange = { protect = it })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(build(), true); onDismiss() }) { Text("Conectar") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onDisconnect() }) { Text("Desconectar") }
                TextButton(onClick = { onSave(build(), false); onDismiss() }) { Text("Salvar") }
            }
        },
    )
}
