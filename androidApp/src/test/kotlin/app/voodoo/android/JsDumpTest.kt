package app.voodoo.android

import org.junit.Test
import java.io.File

class JsDumpTest {
    @Test
    fun dump() {
        val out = File(System.getProperty("user.dir"), "build/js-dump")
        out.mkdirs()
        File(out, "inject.js").writeText(Js.build(true, true, mapOf("example.com" to listOf(".foo", "#bar > div:nth-of-type(2)")), listOf("off.test")))
        File(out, "picker.js").writeText(Js.PICKER)
    }
}
