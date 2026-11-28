package com.delaytool.app

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * Root shell helper.
 *
 * Speed: one persistent `su` shell is kept open, so a tap does not spawn a new
 * process, and all interface handling runs inside that shell in one command.
 */
object NetShell {

    private const val MARK = "__NDRC__"
    private val lock = Any()

    private var proc: Process? = null
    private var writer: BufferedWriter? = null
    private var reader: BufferedReader? = null

    @Volatile
    private var ipBlocked = false

    // '~' is replaced with '$' (keeps the Kotlin source free of escaping).
    private val INIT = """
nd_list() {
  L=""
  for i in ~(ls /sys/class/net); do
    case "~i" in
      *ipa*|*ctl*|*mhi*) ;;
      wlan*|rmnet_data*|rmnet*|ccmni*|seth*|v4-rmnet*|eth*|ap*) L="~L ~i" ;;
    esac
  done
  d=~(ip route get 8.8.8.8 2>/dev/null | sed -n 's/.* dev \([^ ]*\).*/\1/p')
  case "~d" in
    ""|lo) ;;
    *) case " ~L " in *" ~d "*) ;; *) L="~L ~d" ;; esac ;;
  esac
  echo ~L
}
nd_apply() {
  r=1
  for i in ~(nd_list); do
    tc qdisc replace dev ~i root netem ~1 >/dev/null 2>&1 && r=0
  done
  return ~r
}
nd_clear() {
  for i in ~(nd_list); do
    tc qdisc del dev ~i root >/dev/null 2>&1
  done
  return 0
}
ipx() {
  t=~1
  shift
  ~t -w "~@" >/dev/null 2>&1 || ~t "~@" >/dev/null 2>&1
}
nd_ipt_off() {
  for c in INPUT OUTPUT; do
    while iptables -D ~c -j ND_BLOCK >/dev/null 2>&1; do :; done
    while ip6tables -D ~c -j ND_BLOCK >/dev/null 2>&1; do :; done
  done
  for t in iptables ip6tables; do
    ~t -F ND_BLOCK >/dev/null 2>&1
    ~t -X ND_BLOCK >/dev/null 2>&1
  done
  return 0
}
nd_ipt_on() {
  nd_ipt_off
  r=1
  for t in iptables ip6tables; do
    ipx ~t -N ND_BLOCK || continue
    ipx ~t -A ND_BLOCK -i lo -j RETURN
    ipx ~t -A ND_BLOCK -o lo -j RETURN
    ipx ~t -A ND_BLOCK -j DROP
    ipx ~t -I INPUT 1 -j ND_BLOCK
    ipx ~t -I OUTPUT 1 -j ND_BLOCK && r=0
  done
  return ~r
}
nd_block() {
  nd_apply 'loss 100%'
  a=~?
  nd_ipt_on
  b=~?
  [ "~a" = 0 ] || [ "~b" = 0 ]
}
exec 2>&1
""".trimIndent().replace('~', '$')

    private fun alive(): Boolean {
        val p = proc ?: return false
        return try {
            p.exitValue()
            false
        } catch (e: IllegalThreadStateException) {
            true
        }
    }

    private fun close() {
        try { writer?.close() } catch (_: Exception) {}
        try { proc?.destroy() } catch (_: Exception) {}
        proc = null
        writer = null
        reader = null
    }

    /** Opens the root shell and loads helper functions. Must be called inside lock. */
    private fun ensure() {
        if (alive() && writer != null && reader != null) return
        close()
        val p = ProcessBuilder("su").redirectErrorStream(true).start()
        proc = p
        writer = BufferedWriter(OutputStreamWriter(p.outputStream))
        reader = BufferedReader(InputStreamReader(p.inputStream))
        val w = writer!!
        w.write(INIT)
        w.write("\necho ${MARK}0\n")
        w.flush()
        val r = reader!!
        while (true) {
            val line = r.readLine() ?: throw IOException("root shell closed (root denied?)")
            if (line.startsWith(MARK)) break
        }
    }

    /** Runs a command in the persistent root shell. */
    fun su(cmd: String): Pair<Int, String> = synchronized(lock) {
        var last = Pair(-1, "su unavailable")
        for (attempt in 0..1) {
            try {
                ensure()
                val w = writer!!
                val r = reader!!
                w.write(cmd)
                w.write("\necho ${MARK}\$?\n")
                w.flush()
                val sb = StringBuilder()
                while (true) {
                    val line = r.readLine() ?: throw IOException("root shell closed")
                    if (line.startsWith(MARK)) {
                        val code = line.removePrefix(MARK).trim().toIntOrNull() ?: -1
                        return@synchronized Pair(code, sb.toString().trim())
                    }
                    sb.append(line).append('\n')
                }
            } catch (e: Exception) {
                last = Pair(-1, e.message ?: "error")
                close()
            }
        }
        last
    }

    /** Opens the root shell ahead of time so the first tap is instant too. */
    fun warmUp() {
        su("nd_ipt_off")
        ipBlocked = false
    }

    fun shutdown() {
        synchronized(lock) { close() }
    }

    fun interfaces(): List<String> {
        val (_, out) = su("nd_list")
        return out.split(Regex("\\s+")).filter { it.isNotBlank() }
    }

    /** Adds an outgoing delay. Returns true if at least one interface accepted it. */
    fun enable(ms: Int): Boolean {
        val cmd = (if (ipBlocked) "nd_ipt_off; " else "") + "nd_apply 'delay ${ms}ms'"
        val ok = su(cmd).first == 0
        if (ok) ipBlocked = false
        return ok
    }

    /**
     * No Internet: drops all packets in both directions (Wi-Fi and mobile data).
     * Outgoing traffic is dropped by tc, and incoming plus outgoing by iptables,
     * so a running call stops at once instead of playing on for a few seconds.
     */
    fun blockAll(): Boolean {
        ipBlocked = true
        return su("nd_block").first == 0
    }

    /** Removes delay / block. Internet goes back to normal. */
    fun disableAll(force: Boolean = false): String {
        val cmd = if (ipBlocked || force) "nd_list; nd_clear; nd_ipt_off" else "nd_list; nd_clear"
        val (_, out) = su(cmd)
        ipBlocked = false
        return if (out.isBlank()) "No network interface found"
        else "Cleared on: " + out.trim().split(Regex("\\s+")).joinToString(", ")
    }

    fun check(): String {
        val sb = StringBuilder()
        val (rc, ro) = su("id")
        if (rc != 0) {
            return "Root: DENIED ($ro)\nGrant root access to this app in Magisk or KernelSU."
        }
        sb.append("Root: OK\n")

        val (wc, wo) = su("which tc")
        if (wc != 0 || wo.isBlank()) {
            sb.append("tc binary: NOT FOUND\n")
            return sb.toString()
        }
        sb.append("tc binary: $wo\n")

        val (c1, o1) = su("tc qdisc replace dev lo root netem delay 1ms")
        su("tc qdisc del dev lo root")
        if (c1 == 0) {
            sb.append("Kernel netem: SUPPORTED\n")
        } else {
            sb.append("Kernel netem: NOT SUPPORTED\n($o1)\n")
        }
        sb.append("Interfaces: ").append(interfaces().joinToString(", ").ifEmpty { "none found" })
        return sb.toString()
    }
}
