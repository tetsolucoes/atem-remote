package com.atemremote

import android.app.Application
import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.AndroidViewModel
import com.atemremote.atem.AtemClient
import com.atemremote.atem.AtemState
import com.atemremote.atem.InputInfo
import com.atemremote.atem.InternalPortType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val host: String = "",
    val port: Int = AtemClient.DEFAULT_PORT,
    val bankSize: Int = 10,
    /** Exige toque longo no barramento PROGRAM (evita corte acidental). */
    val protectProgram: Boolean = false,
)

data class SourceBank(val label: String, val sources: List<InputInfo>)

class SwitcherViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("atem_remote", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(AtemState())
    val state: StateFlow<AtemState> = _state.asStateFlow()

    val client = AtemClient { _state.value = it }

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _selectedMe = MutableStateFlow(prefs.getInt("me", 0))
    val selectedMe: StateFlow<Int> = _selectedMe.asStateFlow()

    /** Posição física da alavanca do T-bar por M/E (true = em cima). */
    val tbarTop = mutableStateMapOf<Int, Boolean>()

    private var paused = true

    private fun loadSettings() = AppSettings(
        host = prefs.getString("host", "") ?: "",
        port = prefs.getInt("port", AtemClient.DEFAULT_PORT),
        bankSize = prefs.getInt("bankSize", 10),
        protectProgram = prefs.getBoolean("protectProgram", false),
    )

    fun saveSettings(s: AppSettings, reconnect: Boolean) {
        val old = _settings.value
        _settings.value = s
        prefs.edit()
            .putString("host", s.host)
            .putInt("port", s.port)
            .putInt("bankSize", s.bankSize)
            .putBoolean("protectProgram", s.protectProgram)
            .apply()
        if (reconnect || old.host != s.host || old.port != s.port) connect()
    }

    fun selectMe(me: Int) {
        _selectedMe.value = me
        prefs.edit().putInt("me", me).apply()
    }

    fun connect() {
        val s = _settings.value
        if (s.host.isBlank()) return
        client.connect(s.host, s.port)
    }

    fun disconnect() = client.disconnect()

    /** Chamado no onStart da Activity. */
    fun resume() {
        if (!paused) return
        paused = false
        connect()
    }

    /** Chamado no onStop: libera a conexão (o switcher tem limite de clientes). */
    fun pause() {
        paused = true
        client.disconnect()
    }

    override fun onCleared() {
        client.disconnect()
    }

    /** Monta os bancos de fontes do M/E: entradas físicas em grupos + banco EXTRA (black, barras, cores, MP, SuperSource, saídas de M/E). */
    fun banksFor(s: AtemState, me: Int, bankSize: Int): List<SourceBank> {
        val hidden = setOf(
            InternalPortType.MEDIA_PLAYER_KEY, InternalPortType.AUXILIARY,
            InternalPortType.MASK, InternalPortType.MULTIVIEWER,
        )
        val all = s.inputs.values.filter { it.availableOn(me) && it.internalPortType !in hidden }
        val external = all.filter { it.isExternal }.sortedBy { it.id }
        val others = all.filter { !it.isExternal }.sortedWith(
            compareBy<InputInfo> { otherOrder(it.internalPortType) }.thenBy { it.id }
        )
        val banks = ArrayList<SourceBank>()
        external.chunked(bankSize.coerceAtLeast(1)).forEach { chunk ->
            banks.add(SourceBank("${chunk.first().id}–${chunk.last().id}", chunk))
        }
        others.chunked(bankSize.coerceAtLeast(1)).forEachIndexed { i, chunk ->
            banks.add(SourceBank(if (i == 0) "EXTRA" else "EXTRA ${i + 1}", chunk))
        }
        return banks
    }

    private fun otherOrder(t: Int) = when (t) {
        InternalPortType.BLACK -> 0
        InternalPortType.COLOR_BARS -> 1
        InternalPortType.COLOR_GENERATOR -> 2
        InternalPortType.MEDIA_PLAYER_FILL -> 3
        InternalPortType.SUPER_SOURCE -> 4
        InternalPortType.ME_OUTPUT -> 5
        else -> 6
    }
}
