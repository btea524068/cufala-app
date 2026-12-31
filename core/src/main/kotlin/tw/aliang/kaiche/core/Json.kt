package tw.aliang.kaiche.core

import org.json.JSONArray
import org.json.JSONObject

/** Small helpers so parsers do not depend on the exact nesting of each open-data feed. */
object J {
    fun parse(text: String): Any? = try {
        val t = text.trim().removePrefix("﻿")
        if (t.startsWith("[")) JSONArray(t) else JSONObject(t)
    } catch (e: Exception) { null }

    /** Visit every JSONObject in the tree, depth first. */
    fun walk(o: Any?, f: (JSONObject) -> Unit) {
        when (o) {
            is JSONObject -> { f(o); for (k in o.keys()) walk(o.opt(k), f) }
            is JSONArray -> for (i in 0 until o.length()) walk(o.opt(i), f)
        }
    }

    /** First value found under [key] anywhere below [o] (case-insensitive). */
    fun find(o: Any?, key: String): Any? {
        when (o) {
            is JSONObject -> {
                for (k in o.keys()) if (k.equals(key, true)) return o.opt(k)
                for (k in o.keys()) { val r = find(o.opt(k), key); if (r != null) return r }
            }
            is JSONArray -> for (i in 0 until o.length()) { val r = find(o.opt(i), key); if (r != null) return r }
        }
        return null
    }

    fun str(o: Any?, key: String): String? = find(o, key)?.let { if (it is JSONObject || it is JSONArray) null else it.toString() }

    /** Numbers in CWA feeds come as strings; -99, -998 etc. mean "no data". */
    fun num(o: Any?, key: String): Double? {
        val v = str(o, key)?.trim()?.toDoubleOrNull() ?: return null
        return if (v <= -90) null else v
    }
}
