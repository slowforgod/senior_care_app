package carefull.qa.rag

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Kotlin port of the multilingual-e5-small tokenizer (spec §4.3): Hugging Face `tokenizers` with
 * Precompiled charsmap normalisation → Replace(" {2,}" → " ") → Metaspace(▁, add_prefix_space) → Unigram Viterbi
 * → `<s> … </s>`, truncated to [maxTokens] like `enable_truncation(512)` in content_ingest/dense.py.
 *
 * Each step mirrors the Rust implementation (tokenizers normalizers/precompiled.rs + spm_precompiled,
 * pre_tokenizers/metaspace.rs, models/unigram/model.rs encode_optimized) so ids match exactly; the golden
 * tokenizer cases and the 138 golden questions check this (T-RAG-1).
 */
class UnigramTokenizer private constructor(
    private val normalizer: PrecompiledNormalizer,
    private val pieces: HashMap<String, Int>,
    private val scores: DoubleArray,
    private val maxPieceLength: Int,
    private val unkId: Int,
    private val bosId: Int,
    private val eosId: Int,
) {
    private val unkScore = scores.min() - UNK_PENALTY

    /** Token ids for [text] including `<s>`/`</s>`, at most [maxTokens] in total. */
    fun encode(text: String, maxTokens: Int = 512): IntArray {
        require(maxTokens >= 2)
        val normalized = SPACES.replace(normalizer.normalize(text), " ")
        val content = ArrayList<Int>()
        for (piece in metaspace(normalized)) viterbi(piece, content)
        val kept = minOf(content.size, maxTokens - 2)
        return IntArray(kept + 2).also { out ->
            out[0] = bosId
            for (i in 0 until kept) out[i + 1] = content[i]
            out[kept + 1] = eosId
        }
    }

    /** Legacy Metaspace with add_prefix_space=true: spaces → ▁, prepend ▁, split before every ▁ (MergedWithNext). */
    private fun metaspace(text: String): List<String> {
        var s = text.replace(' ', META)
        if (!s.startsWith(META)) s = META + s
        val out = ArrayList<String>()
        var start = 0
        for (i in 1 until s.length) if (s[i] == META) { out += s.substring(start, i); start = i }
        out += s.substring(start)
        return out
    }

    private class Node(var score: Double = 0.0, var start: Int = -1, var id: Int = -1)

    /** models/unigram/model.rs `encode_optimized`, positions in UTF-16 units stepping by code point; fuse_unk on. */
    private fun viterbi(text: String, out: MutableList<Int>) {
        if (text.isEmpty()) return
        val n = text.length
        val best = Array(n + 1) { Node() }
        best[0].start = 0
        var pos = 0
        while (pos < n) {
            val here = best[pos].score
            val charLen = if (text[pos].isHighSurrogate() && pos + 1 < n && text[pos + 1].isLowSurrogate()) 2 else 1
            var hasSingle = false
            var len = 1
            val limit = minOf(maxPieceLength, n - pos)
            while (len <= limit) {
                val id = pieces[text.substring(pos, pos + len)]
                if (id != null) {
                    val target = best[pos + len]
                    val candidate = scores[id] + here
                    if (target.start < 0 || candidate > target.score) {
                        target.score = candidate; target.start = pos; target.id = id
                    }
                    if (len == charLen) hasSingle = true
                }
                len++
            }
            if (!hasSingle) {
                val target = best[pos + charLen]
                val candidate = unkScore + here
                if (target.start < 0 || candidate > target.score) {
                    target.score = candidate; target.start = pos; target.id = unkId
                }
            }
            pos += charLen
        }
        val ids = ArrayList<Int>()
        var end = n
        while (end > 0) {
            val node = best[end]
            if (node.start < 0) throw IllegalStateException("unreachable lattice position")
            ids += node.id
            end = node.start
        }
        ids.reverse()
        var previousUnk = false
        for (id in ids) {
            if (id == unkId && previousUnk) continue
            out += id
            previousUnk = id == unkId
        }
    }

    companion object {
        private const val META = '▁'
        private const val UNK_PENALTY = 10.0
        private val SPACES = Regex(" {2,}")

        /** Parses `tokenizer.json`; refuses any configuration other than the pinned e5 one. */
        @OptIn(ExperimentalEncodingApi::class)
        fun fromJson(text: String): UnigramTokenizer {
            val root = StrictJson.parse(text).asObj()
            val normalizers = root.field("normalizer").asObj().field("normalizers").asArr()
            check(normalizers.size == 2) { "unexpected normalizer sequence" }
            val pre = normalizers[0].asObj()
            check(pre.str("type") == "Precompiled")
            val replace = normalizers[1].asObj()
            check(replace.str("type") == "Replace" && replace.str("content") == " " &&
                replace.field("pattern").asObj().str("Regex") == " {2,}") { "unexpected Replace normalizer" }
            val meta = root.field("pre_tokenizer").asObj()
            check(meta.str("type") == "Metaspace" && meta.str("replacement") == "▁" &&
                (meta["add_prefix_space"] as? JsonValue.JBool)?.value == true) { "unexpected pre-tokenizer" }
            val model = root.field("model").asObj()
            check(model.str("type") == "Unigram") { "not a Unigram model" }
            check((model["byte_fallback"] as? JsonValue.JBool)?.value != true) { "byte_fallback unsupported" }
            val unkId = (model.field("unk_id") as JsonValue.JNumber).lexeme.toInt()
            val vocab = model.field("vocab").asArr()
            val pieces = HashMap<String, Int>(vocab.size * 2)
            val scores = DoubleArray(vocab.size)
            var maxLen = 1
            vocab.forEachIndexed { id, entry ->
                val pair = entry.asArr()
                val piece = (pair[0] as JsonValue.JString).value
                scores[id] = (pair[1] as JsonValue.JNumber).lexeme.toDouble()
                if (piece !in pieces) pieces[piece] = id
                if (piece.length > maxLen) maxLen = piece.length
            }
            val bos = pieces["<s>"] ?: error("no <s>")
            val eos = pieces["</s>"] ?: error("no </s>")
            val charsmap = Base64.decode(pre.str("precompiled_charsmap"))
            return UnigramTokenizer(PrecompiledNormalizer(charsmap), pieces, scores, maxLen, unkId, bos, eos)
        }
    }
}

/**
 * spm_precompiled: a darts double-array trie over UTF-8 bytes plus a blob of NUL-terminated replacements.
 * Applied per extended grapheme cluster exactly like tokenizers' Precompiled normaliser (whole grapheme first
 * when it is under 6 bytes, otherwise / if unmapped each code point on its own).
 */
internal class PrecompiledNormalizer(blob: ByteArray) {
    private val array: IntArray
    private val normalized: ByteArray

    init {
        require(blob.size >= 4) { "charsmap too short" }
        val trieSize = u32(blob, 0)
        require(trieSize % 4 == 0 && 4 + trieSize <= blob.size) { "bad charsmap header" }
        array = IntArray(trieSize / 4) { u32(blob, 4 + it * 4) }
        normalized = blob.copyOfRange(4 + trieSize, blob.size)
    }

    fun normalize(text: String): String {
        val sb = StringBuilder(text.length)
        for (grapheme in graphemes(text)) {
            val bytes = grapheme.encodeToByteArray()
            if (bytes.size < 6) {
                val whole = transform(bytes)
                if (whole != null) { sb.append(whole); continue }
            }
            var i = 0
            while (i < grapheme.length) {
                val len = if (grapheme[i].isHighSurrogate() && i + 1 < grapheme.length) 2 else 1
                val part = grapheme.substring(i, i + len)
                sb.append(transform(part.encodeToByteArray()) ?: part)
                i += len
            }
        }
        return sb.toString()
    }

    /** Replacement for the shortest trie prefix of [key] (spm_precompiled `transform`), or null. */
    private fun transform(key: ByteArray): String? {
        val index = commonPrefixFirst(key) ?: return null
        var end = index
        while (end < normalized.size && normalized[end].toInt() != 0) end++
        return normalized.copyOfRange(index, end).decodeToString()
    }

    private fun commonPrefixFirst(key: ByteArray): Int? {
        var nodePos = 0
        var unit = array[nodePos]
        nodePos = nodePos xor offset(unit)
        for (b in key) {
            val c = b.toInt() and 0xFF
            if (c == 0) break
            nodePos = nodePos xor c
            if (nodePos !in array.indices) return null
            unit = array[nodePos]
            if (label(unit) != c) return null
            nodePos = nodePos xor offset(unit)
            if (hasLeaf(unit)) return if (nodePos in array.indices) value(array[nodePos]) else null
        }
        return null
    }

    private fun hasLeaf(unit: Int) = (unit ushr 8) and 1 == 1
    private fun value(unit: Int) = unit and 0x7FFFFFFF
    private fun label(unit: Int) = unit and (0x80000000.toInt() or 0xFF)
    private fun offset(unit: Int) = (unit ushr 10) shl ((unit and (1 shl 9)) ushr 6)

    private fun u32(b: ByteArray, at: Int) =
        (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or
            ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 3].toInt() and 0xFF) shl 24)
}

/**
 * Extended grapheme clusters (UAX #29) for the cases the normaliser can see: CR LF, Hangul L/V/T/LV/LVT,
 * Extend / SpacingMark / ZWJ (incl. emoji modifiers, variation selectors, tags), emoji ZWJ sequences, regional
 * indicator pairs and Prepend. Uses Char.category (BMP) plus explicit supplementary ranges.
 */
internal fun graphemes(text: String): List<String> {
    val cps = ArrayList<Int>()
    val starts = ArrayList<Int>()
    var i = 0
    while (i < text.length) {
        starts += i
        val c = text[i]
        if (c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
            cps += 0x10000 + ((c.code - 0xD800) shl 10) + (text[i + 1].code - 0xDC00); i += 2
        } else { cps += c.code; i++ }
    }
    starts += text.length
    val out = ArrayList<String>()
    var clusterStart = 0
    var riCount = 0
    var emojiThenExtendZwj = false
    for (k in cps.indices) {
        if (k > 0 && isBoundary(cps[k - 1], cps[k], riCount, emojiThenExtendZwj)) {
            out += text.substring(starts[clusterStart], starts[k])
            clusterStart = k
        }
        val cp = cps[k]
        val type = breakType(cp)
        riCount = if (type == GB.RI) riCount + 1 else 0
        emojiThenExtendZwj = when {
            isPictographic(cp) -> true
            type == GB.EXTEND -> emojiThenExtendZwj && !(k > 0 && breakType(cps[k - 1]) == GB.ZWJ)
            type == GB.ZWJ -> emojiThenExtendZwj
            else -> false
        }
    }
    if (cps.isNotEmpty()) out += text.substring(starts[clusterStart], text.length)
    return out
}

private enum class GB { CR, LF, CONTROL, EXTEND, ZWJ, RI, PREPEND, SPACING, L, V, T, LV, LVT, OTHER }

private fun isBoundary(prev: Int, next: Int, riRun: Int, pictoZwj: Boolean): Boolean {
    val a = breakType(prev)
    val b = breakType(next)
    if (a == GB.CR && b == GB.LF) return false                                  // GB3
    if (a == GB.CR || a == GB.LF || a == GB.CONTROL) return true                // GB4
    if (b == GB.CR || b == GB.LF || b == GB.CONTROL) return true                // GB5
    if (a == GB.L && (b == GB.L || b == GB.V || b == GB.LV || b == GB.LVT)) return false   // GB6
    if ((a == GB.LV || a == GB.V) && (b == GB.V || b == GB.T)) return false     // GB7
    if ((a == GB.LVT || a == GB.T) && b == GB.T) return false                   // GB8
    if (b == GB.EXTEND || b == GB.ZWJ) return false                             // GB9
    if (b == GB.SPACING) return false                                           // GB9a
    if (a == GB.PREPEND) return false                                           // GB9b
    if (a == GB.ZWJ && pictoZwj && isPictographic(next)) return false           // GB11
    if (a == GB.RI && b == GB.RI) return riRun % 2 == 0                         // GB12/13
    return true
}

private fun breakType(cp: Int): GB {
    when (cp) {
        0x0D -> return GB.CR
        0x0A -> return GB.LF
        0x200D -> return GB.ZWJ
    }
    if (cp in 0x1100..0x115F || cp in 0xA960..0xA97C) return GB.L
    if (cp in 0x1160..0x11A7 || cp in 0xD7B0..0xD7C6) return GB.V
    if (cp in 0x11A8..0x11FF || cp in 0xD7CB..0xD7FB) return GB.T
    if (cp in 0xAC00..0xD7A3) return if ((cp - 0xAC00) % 28 == 0) GB.LV else GB.LVT
    if (cp in 0x1F1E6..0x1F1FF) return GB.RI
    if (cp in 0x1F3FB..0x1F3FF || cp in 0xE0020..0xE007F || cp in 0xE0100..0xE01EF) return GB.EXTEND
    if (cp == 0x200C || cp in 0xFE00..0xFE0F) return GB.EXTEND
    if (cp in 0x0600..0x0605 || cp == 0x06DD || cp == 0x070F || cp == 0x110BD) return GB.PREPEND
    if (cp > 0xFFFF) return GB.OTHER
    return when (cp.toChar().category) {
        CharCategory.NON_SPACING_MARK, CharCategory.ENCLOSING_MARK -> GB.EXTEND
        CharCategory.COMBINING_SPACING_MARK -> GB.SPACING
        CharCategory.CONTROL, CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR -> GB.CONTROL
        CharCategory.FORMAT -> GB.CONTROL
        else -> GB.OTHER
    }
}

private fun isPictographic(cp: Int) =
    cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x2300..0x23FF || cp in 0x2B00..0x2BFF ||
        cp == 0x00A9 || cp == 0x00AE || cp in 0x2190..0x21FF || cp in 0x1FC00..0x1FFFD

internal fun JsonValue.asObj() = (this as? JsonValue.JObject)?.members ?: throw RagBundleException("expected object")
internal fun JsonValue.asArr() = (this as? JsonValue.JArray)?.items ?: throw RagBundleException("expected array")
internal fun Map<String, JsonValue>.field(name: String) = this[name] ?: throw RagBundleException("missing $name")
internal fun Map<String, JsonValue>.str(name: String) =
    (this[name] as? JsonValue.JString)?.value ?: throw RagBundleException("missing string $name")
internal fun Map<String, JsonValue>.strOrNull(name: String) = (this[name] as? JsonValue.JString)?.value
internal fun Map<String, JsonValue>.num(name: String) =
    (this[name] as? JsonValue.JNumber)?.lexeme?.toDouble() ?: throw RagBundleException("missing number $name")
