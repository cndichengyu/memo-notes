package com.memo.notes.doc

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * 紧凑二进制格式，比 JSON 解析快一个数量级，且无第三方依赖。
 * 枚举按 ordinal 存储 —— 只能在末尾追加枚举值，不能调整顺序。
 */
object DocCodec {
    private const val MAGIC = 0x4D // 'M'
    private const val VERSION = 1
    private const val TYPE_IMAGE = 1
    private const val TYPE_TABLE = 2

    fun encode(doc: NoteDoc): ByteArray {
        val bos = ByteArrayOutputStream(doc.text.length * 2 + 64)
        DataOutputStream(bos).use { o ->
            o.writeByte(MAGIC)
            o.writeByte(VERSION)
            o.writeStr(doc.text)
            o.writeInt(doc.paras.size)
            for (p in doc.paras) {
                o.writeByte(p.style.ordinal)
                o.writeByte(p.list.ordinal)
                o.writeByte((if (p.checked) 1 else 0) or (if (p.quote) 2 else 0))
                o.writeByte(p.indent)
            }
            o.writeInt(doc.runs.size)
            for (r in doc.runs) {
                o.writeByte(r.kind.ordinal)
                o.writeInt(r.start)
                o.writeInt(r.end)
                o.writeInt(r.value)
            }
            o.writeInt(doc.attachments.size)
            for (a in doc.attachments) {
                when (a) {
                    is ImageAttachment -> {
                        o.writeByte(TYPE_IMAGE)
                        o.writeInt(a.offset)
                        o.writeStr(a.file)
                        o.writeInt(a.width)
                        o.writeInt(a.height)
                    }
                    is TableAttachment -> {
                        o.writeByte(TYPE_TABLE)
                        o.writeInt(a.offset)
                        o.writeInt(a.rows)
                        o.writeInt(a.cols)
                        for (row in a.cells) for (c in 0 until a.cols) o.writeStr(row.getOrElse(c) { "" })
                    }
                }
            }
        }
        return bos.toByteArray()
    }

    fun decode(bytes: ByteArray?): NoteDoc {
        if (bytes == null || bytes.size < 2) return NoteDoc.empty()
        return try {
            DataInputStream(ByteArrayInputStream(bytes)).use { i ->
                if (i.readUnsignedByte() != MAGIC) return NoteDoc.empty()
                i.readUnsignedByte() // version
                val text = i.readStr()
                val pn = i.readInt()
                val styles = ParaStyle.entries
                val lists = ListKind.entries
                val paras = ArrayList<ParaAttrs>(pn)
                repeat(pn) {
                    val s = i.readUnsignedByte()
                    val l = i.readUnsignedByte()
                    val f = i.readUnsignedByte()
                    val ind = i.readUnsignedByte()
                    paras += ParaAttrs(
                        style = styles.getOrElse(s) { ParaStyle.BODY },
                        list = lists.getOrElse(l) { ListKind.NONE },
                        checked = f and 1 != 0,
                        quote = f and 2 != 0,
                        indent = ind.coerceAtMost(ParaAttrs.MAX_INDENT),
                    )
                }
                val rn = i.readInt()
                val kinds = CharKind.entries
                val runs = ArrayList<CharRun>(rn)
                repeat(rn) {
                    val k = i.readUnsignedByte()
                    val s = i.readInt()
                    val e = i.readInt()
                    val v = i.readInt()
                    val kind = kinds.getOrNull(k)
                    val cs = s.coerceIn(0, text.length)
                    val ce = e.coerceIn(0, text.length)
                    if (kind != null && ce > cs) runs += CharRun(kind, cs, ce, v)
                }
                val an = i.readInt()
                val atts = ArrayList<Attachment>(an)
                repeat(an) {
                    when (i.readUnsignedByte()) {
                        TYPE_IMAGE -> {
                            val off = i.readInt()
                            val file = i.readStr()
                            val w = i.readInt()
                            val h = i.readInt()
                            if (off in text.indices && text[off] == NoteDoc.OBJ) atts += ImageAttachment(off, file, w, h)
                        }
                        TYPE_TABLE -> {
                            val off = i.readInt()
                            val rows = i.readInt()
                            val cols = i.readInt()
                            val cells = List(rows) { List(cols) { i.readStr() } }
                            if (off in text.indices && text[off] == NoteDoc.OBJ) atts += TableAttachment(off, cells)
                        }
                        else -> return@use NoteDoc(text, NoteDoc.normalizeParas(text, paras), runs, atts)
                    }
                }
                NoteDoc(text, NoteDoc.normalizeParas(text, paras), runs, atts)
            }
        } catch (_: Exception) {
            NoteDoc.empty()
        }
    }

    private fun DataOutputStream.writeStr(s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        writeInt(b.size)
        write(b)
    }

    private fun DataInputStream.readStr(): String {
        val n = readInt()
        if (n < 0 || n > 64 * 1024 * 1024) throw IllegalStateException("bad length")
        val b = ByteArray(n)
        readFully(b)
        return String(b, Charsets.UTF_8)
    }
}
