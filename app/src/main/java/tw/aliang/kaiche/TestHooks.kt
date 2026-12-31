package tw.aliang.kaiche

/**
 * Switches that only the test emulator can turn on ("adb shell setprop debug.kaiche.… "); a normal phone
 * has no way to set these, so on 阿量's phone all of them are off and the app talks to the real services.
 */
object TestHooks {
    fun prop(name: String): String = try {
        Runtime.getRuntime().exec(arrayOf("getprop", "debug.kaiche.$name")).inputStream.bufferedReader().readText().trim()
    } catch (e: Exception) { "" }

    /** Stand-in server on the test machine (the emulator reaches it at 10.0.2.2). */
    fun base(name: String): String? = prop(name).takeIf { it.startsWith("http://10.0.2.2:") && it.endsWith("/") }

    /** The emulator has no paired car: pretend these two are paired, to test choosing the car's Bluetooth. */
    val fakeBonded: List<Pair<String, String>>? get() =
        if (prop("fakebt") == "1") listOf("車上藍牙 CAR-TEST" to "00:11:22:33:44:55", "藍牙耳機 EAR-TEST" to "66:77:88:99:AA:BB") else null
}
