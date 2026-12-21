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
                *{box-sizing:border-box}body{margin:0;min-height:100vh;background:radial-gradient(ellipse at 50% 0,#24384a 0,#101820 34%,#080b10 100%);color:#f1f5fa;font:15px system-ui,-apple-system,sans-serif;padding:30px 20px 48px}
                main{width:min(760px,100%);margin:0 auto}.brand{display:flex;align-items:center;gap:12px;margin-bottom:28px}.mark{width:42px;height:42px;border:1px solid #7795ad;border-radius:14px;display:grid;place-items:center;background:linear-gradient(145deg,#34495b,#101820);box-shadow:0 10px 30px #0008;color:#dcecf7;font-size:21px;font-weight:750;letter-spacing:-3px}
                .brand-name{font-size:14px;font-weight:800;letter-spacing:3px}.brand-sub{font-size:10px;color:#91a6b9;letter-spacing:2px;margin-top:2px}.query{padding:16px 18px;border:1px solid #526b80;border-radius:16px;background:#101923;color:#fff;overflow-wrap:anywhere;box-shadow:inset 0 1px #ffffff0c;font-size:15px}
                .summary{font-size:12px;color:#8196a9;margin:20px 2px}.result{padding:18px 2px;border-bottom:1px solid #293b4b}.result-title{color:#a9d9f2;font-size:18px;font-weight:650;text-decoration:none;line-height:1.35}.result-title:active{color:#fff}.result-url{color:#91b59d;font-size:12px;margin-top:7px;overflow-wrap:anywhere}.result p{color:#bdc9d4;line-height:1.55;margin:9px 0 0;font-size:14px}
                .state{margin-top:26px;padding:22px;border:1px solid #34495a;border-radius:17px;background:#101923cc;color:#c0ced9;line-height:1.65}.state strong{display:block;color:#e5f1fa;margin-bottom:7px}.state p{margin:0}.notice{margin:14px 0;padding:12px 14px;border:1px solid #40576a;border-radius:12px;background:#12202b;color:#b8c9d8;font-size:12px;line-height:1.5}.spinner{display:block;width:22px;height:22px;border:2px solid #34495a;border-top-color:#a9d9f2;border-radius:50%;margin-bottom:14px;animation:spin .8s linear infinite}@keyframes spin{to{transform:rotate(360deg)}}.foot{color:#708395;font-size:11px;margin-top:34px;letter-spacing:1px}
              </style>
            </head>
            <body><main>
              <header class="brand"><div class="mark">L<span style="font-size:12px;vertical-align:top">u</span></div><div><div class="brand-name">LUO SEARCH</div><div class="brand-sub">LUO WEB DISCOVERY</div></div></header>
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
