package com.luo.apps

import org.json.JSONTokener
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

internal object LuoWordCodeEditor {
    val supportedExtensions = setOf("html", "htm", "xml", "json", "rtf", "md", "markdown")

    val html = """
        <!doctype html>
        <html>
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
          <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob:; frame-src 'self' data:;">
          <style>
            :root { color-scheme: dark; --bg:#080b10; --panel:#111722; --line:#273345; --silver:#dce5ef; --muted:#91a0b3; --blue:#71b9ff; }
            * { box-sizing:border-box; }
            html,body { margin:0; width:100%; height:100%; background:var(--bg); color:var(--silver); font:14px system-ui,sans-serif; overflow:hidden; }
            body { display:flex; flex-direction:column; }
            header { display:flex; align-items:center; gap:10px; padding:10px 12px; border-bottom:1px solid var(--line); background:linear-gradient(140deg,#151d29,#090d13); }
            .brand { font-weight:700; letter-spacing:.04em; }
            .format { color:var(--blue); border:1px solid #315475; border-radius:999px; padding:3px 9px; font-size:11px; text-transform:uppercase; }
            button { color:var(--silver); background:#1a2635; border:1px solid #34465d; border-radius:9px; padding:7px 11px; font-weight:600; }
            button:disabled { opacity:.35; }
            #status { color:var(--muted); margin-left:auto; font-size:11px; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
            #workspace { flex:1; min-height:0; display:flex; flex-direction:column; }
            #editorPane,#previewPane { flex:1; min-height:0; display:flex; }
            .editorShell { flex:1; min-height:0; display:flex; overflow:hidden; background:#0b1018; }
            #lineNumbers { width:42px; flex:none; padding:13px 8px 13px 0; text-align:right; color:#627187; background:#0d131d; border-right:1px solid var(--line); font:12px/1.55 ui-monospace,monospace; white-space:pre; overflow:hidden; user-select:none; }
            #source { flex:1; min-width:0; min-height:0; resize:none; border:0; outline:0; padding:13px 14px; background:transparent; color:#e2eaf4; caret-color:var(--blue); font:13px/1.55 ui-monospace,SFMono-Regular,monospace; tab-size:2; white-space:pre; overflow:auto; }
            #source:read-only { color:#9eacbd; }
            #previewPane { padding:10px; background:#0b1018; }
            #previewFrame { width:100%; height:100%; border:1px solid var(--line); border-radius:10px; background:white; }
            footer { padding:8px 12px; color:var(--muted); border-top:1px solid var(--line); font-size:11px; }
            .hidden { display:none !important; }
          </style>
        </head>
        <body>
          <header>
            <span class="brand">LUO WORD</span>
            <span id="format" class="format">SOURCE</span>
            <button id="validate" type="button">Validate</button>
            <button id="previewButton" class="hidden" type="button">Preview</button>
            <span id="status">Preparing document…</span>
          </header>
          <main id="workspace">
            <section id="editorPane">
              <div class="editorShell">
                <pre id="lineNumbers">1</pre>
                <textarea id="source" spellcheck="false" autocapitalize="off" autocomplete="off"></textarea>
              </div>
            </section>
            <section id="previewPane" class="hidden">
              <iframe id="previewFrame" sandbox=""></iframe>
            </section>
          </main>
          <footer>Local editing workspace · External scripts and remote resources are blocked in preview</footer>
          <script>
          (function () {
            "use strict";
            var format = "txt";
            var history = [""];
            var historyIndex = 0;
            var source = document.getElementById("source");
            var lines = document.getElementById("lineNumbers");
            var status = document.getElementById("status");
            var previewPane = document.getElementById("previewPane");
            var editorPane = document.getElementById("editorPane");
            var previewFrame = document.getElementById("previewFrame");
            var previewButton = document.getElementById("previewButton");

            function updateLines() {
              var count = Math.max(1, source.value.split("\n").length);
              var numbers = [];
              for (var i = 1; i <= count; i++) numbers.push(i);
              lines.textContent = numbers.join("\n");
              lines.scrollTop = source.scrollTop;
            }
            function record() {
              if (history[historyIndex] === source.value) return;
              history = history.slice(0, historyIndex + 1);
              history.push(source.value);
              if (history.length > 100) history.shift();
              historyIndex = history.length - 1;
              updateLines();
              if (format === "html" || format === "htm" || format === "md" || format === "markdown") renderPreview();
              status.textContent = "Unsaved source changes";
            }
            function safeHtml(value) {
              var parsed = new DOMParser().parseFromString(value, "text/html");
              parsed.querySelectorAll("script,iframe,object,embed,form,base,link,meta[http-equiv]").forEach(function (node) {
                node.remove();
              });
              parsed.querySelectorAll("*").forEach(function (element) {
                Array.from(element.attributes).forEach(function (attribute) {
                  var name = attribute.name.toLowerCase();
                  var value = attribute.value.trim().toLowerCase();
                  if (name.indexOf("on") === 0) element.removeAttribute(attribute.name);
                  if ((name === "src" || name === "href" || name === "xlink:href") &&
                      (/^(https?:|javascript:|file:|\/\/)/.test(value))) {
                    element.removeAttribute(attribute.name);
                  }
                });
              });
              var safeStyles = Array.from(parsed.head.querySelectorAll("style")).map(function (node) { return node.outerHTML; }).join("");
              return "<!doctype html><html><head><meta charset='utf-8'><meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; img-src data: blob:; style-src 'unsafe-inline'; font-src data:;\">" +
                safeStyles + "</head><body>" + parsed.body.innerHTML + "</body></html>";
            }
            function safeMarkdown(value) {
              function escapeText(text) {
                return text.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");
              }
              function inline(text) {
                return escapeText(text)
                  .replace(/`([^`]+)`/g, "<code>$1</code>")
                  .replace(/\*\*(.+?)\*\*/g, "<strong>$1</strong>")
                  .replace(/\*(.+?)\*/g, "<em>$1</em>");
              }
              var output = [];
              var inList = false;
              String(value).split(/\r?\n/).forEach(function (line) {
                var heading = /^(#{1,6})\s+(.+)$/.exec(line);
                var item = /^\s*[-*+]\s+(.+)$/.exec(line);
                if (heading) {
                  if (inList) { output.push("</ul>"); inList = false; }
                  var level = heading[1].length;
                  output.push("<h" + level + ">" + inline(heading[2]) + "</h" + level + ">");
                } else if (item) {
                  if (!inList) { output.push("<ul>"); inList = true; }
                  output.push("<li>" + inline(item[1]) + "</li>");
                } else {
                  if (inList) { output.push("</ul>"); inList = false; }
                  if (line.trim()) output.push("<p>" + inline(line) + "</p>");
                }
              });
              if (inList) output.push("</ul>");
              return "<!doctype html><html><head><meta charset='utf-8'><meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; style-src 'unsafe-inline';\"><style>" +
                "body{font:15px/1.65 system-ui,sans-serif;color:#202a37;padding:24px;max-width:900px;margin:auto}h1,h2,h3{line-height:1.2}code{background:#edf1f5;padding:2px 5px;border-radius:4px}li{margin:5px 0}" +
                "</style></head><body>" + output.join("") + "</body></html>";
            }
            function renderPreview() {
              if (format === "html" || format === "htm") previewFrame.srcdoc = safeHtml(source.value);
              else if (format === "md" || format === "markdown") previewFrame.srcdoc = safeMarkdown(source.value);
            }
            function togglePreview(show) {
              var visible = typeof show === "boolean" ? show : previewPane.classList.contains("hidden");
              previewPane.classList.toggle("hidden", !visible);
              editorPane.classList.toggle("hidden", visible);
              if (visible) renderPreview();
              previewButton.textContent = visible ? "Edit source" : "Preview";
            }
            function validate() {
              try {
                if (format === "json") JSON.parse(source.value);
                else if (format === "xml") {
                  var xml = new DOMParser().parseFromString(source.value, "application/xml");
                  if (xml.querySelector("parsererror")) throw new Error("XML syntax error");
                } else if (format === "html" || format === "htm") {
                  new DOMParser().parseFromString(source.value, "text/html");
                } else if (format === "rtf" && !source.value.trimStart().startsWith("{\\rtf")) {
                  throw new Error("RTF header is missing");
                }
                status.textContent = "Structure looks valid";
                return true;
              } catch (error) {
                status.textContent = error.message || "Validation failed";
                return false;
              }
            }
            source.addEventListener("input", record);
            source.addEventListener("scroll", function () { lines.scrollTop = source.scrollTop; });
            document.getElementById("validate").addEventListener("click", validate);
            previewButton.addEventListener("click", function () { togglePreview(); });

            window.luoCodeEditor = {
              setText: function (value) {
                source.value = String(value || "");
                history = [source.value];
                historyIndex = 0;
                updateLines();
                renderPreview();
                status.textContent = "Ready";
              },
              getText: function () { return source.value; },
              setFormat: function (value) {
                format = String(value || "txt").toLowerCase();
                document.getElementById("format").textContent = format;
                previewButton.classList.toggle("hidden", format !== "html" && format !== "htm" && format !== "md" && format !== "markdown");
                renderPreview();
              },
              setReadOnly: function (value) {
                source.readOnly = !!value;
                document.getElementById("validate").classList.toggle("hidden", !!value);
                if (value && (format === "html" || format === "htm" || format === "md" || format === "markdown")) togglePreview(true);
              },
              undo: function () {
                if (historyIndex <= 0) return;
                historyIndex--;
                source.value = history[historyIndex];
                updateLines();
                renderPreview();
                status.textContent = "Undo";
              },
              redo: function () {
                if (historyIndex >= history.length - 1) return;
                historyIndex++;
                source.value = history[historyIndex];
                updateLines();
                renderPreview();
                status.textContent = "Redo";
              },
              committed: function () {
                history = [source.value];
                historyIndex = 0;
                status.textContent = "Saved";
              },
              validate: validate
            };
          })();
          </script>
        </body>
        </html>
    """.trimIndent()

    fun export(extension: String, text: String): ByteArray {
        val normalized = text
        when (extension.lowercase()) {
            "json" -> {
                val parser = JSONTokener(normalized)
                parser.nextValue()
                require(parser.nextClean() == '\u0000') { "JSON contains unexpected content after the document." }
            }
            "xml" -> validateXml(normalized)
            "rtf" -> require(normalized.trimStart().startsWith("{\\rtf", ignoreCase = true)) {
                "The RTF document header is missing."
            }
        }
        return normalized.toByteArray(Charsets.UTF_8)
    }

    private fun validateXml(text: String) {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.isXIncludeAware = false
        factory.isExpandEntityReferences = false
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        factory.newDocumentBuilder().parse(InputSource(StringReader(text)))
    }
}
