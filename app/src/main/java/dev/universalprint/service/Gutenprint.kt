package dev.universalprint.service

import android.content.Context
import android.content.res.AssetManager
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

data class Model(val driver: String, val name: String)

data class Paper(
    val name: String, val text: String,
    val wPt: Float, val hPt: Float,
    val left: Float, val right: Float, val bottom: Float, val top: Float,
    val borderless: Boolean = false,
)

data class Res(val name: String, val text: String, val x: Int, val y: Int)

/** A Gutenprint string option (MediaType, InkType, InputSlot, Quality): the values the driver offers and its default. */
data class Opt(val values: List<Pair<String, String>>, val default: String?)

data class Caps(
    val papers: List<Paper>,
    val resolutions: List<Res>,
    val color: Boolean,
    val mono: Boolean,
    val defaultPaperIdx: Int,
    val defaultResIdx: Int,
    val duplexLong: Boolean = false,   // "DuplexNoTumble"
    val duplexShort: Boolean = false,  // "DuplexTumble"
    val fullBleed: Boolean = false,    // borderless through the "FullBleed" parameter
    val options: Map<String, Opt> = emptyMap(),
)

/** Initialisation of the native library and access to the driver catalogue. */
object Gutenprint {
    private const val ASSET_DIR = "gutenprint-xml"
    private val lock = Any()
    @Volatile private var ready = false
    @Volatile private var models: List<Model>? = null
    private val capsCache = ConcurrentHashMap<String, Caps>()

    fun ensureReady(context: Context) {
        if (ready) return
        synchronized(lock) {
            if (ready) return
            val app = context.applicationContext
            val root = File(app.filesDir, "gutenprint")
            val dir = File(root, "xml")
            val stamp = File(root, ".stamp")
            val version = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime.toString()
            if (!dir.isDirectory || !stamp.exists() || stamp.readText() != version) {
                dir.deleteRecursively()
                dir.mkdirs()
                copyAssets(app.assets, ASSET_DIR, dir)
                stamp.delete()
            }
            val n = NativeGutenprint.nativeInit(dir.absolutePath)
            check(n > 0) { "Gutenprint initialisation failed (models=$n): XML data missing?" }
            if (!stamp.exists()) stamp.writeText(version)
            ready = true
        }
    }

    private fun copyAssets(am: AssetManager, path: String, dest: File) {
        val children = am.list(path) ?: emptyArray()
        if (children.isEmpty()) {
            am.open(path).use { input -> dest.outputStream().use { input.copyTo(it) } }
        } else {
            dest.mkdirs()
            for (c in children) copyAssets(am, "$path/$c", File(dest, c))
        }
    }

    fun models(context: Context): List<Model> {
        models?.let { return it }
        ensureReady(context)
        val list = NativeGutenprint.nativeListPrinters().mapNotNull {
            val p = it.split('\t')
            if (p.size >= 2 && p[0].isNotEmpty()) Model(p[0], p[1]) else null
        }.sortedBy { it.name.lowercase() }
        models = list
        return list
    }

    private val stop = setOf("series", "printer", "inkjet", "wireless", "all", "in", "one", "aio", "mfp", "network")

    private fun tokens(s: String): Set<String> =
        s.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() && it !in stop }.toSet()

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** Fuzzy match of an mDNS/IPP model string (e.g. "EPSON XP-420 Series") to a Gutenprint model. */
    fun match(context: Context, hint: String): Model? {
        val h = norm(hint)
        if (h.isEmpty()) return null
        val list = models(context)
        list.filter { val n = norm(it.name); n.length >= 4 && h.contains(n) }
            .maxByOrNull { it.name.length }?.let { return it }
        val ht = tokens(hint)
        var best: Model? = null
        var bestScore = 0.0
        for (m in list) {
            val mt = tokens(m.name)
            if (mt.isEmpty()) continue
            val common = mt.filter { it in ht }
            val score = common.size.toDouble() / mt.size
            val hasModelToken = common.any { t -> t.any { it.isDigit() } }
            if (score >= 0.75 && hasModelToken &&
                (score > bestScore || (score == bestScore && m.name.length < (best?.name?.length ?: Int.MAX_VALUE)))
            ) {
                best = m
                bestScore = score
            }
        }
        return best
    }

    fun caps(context: Context, driver: String): Caps =
        capsCache.getOrPut(driver) { buildCaps(context, driver) }

    private fun buildCaps(context: Context, driver: String): Caps {
        ensureReady(context)
        val papers = ArrayList<Paper>()
        val resolutions = ArrayList<Res>()
        var color = false
        var mono = false
        var anyMode = false
        var duplexLong = false
        var duplexShort = false
        var fullBleed = false
        var defPaper: String? = null
        var defRes: String? = null
        val optValues = LinkedHashMap<String, MutableList<Pair<String, String>>>()
        val optDefault = HashMap<String, String>()
        for (line in NativeGutenprint.nativeDescribe(driver)) {
            val p = line.split('\t')
            try {
                when (p[0]) {
                    "P" -> papers += Paper(p[1], p[2], p[3].toFloat(), p[4].toFloat(),
                        p[5].toFloat(), p[6].toFloat(), p[7].toFloat(), p[8].toFloat())
                    "R" -> resolutions += Res(p[1], p[2], p[3].toInt(), p[4].toInt())
                    "M" -> {
                        anyMode = true
                        if (p[1].equals("Color", true)) color = true
                        if (p[1].equals("BW", true)) mono = true
                    }
                    "U" -> {
                        if (p[1].equals("DuplexNoTumble", true)) duplexLong = true
                        if (p[1].equals("DuplexTumble", true)) duplexShort = true
                    }
                    "B" -> fullBleed = true
                    "DP" -> defPaper = p[1]
                    "DR" -> defRes = p[1]
                    "O" -> optValues.getOrPut(p[1]) { ArrayList() }.add(p[2] to (p.getOrNull(3) ?: p[2]))
                    "OD" -> optDefault[p[1]] = p[2]
                }
            } catch (e: Exception) {
                // skip malformed line
            }
        }
        if (!anyMode) { color = true; mono = true }

        fun isBorderless(p: Paper): Boolean {
            val low = (p.name + " " + p.text).lowercase()
            return low.contains("borderless") || low.contains("fullbleed") ||
                low.contains("full bleed") || low.contains("full-bleed")
        }
        val seen = HashSet<Triple<Int, Int, Boolean>>()
        val goodPapers = papers.filter { p ->
            p.wPt > 0 && p.hPt > 0 && !p.name.startsWith("Custom", true)
        }.map { it.copy(borderless = isBorderless(it)) }.filter { p ->
            val a = minOf(p.wPt, p.hPt).toInt() / 2
            val b = maxOf(p.wPt, p.hPt).toInt() / 2
            seen.add(Triple(a, b, p.borderless))
        }.take(100)

        val goodRes = resolutions.filter { it.x >= 150 && it.y >= 150 }
            .distinctBy { it.x to it.y }.sortedBy { it.x.toLong() * it.y }.take(8)

        var dp = goodPapers.indexOfFirst { it.name == defPaper && !it.borderless }
        if (dp < 0) dp = goodPapers.indexOfFirst { it.name.equals("A4", true) || it.name.equals("Letter", true) }
        if (dp < 0) dp = 0
        var dr = goodRes.indexOfFirst { it.name == defRes }
        if (dr < 0) dr = goodRes.indices.minByOrNull { abs(goodRes[it].x - 360) } ?: 0
        val options = optValues.mapValues { Opt(it.value, optDefault[it.key]) }
        return Caps(goodPapers, goodRes, color, mono, dp, dr, duplexLong, duplexShort, fullBleed, options)
    }
}
