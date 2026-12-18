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

private fun one(d: Double): String {
    val r = (d * 10).toLong()
    return "${r / 10}.${r % 10}"
}
