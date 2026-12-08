package com.atemremote.atem

/**
 * Construtores dos comandos enviados ao switcher.
 * Formato de cada comando: [tamanho u16][0x0000][nome ASCII 4 bytes][dados].
 */
object AtemCommands {

    const val V8_0_1: Long = 131101 // 2.29

    fun build(name: String, data: ByteArray): ByteArray {
        require(name.length == 4)
        val len = 8 + data.size
        val out = ByteArray(len)
        out[0] = (len shr 8).toByte()
        out[1] = len.toByte()
        for (i in 0 until 4) out[4 + i] = name[i].code.toByte()
        System.arraycopy(data, 0, out, 8, data.size)
        return out
    }

    private fun meSource(name: String, me: Int, source: Int) =
        build(name, byteArrayOf(me.toByte(), 0, (source shr 8).toByte(), source.toByte()))

    private fun meOnly(name: String, me: Int) = build(name, byteArrayOf(me.toByte(), 0, 0, 0))

    fun program(me: Int, source: Int) = meSource("CPgI", me, source)
    fun preview(me: Int, source: Int) = meSource("CPvI", me, source)
    fun cut(me: Int) = meOnly("DCut", me)
    fun auto(me: Int) = meOnly("DAut", me)
    fun fadeToBlack(me: Int) = meOnly("FtbA", me)

    /** Posição do T-bar 0..10000. Em 10000 a transição completa. */
    fun transitionPosition(me: Int, position: Int): ByteArray {
        val p = position.coerceIn(0, 10000)
        return build("CTPs", byteArrayOf(me.toByte(), 0, (p shr 8).toByte(), p.toByte()))
    }

    fun nextStyle(me: Int, style: Int) =
        build("CTTp", byteArrayOf(1, me.toByte(), style.toByte(), 0))

    fun nextSelection(me: Int, selectionMask: Int) =
        build("CTTp", byteArrayOf(2, me.toByte(), 0, selectionMask.toByte()))

    fun previewTransition(me: Int, on: Boolean) =
        build("CTPr", byteArrayOf(me.toByte(), if (on) 1 else 0, 0, 0))

    fun transitionRate(me: Int, style: Int, frames: Int): ByteArray? {
        val r = frames.coerceIn(1, 250).toByte()
        return when (style) {
            TransitionStyle.MIX -> build("CTMx", byteArrayOf(me.toByte(), r, 0, 0))
            TransitionStyle.DIP -> build("CTDp", ByteArray(8).also { it[0] = 1; it[1] = me.toByte(); it[2] = r })
            TransitionStyle.WIPE -> build("CTWp", ByteArray(20).also { it[1] = 1; it[2] = me.toByte(); it[3] = r })
            TransitionStyle.DVE -> build("CTDv", ByteArray(20).also { it[1] = 1; it[2] = me.toByte(); it[3] = r })
            else -> null
        }
    }

    fun keyOnAir(me: Int, key: Int, on: Boolean) =
        build("CKOn", byteArrayOf(me.toByte(), key.toByte(), if (on) 1 else 0, 0))

    fun dskOnAir(dsk: Int, on: Boolean) =
        build("CDsL", byteArrayOf(dsk.toByte(), if (on) 1 else 0, 0, 0))

    fun dskTie(dsk: Int, tie: Boolean) =
        build("CDsT", byteArrayOf(dsk.toByte(), if (tie) 1 else 0, 0, 0))

    fun dskAuto(dsk: Int, protocolVersion: Long) =
        if (protocolVersion >= V8_0_1) build("DDsA", byteArrayOf(0, dsk.toByte(), 0, 0))
        else build("DDsA", byteArrayOf(dsk.toByte(), 0, 0, 0))
}
