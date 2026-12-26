package com.luo.apps

/** Luo-owned search results page. All dynamic content is escaped before HTML rendering. */
internal object LuoSearchPage {
    fun html(
        query: String,
        results: List<LuoSearchResult> = emptyList(),
        loading: Boolean = false,
        message: String? = null,
        sourceLabel: String = "Luo's index",
        notice: String? = null
    ): String {
        val safeQuery = escapeHtml(query.take(2_048))
        val safeSourceLabel = escapeHtml(sourceLabel.take(100))
        val noticeContent = notice?.takeIf { it.isNotBlank() }?.let {
            "<section class=\"notice\">${escapeHtml(it.take(500))}</section>"
        }.orEmpty()
        // Keep the renderer safe even if a future caller bypasses LuoSearchClient validation.
        val safeResults = results.filter { LuoSearchClient.isSafeResultUrl(it.url) }.take(20)
        val content = when {
            loading -> """<section class="state"><span class="spinner"></span><strong>Searching Luo's sites…</strong><p>Checking Luo's built-in site directory and any connected first-party index.</p></section>"""
            message != null -> """<section class="state"><strong>Search is not ready</strong><p>${escapeHtml(message.take(500))}</p></section>"""
            safeResults.isEmpty() -> """<section class="state"><strong>No matching results</strong><p>No matches were found in $safeSourceLabel. Try a site name or category, or browse Luo's directory.</p></section>"""
            else -> safeResults.joinToString("") { result ->
                val url = escapeHtml(result.url)
                val title = escapeHtml(result.title.take(240))
                val snippet = escapeHtml(result.snippet.take(600))
                """<article class="result"><a class="result-title" href="$url">$title</a><div class="result-url">$url</div><p>$snippet</p></article>"""
            }
        }
        val resultCount = safeResults.size
        val summary = if (loading || message != null) "" else
            """<p class="summary">${if (resultCount == 0) "No results" else "$resultCount results"} from $safeSourceLabel</p>"""
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width,initial-scale=1">
              <meta name="color-scheme" content="dark">
              <title>$safeQuery - Luo Search</title>
              <style>
                *{box-sizing:border-box}body{margin:0;min-height:100vh;background:#08090c;color:#f0f1f4;font:15px system-ui,-apple-system,sans-serif;padding:28px 20px 48px}
                main{width:min(760px,100%);margin:0 auto}.brand{display:flex;align-items:center;gap:14px;margin-bottom:28px}.brand-word{color:#f0f1f4;font-size:29px;font-weight:800;letter-spacing:5px;line-height:1}
                .brand-name{font-size:12px;font-weight:750;letter-spacing:3px}.brand-sub{font-size:10px;color:#9299a4;letter-spacing:2px;margin-top:4px}.query{padding:16px 18px;border:1px solid #555b64;border-radius:24px;background:#11141a;color:#f0f1f4;overflow-wrap:anywhere;font-size:15px}
                .summary{font-size:12px;color:#9299a4;margin:20px 2px}.result{padding:18px 2px;border-bottom:1px solid #252930}.result-title{color:#d8dce2;font-size:18px;font-weight:650;text-decoration:none;line-height:1.35}.result-title:active{color:#fff}.result-url{color:#aeb4bd;font-size:12px;margin-top:7px;overflow-wrap:anywhere}.result p{color:#b5bac3;line-height:1.55;margin:9px 0 0;font-size:14px}
                .state{margin-top:26px;padding:22px;border:1px solid #353b44;border-radius:17px;background:#11141a;color:#b5bac3;line-height:1.65}.state strong{display:block;color:#f0f1f4;margin-bottom:7px}.state p{margin:0}.notice{margin:14px 0;padding:12px 14px;border:1px solid #353b44;border-radius:12px;background:#11141a;color:#aeb4bd;font-size:12px;line-height:1.5}.spinner{display:block;width:22px;height:22px;border:2px solid #353b44;border-top-color:#aeb4bd;border-radius:50%;margin-bottom:14px;animation:spin .8s linear infinite}@keyframes spin{to{transform:rotate(360deg)}}.foot{color:#777f8a;font-size:11px;margin-top:34px;letter-spacing:1px}
              </style>
            </head>
            <body><main>
              <header class="brand"><div class="brand-word">LUO</div><div><div class="brand-name">SEARCH</div><div class="brand-sub">LUO WEB DISCOVERY</div></div></header>
              <div class="query">$safeQuery</div>
              $summary
              $noticeContent
              $content
              <p class="foot">LUO · FIRST-PARTY SEARCH · NO THIRD-PARTY SEARCH PROVIDER</p>
            </main></body></html>
        """.trimIndent()
    }

    private fun escapeHtml(value: String): String = buildString(value.length) {
        value.forEach { char ->
            append(when (char) {
                '&' -> "&amp;"
                '<' -> "&lt;"
                '>' -> "&gt;"
                '"' -> "&quot;"
                '\'' -> "&#39;"
                else -> char
            })
        }
    }
}
