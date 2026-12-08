package com.atemremote.atem

enum class ConnectionStatus { DISCONNECTED, CONNECTING, SYNCING, CONNECTED }

/** Estilos de transição do ATEM (mesma numeração do protocolo). */
object TransitionStyle {
    const val MIX = 0
    const val DIP = 1
    const val WIPE = 2
    const val DVE = 3
    const val STING = 4
    val labels = listOf("MIX", "DIP", "WIPE", "DVE", "STING")
}

/** Tipos internos de porta (InPr byte 32). */
object InternalPortType {
    const val EXTERNAL = 0
    const val BLACK = 1
    const val COLOR_BARS = 2
    const val COLOR_GENERATOR = 3
    const val MEDIA_PLAYER_FILL = 4
    const val MEDIA_PLAYER_KEY = 5
    const val SUPER_SOURCE = 6
    const val EXTERNAL_DIRECT = 7
    const val ME_OUTPUT = 128
    const val AUXILIARY = 129
    const val MASK = 130
    const val MULTIVIEWER = 131
}

data class InputInfo(
    val id: Int,
    val longName: String,
    val shortName: String,
    val internalPortType: Int,
    /** Bitmask: bit0 = ME1, bit1 = ME2 ... (0xFF quando desconhecido). */
    val meAvailability: Int,
) {
    fun availableOn(me: Int): Boolean = meAvailability == 0xFF || (meAvailability shr me) and 1 == 1
    val isExternal: Boolean get() = internalPortType == InternalPortType.EXTERNAL
}

data class MeState(
    val index: Int,
    val program: Int = -1,
    val preview: Int = -1,
    val inTransition: Boolean = false,
    val handlePosition: Int = 0,
    val remainingFrames: Int = 0,
    val style: Int = TransitionStyle.MIX,
    val nextStyle: Int = TransitionStyle.MIX,
    /** Bitmask: bit0 = BKGD, bit1..4 = KEY1..KEY4 */
    val selection: Int = 1,
    val nextSelection: Int = 1,
    val previewTransition: Boolean = false,
    val mixRate: Int = 0,
    val dipRate: Int = 0,
    val wipeRate: Int = 0,
    val dveRate: Int = 0,
    val ftbBlack: Boolean = false,
    val ftbInTransition: Boolean = false,
    val ftbRate: Int = 0,
    val keyCount: Int = 0,
    val keyOnAir: List<Boolean> = emptyList(),
) {
    fun rateFor(style: Int): Int? = when (style) {
        TransitionStyle.MIX -> mixRate
        TransitionStyle.DIP -> dipRate
        TransitionStyle.WIPE -> wipeRate
        TransitionStyle.DVE -> dveRate
        else -> null
    }
}

data class DskState(
    val index: Int,
    val onAir: Boolean = false,
    val inTransition: Boolean = false,
    val isAuto: Boolean = false,
    val tie: Boolean = false,
    val rate: Int = 0,
)

data class AtemState(
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val host: String = "",
    val productName: String = "",
    val protocolVersion: Long = 0,
    val meCount: Int = 0,
    val dskCount: Int = 0,
    val inputs: Map<Int, InputInfo> = emptyMap(),
    val mes: List<MeState> = emptyList(),
    val dsks: List<DskState> = emptyList(),
    val lastError: String? = null,
) {
    fun me(index: Int): MeState? = mes.getOrNull(index)
    fun inputName(id: Int): String = inputs[id]?.shortName?.ifBlank { null } ?: id.toString()
}
