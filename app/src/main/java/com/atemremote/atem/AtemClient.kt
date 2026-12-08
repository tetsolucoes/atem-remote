package com.atemremote.atem

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Cliente do protocolo de controle ATEM (UDP 9910).
 *
 * Funciona com ATEM Constellation (HD / 4K / 8K) e demais switchers ATEM.
 * Kotlin puro (sem dependências Android) para poder ser testado em JVM.
 *
 * - Uma thread de recepção por sessão (também cuida de timers: hello, timeout, retransmissão).
 * - Envio de comandos por um executor dedicado (nunca bloqueia a UI).
 */
class AtemClient(private val onState: (AtemState) -> Unit) {

    companion object {
        const val DEFAULT_PORT = 9910
        private const val MAX_PACKET_ID = 1 shl 15
        private const val FLAG_ACK_REQUEST = 0x01
        private const val FLAG_NEW_SESSION = 0x02
        private const val FLAG_RETRANSMIT_REQUEST = 0x08
        private const val FLAG_ACK_REPLY = 0x10
        private const val CONNECTION_TIMEOUT_MS = 5000L
        private const val HELLO_RETRY_MS = 1000L
        private const val RETRANSMIT_MS = 80L
        private const val MAX_RETRIES = 12
        private const val MAX_PAYLOAD = 1400

        private val HELLO = byteArrayOf(
            0x10, 0x14, 0x53, 0xAB.toByte(), 0, 0, 0, 0, 0, 0x3A, 0, 0,
            0x01, 0, 0, 0, 0, 0, 0, 0,
        )

        private fun now(): Long = System.nanoTime() / 1_000_000L
        internal fun u8(b: ByteArray, i: Int): Int = b[i].toInt() and 0xFF
        internal fun u16(b: ByteArray, i: Int): Int = (u8(b, i) shl 8) or u8(b, i + 1)
        internal fun u32(b: ByteArray, i: Int): Long =
            (u16(b, i).toLong() shl 16) or u16(b, i + 2).toLong()

        internal fun str(b: ByteArray, from: Int, max: Int): String {
            var end = from
            val limit = minOf(from + max, b.size)
            while (end < limit && b[end].toInt() != 0) end++
            return String(b, from, end - from, Charsets.UTF_8).trim()
        }

        /** true se o pacote [packetId] já está coberto pelo ack [ackId] (com wrap de 15 bits). */
        internal fun isCovered(ackId: Int, packetId: Int): Boolean {
            val tolerance = MAX_PACKET_ID / 2
            val shortlyBefore = packetId < ackId && packetId + tolerance > ackId
            val wrappedBefore = packetId > ackId && packetId > ackId + tolerance
            return packetId == ackId || shortlyBefore || wrappedBefore
        }
    }

    @Volatile
    var state: AtemState = AtemState()
        private set

    @Volatile
    private var session: Session? = null

    // ------------------------------------------------------------------ API pública

    fun connect(host: String, port: Int = DEFAULT_PORT) {
        disconnect()
        val s = Session(host.trim(), port)
        session = s
        s.start()
    }

    fun disconnect() {
        val s = session ?: return
        session = null
        s.stop()
        publish(null, state.copy(status = ConnectionStatus.DISCONNECTED))
    }

    val isConnected: Boolean get() = state.status == ConnectionStatus.CONNECTED

    /** Envia um ou mais comandos (agrupados em um único pacote quando possível). */
    fun send(vararg commands: ByteArray?) {
        val list = commands.filterNotNull()
        if (list.isEmpty()) return
        session?.enqueue(list)
    }

    // ------------------------------------------------------------------ helpers de alto nível

    fun program(me: Int, source: Int) = send(AtemCommands.program(me, source))
    fun preview(me: Int, source: Int) = send(AtemCommands.preview(me, source))
    fun cut(me: Int) = send(AtemCommands.cut(me))
    fun auto(me: Int) = send(AtemCommands.auto(me))
    fun fadeToBlack(me: Int) = send(AtemCommands.fadeToBlack(me))
    fun tbar(me: Int, position: Int) = send(AtemCommands.transitionPosition(me, position))
    fun nextStyle(me: Int, style: Int) = send(AtemCommands.nextStyle(me, style))
    fun nextSelection(me: Int, mask: Int) = send(AtemCommands.nextSelection(me, mask))
    fun previewTransition(me: Int, on: Boolean) = send(AtemCommands.previewTransition(me, on))
    fun rate(me: Int, style: Int, frames: Int) = send(AtemCommands.transitionRate(me, style, frames))
    fun keyOnAir(me: Int, key: Int, on: Boolean) = send(AtemCommands.keyOnAir(me, key, on))
    fun dskOnAir(dsk: Int, on: Boolean) = send(AtemCommands.dskOnAir(dsk, on))
    fun dskTie(dsk: Int, tie: Boolean) = send(AtemCommands.dskTie(dsk, tie))
    fun dskAuto(dsk: Int) = send(AtemCommands.dskAuto(dsk, state.protocolVersion))

    // ------------------------------------------------------------------ internos

    private fun publish(from: Session?, s: AtemState) {
        if (from != null && from !== session) return // sessão antiga: ignora
        state = s
        try {
            onState(s)
        } catch (_: Throwable) {
        }
    }

    private class InFlight(val id: Int, val data: ByteArray, var sentAt: Long, var retries: Int = 0)

    private inner class Session(val host: String, val port: Int) {
        private val lock = Any()
        @Volatile private var alive = true
        private var socket: DatagramSocket? = null
        private var address: InetSocketAddress? = null
        private val sender: ExecutorService = Executors.newSingleThreadExecutor { r ->
            Thread(r, "atem-send").apply { isDaemon = true }
        }
        private val thread = Thread({ run() }, "atem-recv").apply { isDaemon = true }

        // Estado do protocolo (guardado por lock)
        private var established = false
        private var sessionId = 0
        private var nextPacketId = 1
        private var lastReceivedId = 0
        private var lastReceivedAt = 0L
        private var lastHelloAt = 0L
        private var helloAttempts = 0
        private val inFlight = ArrayList<InFlight>()

        // Estado do switcher (somente thread de recepção)
        private var work = AtemState(status = ConnectionStatus.CONNECTING, host = host)

        fun start() {
            publish(this, work)
            thread.start()
        }

        fun stop() {
            alive = false
            synchronized(lock) {
                established = false
                try { socket?.close() } catch (_: Exception) {}
            }
            sender.shutdownNow()
        }

        fun enqueue(cmds: List<ByteArray>) {
            if (!alive) return
            try {
                sender.execute {
                    var batch = ArrayList<ByteArray>()
                    var size = 0
                    for (c in cmds) {
                        if (size + c.size > MAX_PAYLOAD && batch.isNotEmpty()) {
                            sendPacket(batch); batch = ArrayList(); size = 0
                        }
                        batch.add(c); size += c.size
                    }
                    if (batch.isNotEmpty()) sendPacket(batch)
                }
            } catch (_: Exception) {
            }
        }

        private fun run() {
            val sock: DatagramSocket
            try {
                val addr = InetSocketAddress(InetAddress.getByName(host), port)
                sock = DatagramSocket()
                sock.soTimeout = 20
                try { sock.receiveBufferSize = 1 shl 20 } catch (_: Exception) {}
                synchronized(lock) {
                    socket = sock
                    address = addr
                    resetProtocol()
                }
            } catch (e: Exception) {
                work = work.copy(status = ConnectionStatus.DISCONNECTED, lastError = "Endereço inválido: $host")
                publish(this, work)
                return
            }

            sendHello()
            val buf = ByteArray(2048)
            val pkt = DatagramPacket(buf, buf.size)
            while (alive) {
                try {
                    pkt.length = buf.size
                    sock.receive(pkt)
                    handlePacket(buf, pkt.length)
                } catch (_: SocketTimeoutException) {
                } catch (_: Exception) {
                    if (!alive) break
                    try { Thread.sleep(50) } catch (_: InterruptedException) { break }
                }
                if (alive) tick()
            }
            try { sock.close() } catch (_: Exception) {}
        }

        private fun resetProtocol() {
            established = false
            sessionId = 0
            nextPacketId = 1
            lastReceivedId = 0
            lastHelloAt = 0
            inFlight.clear()
        }

        private fun rawSend(p: ByteArray) {
            val s: DatagramSocket
            val a: InetSocketAddress
            synchronized(lock) {
                s = socket ?: return
                a = address ?: return
            }
            try { s.send(DatagramPacket(p, p.size, a)) } catch (_: Exception) {}
        }

        private fun sendHello() {
            synchronized(lock) {
                lastHelloAt = now()
                helloAttempts++
            }
            rawSend(HELLO)
            if (helloAttempts == 4 && !established) {
                work = work.copy(lastError = "Sem resposta de $host:$port — confira IP e rede")
                publish(this, work)
            }
        }

        private fun ackPacket(id: Int): ByteArray {
            val b = ByteArray(12)
            b[0] = (FLAG_ACK_REPLY shl 3).toByte()
            b[1] = 12
            b[2] = (sessionId shr 8).toByte(); b[3] = sessionId.toByte()
            b[4] = (id shr 8).toByte(); b[5] = id.toByte()
            return b
        }

        private fun sendPacket(cmds: List<ByteArray>) {
            val packet: ByteArray = synchronized(lock) {
                if (!established) return
                val id = nextPacketId
                nextPacketId = (nextPacketId + 1) % MAX_PACKET_ID
                val len = 12 + cmds.sumOf { it.size }
                val p = ByteArray(len)
                p[0] = ((FLAG_ACK_REQUEST shl 3) or ((len shr 8) and 0x07)).toByte()
                p[1] = len.toByte()
                p[2] = (sessionId shr 8).toByte(); p[3] = sessionId.toByte()
                p[10] = (id shr 8).toByte(); p[11] = id.toByte()
                var off = 12
                for (c in cmds) { System.arraycopy(c, 0, p, off, c.size); off += c.size }
                inFlight.add(InFlight(id, p, now()))
                p
            }
            rawSend(packet)
        }

        private fun handlePacket(b: ByteArray, size: Int) {
            if (size < 12) return
            val length = u16(b, 0) and 0x07FF
            if (length != size) return
            val flags = u8(b, 0) shr 3
            val remoteId = u16(b, 10)
            val toSend = ArrayList<ByteArray>(2)
            var hasPayload = false
            var newSession = false

            synchronized(lock) {
                lastReceivedAt = now()
                sessionId = u16(b, 2)

                if (flags and FLAG_NEW_SESSION != 0) {
                    established = true
                    helloAttempts = 0
                    lastReceivedId = remoteId
                    toSend.add(ackPacket(remoteId))
                    newSession = true
                } else if (established) {
                    if (flags and FLAG_RETRANSMIT_REQUEST != 0) {
                        val from = u16(b, 6)
                        val idx = inFlight.indexOfFirst { it.id == from }
                        if (idx >= 0) for (i in idx until inFlight.size) {
                            inFlight[i].sentAt = now(); toSend.add(inFlight[i].data)
                        }
                    }
                    if (flags and FLAG_ACK_REQUEST != 0) {
                        val distance = (remoteId - lastReceivedId + MAX_PACKET_ID) % MAX_PACKET_ID
                        if (distance == 1) {
                            lastReceivedId = remoteId
                            hasPayload = length > 12
                            toSend.add(ackPacket(remoteId))
                        } else if (isCovered(lastReceivedId, remoteId)) {
                            toSend.add(ackPacket(lastReceivedId)) // retransmissão de algo que já temos
                        }
                        // pacote adiantado (fora de ordem): descarta, o switcher reenvia
                    }
                    if (flags and FLAG_ACK_REPLY != 0) {
                        val ackId = u16(b, 4)
                        inFlight.removeAll { isCovered(ackId, it.id) }
                    }
                }
            }
            for (p in toSend) rawSend(p)

            if (newSession) {
                work = work.copy(status = ConnectionStatus.SYNCING, lastError = null)
                publish(this, work)
            }
            if (hasPayload) parseCommands(b, 12, length)
        }

        private fun tick() {
            val t = now()
            val toSend = ArrayList<ByteArray>()
            var reconnect = false
            var hello = false
            synchronized(lock) {
                if (established) {
                    if (t - lastReceivedAt > CONNECTION_TIMEOUT_MS) {
                        reconnect = true
                    } else {
                        for (p in inFlight) {
                            if (t - p.sentAt > RETRANSMIT_MS) {
                                if (p.retries >= MAX_RETRIES) { reconnect = true; break }
                                p.retries++; p.sentAt = t; toSend.add(p.data)
                            }
                        }
                    }
                    if (reconnect) resetProtocol()
                } else if (t - lastHelloAt > HELLO_RETRY_MS) {
                    hello = true
                }
            }
            if (reconnect) {
                work = work.copy(status = ConnectionStatus.CONNECTING, lastError = "Conexão perdida, reconectando…")
                publish(this, work)
                sendHello()
                return
            }
            for (p in toSend) rawSend(p)
            if (hello) sendHello()
        }

        // -------------------------------------------------------------- parser de estado

        private fun parseCommands(b: ByteArray, start: Int, end: Int) {
            var off = start
            var s = work
            while (off + 8 <= end) {
                val len = u16(b, off)
                if (len < 8 || off + len > end) break
                val name = String(b, off + 4, 4, Charsets.US_ASCII)
                s = try { apply(s, name, b, off + 8, len - 8) } catch (_: Exception) { s }
                off += len
            }
            if (s !== work) {
                work = s
                publish(this, s)
            }
        }
    }

    // Aplicação de cada comando recebido ao estado (função pura)
    internal fun apply(s: AtemState, name: String, b: ByteArray, d: Int, n: Int): AtemState = when (name) {
        "_ver" -> s.copy(protocolVersion = u32(b, d))
        "_pin" -> s.copy(productName = str(b, d, 40))
        "_top" -> {
            val meCount = u8(b, d)
            val dskCount = u8(b, d + 2)
            s.copy(
                meCount = meCount,
                dskCount = dskCount,
                mes = List(meCount) { i -> s.mes.getOrNull(i) ?: MeState(i) },
                dsks = List(dskCount) { i -> s.dsks.getOrNull(i) ?: DskState(i) },
            )
        }
        "_MeC" -> s.withMe(u8(b, d)) { m ->
            val kc = u8(b, d + 1)
            m.copy(keyCount = kc, keyOnAir = List(kc) { i -> m.keyOnAir.getOrElse(i) { false } })
        }
        "InPr" -> if (n < 26) s else {
            val id = u16(b, d)
            val info = InputInfo(
                id = id,
                longName = str(b, d + 2, 20),
                shortName = str(b, d + 22, 4),
                internalPortType = if (n > 32) u8(b, d + 32) else 0,
                meAvailability = if (n > 35) u8(b, d + 35) else 0xFF,
            )
            s.copy(inputs = s.inputs + (id to info))
        }
        "PrgI" -> s.withMe(u8(b, d)) { it.copy(program = u16(b, d + 2)) }
        "PrvI" -> s.withMe(u8(b, d)) { it.copy(preview = u16(b, d + 2)) }
        "TrPs" -> s.withMe(u8(b, d)) {
            it.copy(inTransition = u8(b, d + 1) == 1, remainingFrames = u8(b, d + 2), handlePosition = u16(b, d + 4))
        }
        "TrSS" -> s.withMe(u8(b, d)) {
            it.copy(style = u8(b, d + 1), selection = u8(b, d + 2), nextStyle = u8(b, d + 3), nextSelection = u8(b, d + 4))
        }
        "TrPr" -> s.withMe(u8(b, d)) { it.copy(previewTransition = u8(b, d + 1) == 1) }
        "TMxP" -> s.withMe(u8(b, d)) { it.copy(mixRate = u8(b, d + 1)) }
        "TDpP" -> s.withMe(u8(b, d)) { it.copy(dipRate = u8(b, d + 1)) }
        "TWpP" -> s.withMe(u8(b, d)) { it.copy(wipeRate = u8(b, d + 1)) }
        "TDvP" -> s.withMe(u8(b, d)) { it.copy(dveRate = u8(b, d + 1)) }
        "FtbS" -> s.withMe(u8(b, d)) { it.copy(ftbBlack = u8(b, d + 1) == 1, ftbInTransition = u8(b, d + 2) == 1) }
        "FtbP" -> s.withMe(u8(b, d)) { it.copy(ftbRate = u8(b, d + 1)) }
        "KeOn" -> s.withMe(u8(b, d)) { m ->
            val k = u8(b, d + 1)
            if (k > 7) m else {
                val list = m.keyOnAir.toMutableList()
                while (list.size <= k) list.add(false)
                list[k] = u8(b, d + 2) == 1
                m.copy(keyOnAir = list, keyCount = maxOf(m.keyCount, list.size))
            }
        }
        "DskS" -> s.withDsk(u8(b, d)) {
            it.copy(onAir = u8(b, d + 1) == 1, inTransition = u8(b, d + 2) == 1, isAuto = u8(b, d + 3) == 1)
        }
        "DskP" -> s.withDsk(u8(b, d)) { it.copy(tie = u8(b, d + 1) == 1, rate = u8(b, d + 2)) }
        "InCm" -> s.copy(status = ConnectionStatus.CONNECTED, lastError = null)
        else -> s
    }

    private inline fun AtemState.withMe(me: Int, f: (MeState) -> MeState): AtemState {
        if (me !in 0..7) return this
        val list = mes.toMutableList()
        while (list.size <= me) list.add(MeState(list.size))
        list[me] = f(list[me])
        return copy(mes = list, meCount = maxOf(meCount, list.size))
    }

    private inline fun AtemState.withDsk(i: Int, f: (DskState) -> DskState): AtemState {
        if (i !in 0..7) return this
        val list = dsks.toMutableList()
        while (list.size <= i) list.add(DskState(list.size))
        list[i] = f(list[i])
        return copy(dsks = list, dskCount = maxOf(dskCount, list.size))
    }
}
