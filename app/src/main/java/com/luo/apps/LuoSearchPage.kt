package com.luo.apps

/** Locally rendered Luo Search shell. It deliberately makes no third-party search request. */
internal object LuoSearchPage {
    fun html(query: String): String {
        val safeQuery = escapeHtml(query.take(2_048))
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width,initial-scale=1">
              <meta name="color-scheme" content="dark">
              <title>Luo Search</title>
              <style>
                *{box-sizing:border-box}body{margin:0;min-height:100vh;background:radial-gradient(ellipse at 50% 10%,#26384a 0,#101820 42%,#080b10 100%);color:#f1f5fa;font:16px system-ui,-apple-system,sans-serif;display:grid;place-items:center;padding:24px}
                main{width:min(680px,100%);text-align:center}.mark{width:68px;height:68px;margin:0 auto 22px;border:1px solid #7795ad;border-radius:23px;display:grid;place-items:center;background:linear-gradient(145deg,#34495b,#101820);box-shadow:0 16px 50px #0008;color:#dcecf7;font-size:30px;font-weight:750;letter-spacing:-4px}
                h1{font-size:clamp(34px,8vw,54px);letter-spacing:-2px;margin:0}.sub{color:#a7b8c8;margin:10px 0 28px}.query{padding:15px 18px;border:1px solid #526b80;border-radius:16px;background:#101923;color:#fff;text-align:left;overflow-wrap:anywhere;box-shadow:inset 0 1px #ffffff0c}
                .status{margin:28px auto 0;padding:17px;border:1px solid #34495a;border-radius:16px;background:#101923cc;color:#c0ced9;line-height:1.6}.status strong{display:block;color:#e5f1fa;margin-bottom:5px}.foot{color:#708395;font-size:12px;margin-top:22px}
              </style>
            </head>
            <body><main><div class="mark">L<span style="font-size:18px;vertical-align:top">u</span></div>
              <h1>Luo Search</h1><p class="sub">A search experience built by Luo.</p>
              <div class="query">$safeQuery</div>
              <section class="status"><strong>Luo's independent search index is in development.</strong>
                This query stays on your device. Luo Browser does not send it to Google or another third-party search engine.
                Direct website addresses continue to work normally.
              </section><p class="foot">LUO · PRIVATE BY DESIGN · BUILT TO GROW</p>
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
