package com.delaytool.app

object NetShell {

    fun su(cmd: String): Pair<Int, String> {
        return try {
            val pb = ProcessBuilder("su", "-c", cmd)
            pb.redirectErrorStream(true)
            val p = pb.start()
            val out = p.inputStream.bufferedReader().readText()
            val code = p.waitFor()
            Pair(code, out.trim())
        } catch (e: Exception) {
            Pair(-1, e.message ?: "error")
        }
    }

    private val ifaceRegex = Regex("^(wlan|rmnet_data|rmnet|ccmni|seth|v4-rmnet|eth|ap).*")

    fun interfaces(): List<String> {
        val (_, out) = su("ls /sys/class/net")
        val list = out.split(Regex("\\s+"))
            .filter { it.isNotBlank() && ifaceRegex.matches(it) }
            .filter { !it.contains("ipa") && !it.contains("ctl") && !it.contains("mhi") }
            .toMutableList()
        val (_, r) = su("ip route get 8.8.8.8")
        val m = Regex("dev\\s+(\\S+)").find(r)
        val dev = m?.groupValues?.get(1)
        if (dev != null && dev != "lo" && dev !in list) list.add(dev)
        return list
    }

    /** Adds an outgoing delay. Returns true if at least one interface accepted it. */
    fun enable(ms: Int): Boolean {
        var ok = false
        for (i in interfaces()) {
            val (code, _) = su("tc qdisc replace dev $i root netem delay ${ms}ms")
            if (code == 0) ok = true
        }
        return ok
    }

    fun disableAll(): String {
        val sb = StringBuilder()
        for (i in interfaces()) {
            val (code, out) = su("tc qdisc del dev $i root")
            sb.append("$i: ")
                .append(if (code == 0) "delay removed" else "nothing to remove ($out)")
                .append("\n")
        }
        if (sb.isEmpty()) sb.append("No network interface found")
        return sb.toString().trim()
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
