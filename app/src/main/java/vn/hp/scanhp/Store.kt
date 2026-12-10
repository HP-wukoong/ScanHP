package vn.hp.scanhp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Chữ ký đặt trên trang: toạ độ tâm và bề rộng chuẩn hoá theo ảnh trang (0..1). */
class Overlay(var file: String, var cx: Float, var cy: Float, var w: Float)

/** quad: 4 góc TL,TR,BR,BL chuẩn hoá 0..1 theo ảnh gốc. */
class Page(
    val id: String,
    var quad: FloatArray,
    var filter: String,
    var rot: Int,
    val overlays: MutableList<Overlay> = mutableListOf(),
    var card: Boolean = false,
    /** Chỉnh tay: sáng, tương phản, độ nét (-50..50). */
    var adj: IntArray = intArrayOf(0, 0, 0)
)

class Doc(
    val id: String,
    var name: String,
    var type: String,
    val created: Long,
    var updated: Long,
    var note: String = "",
    val pages: MutableList<Page> = mutableListOf()
) {
    val dir: File get() = File(Store.root, id)
    fun orig(p: Page) = File(dir, p.id + "_o.jpg")
    fun proc(p: Page) = File(dir, p.id + ".jpg")
    val isCard: Boolean get() = type == Store.TYPE_CARD
}

object Store {
    const val TYPE_DOC = "doc"
    const val TYPE_CARD = "card"
    const val TYPE_PAPER = "paper"
    const val TYPE_AUTO = "auto"

    lateinit var root: File
    lateinit var sigDir: File

    fun init(c: Context) {
        root = File(c.filesDir, "docs").apply { mkdirs() }
        sigDir = File(c.filesDir, "signatures").apply { mkdirs() }
    }

    fun newId(): String = UUID.randomUUID().toString().replace("-", "").substring(0, 12)

    fun typeLabel(t: String) = when (t) {
        TYPE_CARD -> "CCCD / Thẻ"
        TYPE_PAPER -> "Giấy tờ"
        TYPE_AUTO -> "Quét"
        else -> "Tài liệu"
    }

    @Synchronized
    fun create(name: String, type: String): Doc {
        val now = System.currentTimeMillis()
        val d = Doc(now.toString(36) + newId().take(4), name, type, now, now)
        d.dir.mkdirs()
        save(d)
        return d
    }

    fun list(): List<Doc> = (root.listFiles() ?: emptyArray())
        .filter { it.isDirectory }
        .mapNotNull { load(it.name) }
        .sortedByDescending { it.updated }

    fun load(id: String?): Doc? {
        if (id == null) return null
        val f = File(File(root, id), "meta.json")
        if (!f.exists()) return null
        return try { parse(JSONObject(f.readText())) } catch (e: Exception) { null }
    }

    @Synchronized
    fun save(d: Doc) {
        d.updated = System.currentTimeMillis()
        d.dir.mkdirs()
        val tmp = File(d.dir, "meta.json.tmp")
        tmp.writeText(toJson(d).toString())
        if (!tmp.renameTo(File(d.dir, "meta.json"))) {
            File(d.dir, "meta.json").writeText(tmp.readText()); tmp.delete()
        }
    }

    fun delete(d: Doc) { d.dir.deleteRecursively() }

    fun deletePage(d: Doc, p: Page) {
        d.orig(p).delete(); d.proc(p).delete()
        d.pages.remove(p)
        save(d)
    }

    /** Ghép nhiều tài liệu thành tài liệu mới (sao chép trang). */
    fun merge(docs: List<Doc>, name: String): Doc {
        val types = docs.map { it.type }.toSet()
        val n = create(name, if (types.size == 1) types.first() else TYPE_DOC)
        for (d in docs) for (p in d.pages) {
            val np = Page(newId(), p.quad.copyOf(), p.filter, p.rot,
                p.overlays.map { Overlay(it.file, it.cx, it.cy, it.w) }.toMutableList(), p.card, p.adj.copyOf())
            if (d.orig(p).exists()) d.orig(p).copyTo(n.orig(np), true)
            if (d.proc(p).exists()) d.proc(p).copyTo(n.proc(np), true)
            n.pages.add(np)
        }
        save(n)
        return n
    }

    private fun toJson(d: Doc): JSONObject {
        val pages = JSONArray()
        for (p in d.pages) {
            val q = JSONArray()
            p.quad.forEach { q.put(it.toDouble()) }
            val ov = JSONArray()
            for (o in p.overlays) {
                val oj = JSONObject()
                oj.put("f", o.file); oj.put("x", o.cx.toDouble()); oj.put("y", o.cy.toDouble()); oj.put("w", o.w.toDouble())
                ov.put(oj)
            }
            val pj = JSONObject()
            pj.put("id", p.id); pj.put("quad", q); pj.put("filter", p.filter); pj.put("rot", p.rot); pj.put("ov", ov); pj.put("card", p.card); pj.put("adj", JSONArray(p.adj.toList()))
            pages.put(pj)
        }
        val j = JSONObject()
        j.put("id", d.id); j.put("name", d.name); j.put("type", d.type)
        j.put("created", d.created); j.put("updated", d.updated); j.put("note", d.note)
        j.put("pages", pages)
        return j
    }

    private fun parse(j: JSONObject): Doc {
        val d = Doc(j.getString("id"), j.optString("name", "Tài liệu"), j.optString("type", TYPE_DOC),
            j.optLong("created"), j.optLong("updated"), j.optString("note", ""))
        val ps = j.optJSONArray("pages") ?: JSONArray()
        for (i in 0 until ps.length()) {
            val pj = ps.getJSONObject(i)
            val qa = pj.getJSONArray("quad")
            val q = FloatArray(8) { qa.getDouble(it).toFloat() }
            val ovs = mutableListOf<Overlay>()
            val oa = pj.optJSONArray("ov")
            if (oa != null) for (k in 0 until oa.length()) {
                val o = oa.getJSONObject(k)
                ovs.add(Overlay(o.getString("f"), o.getDouble("x").toFloat(), o.getDouble("y").toFloat(), o.getDouble("w").toFloat()))
            }
            d.pages.add(Page(pj.getString("id"), q, pj.optString("filter", Filter.AUTO.name), pj.optInt("rot", 0), ovs, pj.optBoolean("card", false),
                pj.optJSONArray("adj")?.let { a -> IntArray(3) { i -> a.optInt(i, 0) } } ?: intArrayOf(0, 0, 0)))
        }
        return d
    }

    fun fullQuad() = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
}
