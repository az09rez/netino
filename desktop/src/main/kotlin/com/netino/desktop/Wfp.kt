package com.netino.desktop

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import java.util.UUID

/**
 * The kill switch's block, in the Windows Filtering Platform: the layer under Windows Firewall that every firewall
 * (Windows Firewall, another antivirus's) is made of. Its filters sit in a sublayer of their own that is looked at
 * before Windows Firewall's, and a block there is final: no "allow" rule a program brought with it, and no firewall
 * turned off, lets traffic past it.
 *
 * The filters live in a dynamic session: Windows removes them by itself the moment the handle is closed or Netino's
 * process ends in any way (a crash, killed from Task Manager, a power cut), so the block can never outlive Netino.
 *
 * Only x64 Windows (the struct offsets below are for 64-bit, the only Windows build there is).
 */
internal object Wfp {
    enum class Family { V4, V6 }

    /** One condition of a filter. Conditions with the same field are "or", different fields "and". */
    sealed interface Cond {
        data class App(val path: String) : Cond
        data object Loopback : Cond
        data class LocalAddr4(val addr: Int) : Cond
        class LocalAddr6(val addr: ByteArray) : Cond
        data class Remote4(val addr: Int, val prefix: Int) : Cond
        class Remote6(val addr: ByteArray, val prefix: Int) : Cond
        data class Protocol(val proto: Int) : Cond
        data class LocalPort(val port: Int) : Cond
        data class RemotePort(val port: Int) : Cond
    }

    /** A filter, put on both the outbound (connect) and inbound (accept) layer of its [family]. */
    class Rule(val name: String, val family: Family, val permit: Boolean, val weight: Int, val conds: List<Cond>)

    fun v4(a: String): Int = java.net.InetAddress.getByName(a).address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xff) }
    fun v6(a: String): ByteArray = java.net.InetAddress.getByName(a).address.also { require(it.size == 16) }

    /**
     * What may pass while the block is on: [apps] (Netino and Xray: they make the tunnel and find servers), loopback
     * (programs talking to Netino's local proxy), what goes through the tunnel (sent from its own address), the local
     * network and DHCP, and Windows' DNS client asking the network's DNS server (Xray and Netino look up servers
     * through it while reconnecting; the answers alone can't carry a program's traffic). Everything else is blocked.
     */
    fun rules(apps: List<String>, tunV4: String, tunV6: String, svchost: String): List<Rule> {
        val r = mutableListOf<Rule>()
        for (f in Family.entries) {
            val isV6 = f == Family.V6
            apps.forEach { r += Rule("Netino: ${java.io.File(it).name}", f, true, 15, listOf(Cond.App(it))) }
            r += Rule("Netino: loopback", f, true, 15, listOf(Cond.Loopback))
            r += Rule("Netino: tunnel", f, true, 15, listOf(if (isV6) Cond.LocalAddr6(v6(tunV6)) else Cond.LocalAddr4(v4(tunV4))))
            r += Rule("Netino: local network", f, true, 15,
                if (isV6) listOf(Cond.Remote6(v6("fe80::"), 10), Cond.Remote6(v6("ff00::"), 8))
                else listOf("10.0.0.0" to 8, "172.16.0.0" to 12, "192.168.0.0" to 16, "169.254.0.0" to 16, "224.0.0.0" to 4, "255.255.255.255" to 32)
                    .map { (a, p) -> Cond.Remote4(v4(a), p) })
            r += Rule("Netino: DHCP", f, true, 15, listOf(Cond.Protocol(17), Cond.LocalPort(if (isV6) 546 else 68)))
            r += Rule("Netino: Windows DNS client", f, true, 15, listOf(Cond.App(svchost), Cond.RemotePort(53)))
            r += Rule("Netino: block everything else", f, false, 0, emptyList())
        }
        return r
    }

    // ---------------- native ----------------

    @Suppress("FunctionName")
    private interface Fwpu : Library {
        fun FwpmEngineOpen0(serverName: WString?, authnService: Int, authIdentity: Pointer?, session: Pointer?, engineHandle: PointerByReference): Int
        fun FwpmEngineClose0(engineHandle: Pointer): Int
        fun FwpmTransactionBegin0(engineHandle: Pointer, flags: Int): Int
        fun FwpmTransactionCommit0(engineHandle: Pointer): Int
        fun FwpmTransactionAbort0(engineHandle: Pointer): Int
        fun FwpmSubLayerAdd0(engineHandle: Pointer, subLayer: Pointer, sd: Pointer?): Int
        fun FwpmFilterAdd0(engineHandle: Pointer, filter: Pointer, sd: Pointer?, id: Pointer?): Int
        fun FwpmGetAppIdFromFileName0(fileName: WString, appId: PointerByReference): Int
        fun FwpmFreeMemory0(p: PointerByReference)
    }
    private val fwpu: Fwpu by lazy { Native.load("fwpuclnt", Fwpu::class.java) }

    private val CONNECT_V4 = UUID.fromString("c38d57d1-05a7-4c33-904f-7fbceee60e82")
    private val CONNECT_V6 = UUID.fromString("4a72393b-319f-44bc-84c3-ba54dcb3b6b4")
    private val ACCEPT_V4 = UUID.fromString("e1cd9fe7-f4b5-4273-96c0-592e487b8650")
    private val ACCEPT_V6 = UUID.fromString("a3b42c97-9f04-4672-b87e-cee9c483257f")
    private val F_APP_ID = UUID.fromString("d78e1e87-8644-4ea5-9437-d809ecefc971")
    private val F_FLAGS = UUID.fromString("632ce23b-5167-435c-86d7-e903684aa80c")
    private val F_LOCAL_ADDR = UUID.fromString("d9ee00de-c1ef-4617-bfe3-ffd8f5a08957")
    private val F_REMOTE_ADDR = UUID.fromString("b235ae9a-1d64-49b8-a44c-5ff3d9095045")
    private val F_PROTOCOL = UUID.fromString("3971ef2b-623e-4f9a-8cb1-6e79b806b9a7")
    private val F_LOCAL_PORT = UUID.fromString("0c1ba1af-5765-453f-af22-a8f791ac775b")
    private val F_REMOTE_PORT = UUID.fromString("c35a604d-d22b-4e1a-91b4-68f674ee674b")

    // FWP_DATA_TYPE, FWP_MATCH_TYPE, FWP_ACTION_TYPE
    private const val T_UINT8 = 1; private const val T_UINT16 = 2; private const val T_UINT32 = 3
    private const val T_BYTE_ARRAY16 = 11; private const val T_BYTE_BLOB = 12
    private const val T_V4_ADDR_MASK = 0x100; private const val T_V6_ADDR_MASK = 0x101
    private const val MATCH_EQUAL = 0; private const val MATCH_FLAGS_ALL_SET = 6
    private const val ACTION_BLOCK = 0x1001; private const val ACTION_PERMIT = 0x1002
    private const val RPC_C_AUTHN_WINNT = 10
    private const val SESSION_FLAG_DYNAMIC = 1

    /** A GUID as Windows lays it out: three little-endian numbers, then eight bytes as they are. */
    internal fun Pointer.putGuid(off: Long, u: UUID) {
        val m = u.mostSignificantBits; val l = u.leastSignificantBits
        setInt(off, (m ushr 32).toInt()); setShort(off + 4, (m ushr 16).toShort()); setShort(off + 6, m.toShort())
        for (i in 0 until 8) setByte(off + 8 + i, (l ushr (56 - 8 * i)).toByte())
    }

    /** Native memory for one transaction, kept alive until it is committed. */
    private class Arena {
        val keep = mutableListOf<Memory>()
        val appIds = mutableMapOf<String, Pointer>()
        fun mem(size: Long) = Memory(size).also { it.clear(); keep += it }
        fun wide(s: String) = mem((s.length + 1) * 2L).also { it.setWideString(0, s) }
    }

    private fun ok(what: String, code: Int) = check(code == 0) { "WFP $what: 0x%08X".format(code) }

    /** FWPM_DISPLAY_DATA0 at [off]. */
    private fun Pointer.putName(off: Long, a: Arena, name: String) { setPointer(off, a.wide(name)); setPointer(off + 8, a.wide("Netino kill switch")) }

    /** FWPM_FILTER_CONDITION0 [i] of the array at [base] (40 bytes each: field, match, then FWP_CONDITION_VALUE0). */
    private fun condition(base: Pointer, i: Int, c: Cond, a: Arena) {
        val o = i * 40L
        fun put(field: UUID, match: Int, type: Int, value: Long) {
            base.putGuid(o, field); base.setInt(o + 16, match); base.setInt(o + 24, type); base.setLong(o + 32, value)
        }
        fun put(field: UUID, type: Int, value: Pointer) {
            base.putGuid(o, field); base.setInt(o + 16, MATCH_EQUAL); base.setInt(o + 24, type); base.setPointer(o + 32, value)
        }
        when (c) {
            is Cond.App -> put(F_APP_ID, T_BYTE_BLOB, a.appIds.getOrPut(c.path) {
                val ref = PointerByReference()
                ok("app id of ${c.path}", fwpu.FwpmGetAppIdFromFileName0(WString(c.path), ref))
                ref.value
            })
            Cond.Loopback -> put(F_FLAGS, MATCH_FLAGS_ALL_SET, T_UINT32, 1L)   // FWP_CONDITION_FLAG_IS_LOOPBACK
            is Cond.LocalAddr4 -> put(F_LOCAL_ADDR, MATCH_EQUAL, T_UINT32, c.addr.toLong() and 0xffffffffL)
            is Cond.LocalAddr6 -> put(F_LOCAL_ADDR, T_BYTE_ARRAY16, a.mem(16).also { it.write(0, c.addr, 0, 16) })
            // FWP_V4_ADDR_AND_MASK: address and mask as numbers (host order)
            is Cond.Remote4 -> put(F_REMOTE_ADDR, T_V4_ADDR_MASK, a.mem(8).also {
                it.setInt(0, c.addr); it.setInt(4, if (c.prefix == 0) 0 else (-1 shl (32 - c.prefix)))
            })
            // FWP_V6_ADDR_AND_MASK: 16 bytes, then the prefix length
            is Cond.Remote6 -> put(F_REMOTE_ADDR, T_V6_ADDR_MASK, a.mem(24).also { it.write(0, c.addr, 0, 16); it.setByte(16, c.prefix.toByte()) })
            is Cond.Protocol -> put(F_PROTOCOL, MATCH_EQUAL, T_UINT8, c.proto.toLong())
            is Cond.LocalPort -> put(F_LOCAL_PORT, MATCH_EQUAL, T_UINT16, c.port.toLong())
            is Cond.RemotePort -> put(F_REMOTE_PORT, MATCH_EQUAL, T_UINT16, c.port.toLong())
        }
    }

    /** FWPM_FILTER0 (200 bytes on x64). */
    private fun filter(layer: UUID, subLayer: UUID, name: String, permit: Boolean, weight: Int, conds: Pointer?, count: Int, arena: Arena): Memory {
        val f = arena.mem(200)
        f.putName(16, arena, name)
        f.putGuid(64, layer)
        f.putGuid(80, subLayer)
        f.setInt(96, T_UINT8); f.setLong(104, weight.toLong())   // weight: FWP_VALUE0
        f.setInt(112, count)
        f.setPointer(120, conds)
        f.setInt(128, if (permit) ACTION_PERMIT else ACTION_BLOCK)
        return f
    }

    /** Puts [rules] in place and returns the session holding them: [close] it to lift them all at once. */
    fun open(rules: List<Rule>): Pointer {
        val a = Arena()
        val session = a.mem(72)   // FWPM_SESSION0
        session.putName(16, a, "Netino")
        session.setInt(32, SESSION_FLAG_DYNAMIC)
        session.setInt(36, -1)   // txnWaitTimeoutInMSec: INFINITE
        val ref = PointerByReference()
        ok("open", fwpu.FwpmEngineOpen0(null, RPC_C_AUTHN_WINNT, null, session, ref))
        val engine = ref.value
        try {
            ok("begin", fwpu.FwpmTransactionBegin0(engine, 0))
            try {
                val sub = UUID.randomUUID()
                val sl = a.mem(72)   // FWPM_SUBLAYER0
                sl.putGuid(0, sub)
                sl.putName(16, a, "Netino kill switch")
                sl.setShort(64, 0xFFFF.toShort())   // looked at before the other sublayers (Windows Firewall's)
                ok("sublayer", fwpu.FwpmSubLayerAdd0(engine, sl, null))
                for (r in rules) {
                    val conds = if (r.conds.isEmpty()) null else a.mem(40L * r.conds.size).also { m -> r.conds.forEachIndexed { i, c -> condition(m, i, c, a) } }
                    val layers = if (r.family == Family.V4) listOf(CONNECT_V4, ACCEPT_V4) else listOf(CONNECT_V6, ACCEPT_V6)
                    for (l in layers) ok("filter ${r.name}", fwpu.FwpmFilterAdd0(engine, filter(l, sub, r.name, r.permit, r.weight, conds, r.conds.size, a), null, null))
                }
                ok("commit", fwpu.FwpmTransactionCommit0(engine))
            } catch (e: Throwable) {
                fwpu.FwpmTransactionAbort0(engine)
                throw e
            }
        } catch (e: Throwable) {
            fwpu.FwpmEngineClose0(engine)
            throw e
        } finally {
            a.appIds.values.forEach { runCatching { fwpu.FwpmFreeMemory0(PointerByReference(it)) } }
        }
        return engine
    }

    fun close(engine: Pointer) { ok("close", fwpu.FwpmEngineClose0(engine)) }
}
