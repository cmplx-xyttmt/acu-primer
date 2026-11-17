package xyz.cmplx.recall

// Card text is plain, with two bits of markup: `inline code` and ``` fenced blocks.
// This file splits text into pieces; ui/CardText.kt draws them. Pure Kotlin, tested in src/test.

sealed interface Block {
    /** Ordinary text. Each span is either plain or inline code. Newlines are kept inside spans. */
    data class Text(val spans: List<Span>) : Block
    /** A fenced block, drawn in monospace on the code background. */
    data class Code(val code: String) : Block
}

data class Span(val text: String, val code: Boolean)

object Markup {
    fun blocks(text: String): List<Block> {
        val out = ArrayList<Block>()
        val prose = StringBuilder()
        val code = StringBuilder()
        var inFence = false

        fun flushProse() {
            val t = prose.toString().trim('\n')
            if (t.isNotEmpty()) out += Block.Text(spans(t))
            prose.clear()
        }

        for (line in text.split('\n')) {
            if (line.trimStart().startsWith("```")) {
                if (inFence) {
                    out += Block.Code(code.toString().removeSuffix("\n"))
                    code.clear()
                } else {
                    flushProse()
                }
                inFence = !inFence // the text after the opening ``` (a language name) is dropped
            } else if (inFence) {
                code.append(line).append('\n')
            } else {
                prose.append(line).append('\n')
            }
        }
        // An unclosed fence still shows its code rather than losing it.
        if (inFence) out += Block.Code(code.toString().removeSuffix("\n"))
        flushProse()
        return out
    }

    /** Splits on single backticks. An unmatched backtick stays as a literal character. */
    fun spans(text: String): List<Span> {
        val out = ArrayList<Span>()
        var i = 0
        val plain = StringBuilder()
        while (i < text.length) {
            val c = text[i]
            val close = if (c == '`') text.indexOf('`', i + 1) else -1
            if (close > i + 1) {
                if (plain.isNotEmpty()) { out += Span(plain.toString(), false); plain.clear() }
                out += Span(text.substring(i + 1, close), true)
                i = close + 1
            } else {
                plain.append(c)
                i++
            }
        }
        if (plain.isNotEmpty()) out += Span(plain.toString(), false)
        return out
    }
}
