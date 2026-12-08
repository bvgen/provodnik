package ru.vladimir.reader.convert

/** Общие куски HTML для показа документов Word во встроенном WebView (без сети и без скриптов). */
object Html {

    fun escape(s: String): String {
        val sb = StringBuilder(s.length + 16)
        for (c in s) {
            when (c) {
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '&' -> sb.append("&amp;")
                '"' -> sb.append("&quot;")
                '\t' -> sb.append("&emsp;&emsp;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /** Для простого текста: табуляцию оставляем как есть (её покажет CSS). */
    fun escapeText(s: String): String {
        val sb = StringBuilder(s.length + 64)
        for (c in s) {
            when (c) {
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '&' -> sb.append("&amp;")
                '\r' -> {}
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    fun page(body: String): String = """<!DOCTYPE html>
<html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, minimum-scale=0.5, maximum-scale=6">
<style>
html { -webkit-text-size-adjust: 100%; }
body { font-family: sans-serif; font-size: 16px; line-height: 1.45; color: #1d1d1d; background: #fff;
       margin: 0; padding: 14px 14px 40px; overflow-wrap: break-word; word-wrap: break-word; }
.p { margin: 0 0 0.45em; min-height: 1.2em; white-space: pre-wrap; }
h1, h2, h3, h4, h5, h6 { margin: 0.8em 0 0.4em; line-height: 1.25; white-space: pre-wrap; }
img { max-width: 100%; height: auto; }
.tw { overflow-x: auto; margin: 0.5em 0 0.8em; }
table { border-collapse: collapse; }
td { border: 1px solid #999; padding: 4px 6px; vertical-align: top; min-width: 2em; }
td .p:last-child { margin-bottom: 0; }
hr.pb { border: 0; border-top: 1px dashed #aaa; margin: 1.4em 0; }
.txt { white-space: pre-wrap; tab-size: 4; }
.note { color: #888; font-style: italic; }
</style></head><body>
$body
</body></html>"""
}
