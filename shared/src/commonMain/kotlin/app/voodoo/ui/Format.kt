package app.voodoo.ui

fun formatBytes(b: Long): String {
    if (b < 0) return "—"
    val kb = 1024.0
    val mb = kb * 1024
    val gb = mb * 1024
    return when {
        b >= gb -> "${one(b / gb)} GB"
        b >= mb -> "${one(b / mb)} MB"
        b >= kb -> "${(b / kb).toInt()} KB"
        else -> "$b B"
    }
}

fun formatSpeed(bps: Long): String = if (bps <= 0) "" else "${formatBytes(bps)}/s"

fun formatDurationMs(ms: Long): String {
    val t = ms / 1000
    val h = t / 3600
    val m = (t % 3600) / 60
    val s = t % 60
    fun two(n: Long) = if (n < 10) "0$n" else "$n"
    return if (h > 0) "$h:${two(m)}:${two(s)}" else "$m:${two(s)}"
}

private fun one(d: Double): String {
    val r = (d * 10).toLong()
    return "${r / 10}.${r % 10}"
}
